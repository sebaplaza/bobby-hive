package io.github.sebaplaza.bobbyhive;

import it.unimi.dsi.fastutil.longs.Long2LongMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Age of every chunk in one Bobby storage directory, saved next to Bobby's region files.
 * The age is when a client got the chunk from the server, so a chunk keeps its age when peers forward it.
 */
final class HiveIndex {
    private static final Logger LOG = LoggerFactory.getLogger("bobbyhive");
    static final String FILE = "bobbyhive-index.bin";
    private static final int MAGIC = 0x42484958; // "BHIX"
    private static final Pattern REGION = Pattern.compile("^r\\.(-?[0-9]+)\\.(-?[0-9]+)\\.mca$");
    private static final Map<Path, HiveIndex> OPEN = new HashMap<>();

    private final Path dir;
    private final Long2LongOpenHashMap ages;
    private boolean dirty;

    private HiveIndex(Path dir, Long2LongOpenHashMap ages) {
        this.dir = dir;
        this.ages = ages;
    }

    static HiveIndex forDir(Path dir) {
        synchronized (OPEN) {
            return OPEN.computeIfAbsent(dir, HiveIndex::load);
        }
    }

    static void saveAll() {
        synchronized (OPEN) {
            for (HiveIndex index : OPEN.values()) index.saveIfDirty();
        }
    }

    /**
     * Starts from the chunks in the region files, with the write time of each chunk as age.
     * Saved ages replace these times, but only for chunks that still exist (Bobby deletes old regions).
     */
    static HiveIndex load(Path dir) {
        Long2LongOpenHashMap ages = scanRegions(dir);
        Path file = dir.resolve(FILE);
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            if (in.readInt() != MAGIC) throw new IOException("bad magic");
            int n = in.readInt();
            for (int i = 0; i < n; i++) {
                long pos = in.readLong();
                long age = in.readLong();
                if (ages.containsKey(pos)) ages.put(pos, age);
            }
        } catch (NoSuchFileException ignored) {
            // First start in this world: the region write times are all we have.
        } catch (IOException e) {
            LOG.warn("Cannot read {}, using region times", file, e);
        }
        return new HiveIndex(dir, ages);
    }

    static Long2LongOpenHashMap scanRegions(Path dir) {
        Long2LongOpenHashMap ages = new Long2LongOpenHashMap();
        if (!Files.isDirectory(dir)) return ages;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "r.*.mca")) {
            byte[] header = new byte[8192];
            for (Path file : files) {
                Matcher m = REGION.matcher(file.getFileName().toString());
                if (!m.matches()) continue;
                int rx = Integer.parseInt(m.group(1));
                int rz = Integer.parseInt(m.group(2));
                try (InputStream in = Files.newInputStream(file)) {
                    if (in.readNBytes(header, 0, header.length) < header.length) continue;
                }
                // Region header: 1024 chunk locations, then 1024 write times in seconds.
                ByteBuffer buf = ByteBuffer.wrap(header);
                for (int i = 0; i < 1024; i++) {
                    if (buf.getInt(i * 4) == 0) continue;
                    long age = Math.max(1, buf.getInt(4096 + i * 4) * 1000L);
                    ages.put(pack(rx * 32 + (i & 31), rz * 32 + (i >> 5)), age);
                }
            }
        } catch (IOException | NumberFormatException e) {
            LOG.warn("Cannot scan regions in {}", dir, e);
        }
        return ages;
    }

    synchronized long age(long pos) {
        return ages.get(pos);
    }

    synchronized void put(long pos, long age) {
        ages.put(pos, age);
        dirty = true;
    }

    /** Chunks we do not have in the square of this radius around (cx, cz), nearest first. */
    synchronized LongArrayList missing(int cx, int cz, int radius) {
        LongArrayList out = new LongArrayList();
        for (int dz = -radius; dz <= radius; dz++) {
            for (int dx = -radius; dx <= radius; dx++) {
                long pos = pack(cx + dx, cz + dz);
                if (!ages.containsKey(pos)) out.add(pos);
            }
        }
        out.sort((a, b) -> Long.compare(dist2(a, cx, cz), dist2(b, cx, cz)));
        return out;
    }

    private static long dist2(long pos, int cx, int cz) {
        long dx = unpackX(pos) - cx, dz = unpackZ(pos) - cz;
        return dx * dx + dz * dz;
    }

    synchronized void saveIfDirty() {
        if (!dirty) return;
        Path tmp = dir.resolve(FILE + ".tmp");
        try {
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp)))) {
                out.writeInt(MAGIC);
                out.writeInt(ages.size());
                for (Long2LongMap.Entry e : ages.long2LongEntrySet()) {
                    out.writeLong(e.getLongKey());
                    out.writeLong(e.getLongValue());
                }
            }
            Files.move(tmp, dir.resolve(FILE), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            dirty = false;
        } catch (IOException e) {
            LOG.warn("Cannot save {}", dir.resolve(FILE), e);
        }
    }

    // Same packing as Minecraft's ChunkPos.toLong.
    static long pack(int x, int z) {
        return (x & 0xFFFFFFFFL) | ((z & 0xFFFFFFFFL) << 32);
    }

    static int unpackX(long pos) {
        return (int) pos;
    }

    static int unpackZ(long pos) {
        return (int) (pos >>> 32);
    }
}
