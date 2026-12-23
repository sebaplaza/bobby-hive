package io.github.sebaplaza.bobbyhive;

import de.johni0702.minecraft.bobby.ChunkSerializer;
import de.johni0702.minecraft.bobby.FakeChunk;
import de.johni0702.minecraft.bobby.FakeChunkManager;
import de.johni0702.minecraft.bobby.FakeChunkStorage;
import de.johni0702.minecraft.bobby.ext.ClientChunkCacheExt;
import io.netty.util.concurrent.DefaultThreadFactory;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.LevelChunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

public class BobbyHive implements ClientModInitializer {
    private static final Logger LOG = LoggerFactory.getLogger("bobbyhive");
    // Wait until the client computed the light of a new chunk before we share it.
    private static final int SHARE_DELAY_TICKS = 40;
    private static final int INDEX_SAVE_TICKS = 20 * 60;
    private static final int REQUEST_TICKS = 20;
    // Ask again for a chunk nobody sent after this time: a peer can get it in the meantime.
    private static final long REASK_MS = 60_000;
    private static final long MAX_NBT_BYTES = 16L << 20;
    private static final long NONE = Long.MIN_VALUE; // packs a position outside the world

    private static final ThreadLocal<Boolean> RECEIVING = ThreadLocal.withInitial(() -> false);
    private static final ExecutorService DESERIALIZE =
            Executors.newSingleThreadExecutor(new DefaultThreadFactory("bobbyhive-deserialize", true));
    private static final ExecutorService SYNC = Executors.newCachedThreadPool(new DefaultThreadFactory("bobbyhive-sync", true));
    private static final Minecraft client = Minecraft.getInstance();
    private static final String GAME_VERSION = FabricLoader.getInstance().getModContainer("minecraft")
            .orElseThrow().getMetadata().getVersion().getFriendlyString().replace(' ', '_');

    private record Pending(LevelChunk chunk, long dueTick) {}

    /** The world we play in now. Network and sync threads read it, the main thread replaces it. */
    private record Ctx(FakeChunkManager manager, FakeChunkStorage storage, String key, HiveIndex index, ClientLevel world) {}

    private static HiveNet net;
    private static long tick;
    private static double shareBudget;
    private static final Long2ObjectLinkedOpenHashMap<Pending> pending = new Long2ObjectLinkedOpenHashMap<>();
    private static volatile Ctx ctx;
    private static FakeChunkManager loadingFor;
    // Snapshot of the player position, so network threads skip chunks that are far away without the main thread.
    private static volatile int playerX, playerZ, viewDistance;
    // When we last asked for each chunk (main thread only).
    private static final Long2LongOpenHashMap requestedAt = new Long2LongOpenHashMap();
    private static Ctx requestedFor;
    private static final Map<String, WantQueue> wantQueues = new ConcurrentHashMap<>();

    @Override
    public void onInitializeClient() {
        HiveConfig.load();
        HiveNet hive = new HiveNet(client.getUser().getName(), BobbyHive::onMessage);
        try {
            hive.start();
            net = hive;
        } catch (IOException e) {
            LOG.error("Bobby Hive cannot open its network sockets, LAN sharing is off", e);
            return;
        }

        ClientChunkEvents.CHUNK_LOAD.register((world, chunk) ->
                pending.putAndMoveToLast(chunk.getPos().pack(), new Pending(chunk, tick + SHARE_DELAY_TICKS)));
        ClientChunkEvents.CHUNK_UNLOAD.register((world, chunk) -> pending.remove(chunk.getPos().pack()));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, c) -> {
            c.execute(pending::clear);
            SYNC.execute(HiveIndex::saveAll);
        });
        ClientTickEvents.END_CLIENT_TICK.register(c -> onTick());
    }

    private static void onTick() {
        tick++;
        updateContext();
        shareDueChunks();
        if (tick % REQUEST_TICKS == 0) requestMissing();
        if (tick % INDEX_SAVE_TICKS == 0) SYNC.execute(HiveIndex::saveAll);
    }

    /** Follows world and dimension changes. The index loads on a background thread: it reads all region headers. */
    private static void updateContext() {
        FakeChunkManager manager = manager();
        FakeChunkStorage storage = manager == null ? null : manager.getStorage(); // null in Bobby's multi-world mode
        Ctx current = ctx;
        if (storage == null) {
            ctx = null;
            loadingFor = null;
            net.setLocalKey(null);
            return;
        }
        if (current != null && current.manager == manager) {
            playerX = client.player.chunkPosition().x();
            playerZ = client.player.chunkPosition().z();
            viewDistance = client.options.renderDistance().get();
            // Disabled: peers stop asking us, because they only ask peers in their world.
            net.setLocalKey(HiveConfig.enabled ? current.key : null);
            return;
        }
        // Compare managers, not storages: Bobby reuses the storage object when we come back to a world.
        if (loadingFor == manager) return;
        ctx = null;
        loadingFor = manager;
        Path dir = ((HiveStorage) storage).bobbyhive$directory();
        String key = keyOf(dir);
        if (key == null) return;
        ClientLevel world = client.level;
        SYNC.execute(() -> {
            HiveIndex index = HiveIndex.forDir(dir);
            client.execute(() -> {
                if (loadingFor == manager) ctx = new Ctx(manager, storage, key, index, world);
            });
        });
    }

    /** Asks Bobby to save fresh chunks now, not only when they unload. The save hook then sends them. */
    private static void shareDueChunks() {
        FakeChunkManager manager = manager();
        if (manager == null || !HiveConfig.enabled || !net.hasPeers()) {
            // Nobody listens: Bobby still saves and shares these chunks when they unload.
            pending.clear();
            shareBudget = 0;
            return;
        }
        // Each share costs a chunk serialization: spend at most shareRate per second.
        shareBudget = Math.min(shareBudget + HiveConfig.shareRate / 20.0, HiveConfig.shareRate);
        Iterator<Pending> it = pending.values().iterator();
        while (it.hasNext() && shareBudget >= 1) {
            Pending p = it.next();
            if (p.dueTick > tick) break; // insertion order = due order
            it.remove();
            ChunkPos pos = p.chunk.getPos();
            if (client.level.getChunkSource().getChunk(pos.x(), pos.z(), ChunkStatus.FULL, false) == p.chunk) {
                manager.save(p.chunk);
                shareBudget--;
            }
        }
    }

    /**
     * Asks the peers in our world for the chunks we do not have around the player, up to radiusFactor times the
     * render distance. A peer that has some of them sends them.
     */
    private static void requestMissing() {
        Ctx c = ctx;
        if (c == null || !HiveConfig.enabled) return;
        List<String> peers = net.peersInKey(c.key);
        if (peers.isEmpty()) return;
        if (requestedFor != c || requestedAt.size() > 200_000) {
            requestedAt.clear();
            requestedFor = c;
        }
        long now = System.currentTimeMillis();
        LongArrayList want = new LongArrayList();
        for (long pos : c.index.missing(playerX, playerZ, HiveConfig.radiusFactor * viewDistance)) {
            int x = HiveIndex.unpackX(pos), z = HiveIndex.unpackZ(pos);
            LevelChunk loaded = c.world.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
            if (loaded != null && !(loaded instanceof FakeChunk)) continue; // the server sent it, Bobby saves it
            if (now - requestedAt.get(pos) < REASK_MS) continue;
            requestedAt.put(pos, now);
            want.add(pos);
            if (want.size() >= Want.MAX_ENTRIES) break;
        }
        if (want.isEmpty()) return;
        Want message = new Want(c.key, want.toLongArray());
        for (String peerId : peers) {
            SYNC.execute(() -> {
                try {
                    net.sendBlocking(peerId, message);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }
    }

    private static void onMessage(String peerId, Message message) {
        if (!HiveConfig.enabled) return;
        switch (message) {
            case ChunkFrame frame -> receive(peerId, frame);
            case Want want -> answer(peerId, want);
        }
    }

    /** The chunks one peer asks for. A new request replaces the old one: the peer moved. */
    private static final class WantQueue {
        final AtomicBoolean running = new AtomicBoolean();
        private long[] positions = new long[0];
        private int next;
        private Ctx ctx;

        synchronized void replace(long[] positions, Ctx ctx) {
            this.positions = positions;
            this.next = 0;
            this.ctx = ctx;
        }

        synchronized long poll() {
            return next < positions.length ? positions[next++] : NONE;
        }

        synchronized int left() {
            return positions.length - next;
        }

        synchronized Ctx ctx() {
            return ctx;
        }
    }

    private static void answer(String peerId, Want want) {
        Ctx c = ctx;
        if (c == null || !want.key().equals(c.key)) return;
        WantQueue queue = wantQueues.computeIfAbsent(peerId, k -> new WantQueue());
        queue.replace(want.positions(), c);
        if (queue.running.compareAndSet(false, true)) SYNC.execute(() -> serve(peerId, queue));
    }

    /** Sends the asked chunks we have, at most sendRate per second. One sync thread per asking peer. */
    private static void serve(String peerId, WantQueue queue) {
        long next = System.nanoTime();
        try {
            while (true) {
                long pos = queue.poll();
                if (pos == NONE) {
                    queue.running.set(false);
                    // A request can arrive between poll() and set(false).
                    if (queue.left() > 0 && queue.running.compareAndSet(false, true)) continue;
                    return;
                }
                Ctx c = queue.ctx();
                long age = c == null ? 0 : c.index.age(pos);
                if (c != ctx || age == 0) continue; // we left that world, or we do not have the chunk
                net.setSyncLeft(peerId, queue.left());

                // Both sides decompress and compress every chunk: keep the rate low so the game does not lag.
                long interval = 1_000_000_000L / Math.max(1, HiveConfig.sendRate);
                long wait = next - System.nanoTime();
                if (wait > 0) Thread.sleep(wait / 1_000_000, (int) (wait % 1_000_000));
                next = Math.max(next, System.nanoTime() - interval) + interval;

                ChunkPos chunkPos = new ChunkPos(HiveIndex.unpackX(pos), HiveIndex.unpackZ(pos));
                Optional<CompoundTag> nbt = c.storage.loadTag(chunkPos).get();
                if (nbt.isEmpty()) continue;
                ChunkFrame frame = encode(c.key, chunkPos, age, nbt.get());
                if (frame != null && !net.sendBlocking(peerId, frame)) queue.replace(new long[0], null); // peer gone
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            queue.running.set(false);
        } catch (ExecutionException e) {
            LOG.warn("Bobby Hive cannot read a chunk for {}", net.peerName(peerId), e);
            queue.running.set(false);
        } finally {
            net.setSyncLeft(peerId, queue.left());
        }
    }

    private static ChunkFrame encode(String key, ChunkPos pos, long age, CompoundTag nbt) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(16 << 10);
            NbtIo.writeCompressed(nbt, bytes);
            if (bytes.size() > ChunkFrame.MAX_NBT) return null;
            return new ChunkFrame(key, pos.x(), pos.z(), age, bytes.toByteArray());
        } catch (IOException e) {
            LOG.warn("Cannot encode chunk {}", pos, e);
            return null;
        }
    }

    /** Called from the mixin on Bobby's save thread, for every chunk Bobby writes. */
    public static void onBobbySave(HiveStorage storage, ChunkPos pos, CompoundTag nbt) {
        if (net == null || RECEIVING.get()) return;
        Path dir = storage.bobbyhive$directory();
        String key = keyOf(dir);
        if (key == null) return;
        // Bobby saves only chunks the server sent us: they are the newest copy.
        long age = System.currentTimeMillis();
        HiveIndex.forDir(dir).put(HiveIndex.pack(pos.x(), pos.z()), age);
        if (!HiveConfig.enabled || !net.hasPeers()) return;
        ChunkFrame frame = encode(key, pos, age, nbt);
        if (frame != null) net.broadcast(frame);
    }

    /** Called on the network thread of the peer, for every chunk it sends. */
    private static void receive(String peerId, ChunkFrame frame) {
        Ctx c = ctx;
        if (c == null) return;
        if (!frame.key().equals(c.key)) {
            net.countIgnored(peerId);
            return;
        }
        long pos = HiveIndex.pack(frame.x(), frame.z());
        if (frame.age() <= c.index.age(pos)) return; // our copy is as new or newer
        ChunkPos chunkPos = new ChunkPos(frame.x(), frame.z());
        CompoundTag nbt;
        try {
            nbt = NbtIo.readCompressed(new ByteArrayInputStream(frame.nbt()), NbtAccounter.create(MAX_NBT_BYTES));
        } catch (IOException | RuntimeException e) {
            LOG.debug("Bad chunk {} from peer: {}", chunkPos, e.getMessage());
            return;
        }
        RECEIVING.set(true);
        try {
            c.storage.save(chunkPos, nbt);
        } finally {
            RECEIVING.set(false);
        }
        c.index.put(pos, frame.age());
        net.countReceived(peerId);

        // Only chunks near the player go to the main thread.
        int range = viewDistance + 1;
        if (Math.abs(frame.x() - playerX) > range || Math.abs(frame.z() - playerZ) > range) return;
        client.execute(() -> {
            if (ctx != c || !c.manager.shouldBeLoaded(chunkPos.x(), chunkPos.z())) return;
            DESERIALIZE.execute(() -> {
                Supplier<LevelChunk> chunk;
                try {
                    chunk = ChunkSerializer.deserialize(chunkPos, nbt, c.world).getRight();
                } catch (RuntimeException e) {
                    LOG.debug("Cannot read chunk {} from peer: {}", chunkPos, e.getMessage());
                    return;
                }
                client.execute(() -> show(chunkPos, c, chunk));
            });
        });
    }

    private static void show(ChunkPos pos, Ctx c, Supplier<LevelChunk> chunk) {
        if (ctx != c || client.level != c.world || !c.manager.shouldBeLoaded(pos.x(), pos.z())) return;
        LevelChunk current = c.world.getChunkSource().getChunk(pos.x(), pos.z(), ChunkStatus.FULL, false);
        if (current != null && !(current instanceof FakeChunk)) return; // the server chunk always wins
        if (current != null) c.manager.unload(pos.x(), pos.z(), false);
        c.manager.load(pos.x(), pos.z(), chunk.get());
    }

    /** Text added to Bobby's line on the F3 screen. */
    public static String debugLine() {
        if (net == null) return "Hive: off";
        return HiveConfig.enabled ? net.debugLine() : "Hive: disabled";
    }

    private static FakeChunkManager manager() {
        ClientLevel world = client.level;
        if (world == null || client.player == null || client.hasSingleplayerServer()) return null; // singleplayer has nothing to share
        return ((ClientChunkCacheExt) world.getChunkSource()).bobby_getFakeChunkManager();
    }

    // The game version is part of the key: chunk NBT of another version is not readable.
    static String keyOf(Path directory) {
        Path root = client.gameDirectory.toPath().resolve(".bobby");
        if (!directory.startsWith(root)) return null;
        String key = ChunkFrame.keyOf(root.relativize(directory));
        return key == null ? null : GAME_VERSION + "/" + key;
    }
}
