package io.github.sebaplaza.bobbyhive;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;

/** LAN discovery (UDP multicast) and chunk transport (one TCP link per peer). */
final class HiveNet {
    private static final Logger LOG = LoggerFactory.getLogger("bobbyhive");
    private static final String GROUP = "239.255.66.77";
    private static final int DISCOVERY_PORT = 25570;
    // BHIVE3: announce = id, TCP port, player name, current world key ("-" for none).
    // Each TCP link starts with the sender id, then typed messages.
    private static final String PREFIX = "BHIVE3 ";
    private static final long ANNOUNCE_MS = 2_000;
    private static final long PEER_TIMEOUT_MS = 10_000;
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{1,16}");
    private static final Pattern KEY = Pattern.compile("[^\\s]{1,200}");

    private record Peer(InetAddress addr, int port, String name, String key, long lastSeen) {}

    private static final class Stats {
        final AtomicLong sent = new AtomicLong();
        final AtomicLong received = new AtomicLong();
        final AtomicLong ignored = new AtomicLong();
        final AtomicLong syncLeft = new AtomicLong();
    }

    private final String id = UUID.randomUUID().toString();
    private final String name;
    private final BiConsumer<String, Message> onMessage;
    private final Map<String, Peer> peers = new ConcurrentHashMap<>();
    private final Map<String, Link> links = new ConcurrentHashMap<>();
    private final Map<String, Stats> stats = new ConcurrentHashMap<>();
    private volatile String localKey = "-";
    private ServerSocket server;
    private MulticastSocket multicast;
    private List<NetworkInterface> interfaces;

    /** onMessage gets the sender id and the message, on the network thread of that peer. */
    HiveNet(String name, BiConsumer<String, Message> onMessage) {
        this.name = NAME.matcher(name).matches() ? name : "player";
        this.onMessage = onMessage;
    }

    /** The world we play in now, sent in every announce. Null when we are not in a world. */
    void setLocalKey(String key) {
        localKey = key != null && KEY.matcher(key).matches() ? key : "-";
    }

    /** Live peers that play in the world with this key. */
    List<String> peersInKey(String key) {
        long now = System.currentTimeMillis();
        List<String> out = new ArrayList<>();
        peers.forEach((peerId, peer) -> {
            if (now - peer.lastSeen < PEER_TIMEOUT_MS && peer.key.equals(key)) out.add(peerId);
        });
        return out;
    }

    String peerName(String peerId) {
        Peer peer = peers.get(peerId);
        return peer == null ? peerId : peer.name;
    }

    void setSyncLeft(String peerId, long n) {
        stats(peerId).syncLeft.set(n);
    }

    void syncStep(String peerId) {
        stats(peerId).syncLeft.decrementAndGet();
    }

    void countReceived(String peerId) {
        stats(peerId).received.incrementAndGet();
    }

    /** A chunk of another world, dimension or game version. */
    void countIgnored(String peerId) {
        stats(peerId).ignored.incrementAndGet();
    }

    private Stats stats(String peerId) {
        return stats.computeIfAbsent(peerId, k -> new Stats());
    }

    /** One line for the F3 screen: every live peer with the chunks sent to it and received from it. */
    String debugLine() {
        long now = System.currentTimeMillis();
        StringBuilder line = new StringBuilder("Hive:");
        peers.forEach((peerId, peer) -> {
            if (now - peer.lastSeen >= PEER_TIMEOUT_MS) return;
            Stats s = stats(peerId);
            line.append(line.length() > 5 ? ", " : " ")
                    .append(peer.name).append(" ↑").append(s.sent.get()).append(" ↓").append(s.received.get());
            if (s.ignored.get() > 0) line.append(" ✗").append(s.ignored.get());
            if (s.syncLeft.get() > 0) line.append(" sync ").append(s.syncLeft.get());
        });
        return line.length() > 5 ? line.toString() : "Hive: no peers";
    }

    void start() throws IOException {
        server = new ServerSocket(0);
        multicast = new MulticastSocket(DISCOVERY_PORT);
        InetSocketAddress group = new InetSocketAddress(InetAddress.getByName(GROUP), 0);
        interfaces = new ArrayList<>();
        for (NetworkInterface nif : NetworkInterface.networkInterfaces().toList()) {
            try {
                // Loopback stays in, so two clients on one PC also find each other.
                if (!nif.isUp() || !nif.supportsMulticast()) continue;
                multicast.joinGroup(group, nif);
                interfaces.add(nif);
            } catch (IOException e) {
                LOG.debug("Skip interface {}: {}", nif.getName(), e.getMessage());
            }
        }
        LOG.info("Bobby Hive listens on TCP {} and multicast {}:{} ({} interfaces)",
                server.getLocalPort(), GROUP, DISCOVERY_PORT, interfaces.size());
        daemon("bobbyhive-accept", this::acceptLoop);
        daemon("bobbyhive-discover", this::discoverLoop);
        daemon("bobbyhive-announce", this::announceLoop);
    }

    boolean hasPeers() {
        long now = System.currentTimeMillis();
        return peers.values().stream().anyMatch(p -> now - p.lastSeen < PEER_TIMEOUT_MS);
    }

    /** Real-time chunks: drops the frame for a peer whose queue is full. */
    void broadcast(ChunkFrame frame) {
        long now = System.currentTimeMillis();
        peers.forEach((peerId, peer) -> {
            if (now - peer.lastSeen >= PEER_TIMEOUT_MS) return;
            links.computeIfAbsent(peerId, k -> new Link(k, peer)).offer(frame);
        });
    }

    /** Sync messages: waits for space in the queue. False when the peer is gone or its link failed. */
    boolean sendBlocking(String peerId, Message message) throws InterruptedException {
        Peer peer = peers.get(peerId);
        if (peer == null || System.currentTimeMillis() - peer.lastSeen >= PEER_TIMEOUT_MS) return false;
        return links.computeIfAbsent(peerId, k -> new Link(k, peer)).put(message);
    }

    private void announceLoop() {
        String lastSummary = "";
        for (long round = 1; ; round++) {
            // Log a summary once a minute, only when the counters changed. One line per chunk is too much.
            if (round % (60_000 / ANNOUNCE_MS) == 0) {
                String summary = debugLine();
                if (!summary.equals(lastSummary) && !summary.equals("Hive: no peers")) LOG.info(summary);
                lastSummary = summary;
            }
            String text = PREFIX + id + " " + server.getLocalPort() + " " + name + " " + localKey;
            byte[] msg = text.getBytes(StandardCharsets.UTF_8);
            for (NetworkInterface nif : interfaces) {
                try {
                    synchronized (multicast) {
                        multicast.setNetworkInterface(nif);
                        multicast.send(new DatagramPacket(msg, msg.length, InetAddress.getByName(GROUP), DISCOVERY_PORT));
                    }
                } catch (IOException e) {
                    LOG.debug("Announce on {} failed: {}", nif.getName(), e.getMessage());
                }
            }
            sleep(ANNOUNCE_MS);
        }
    }

    private void discoverLoop() {
        byte[] buf = new byte[512];
        while (true) {
            try {
                DatagramPacket packet = new DatagramPacket(buf, buf.length);
                multicast.receive(packet);
                if (!isLan(packet.getAddress())) continue;
                String[] parts = new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8).split(" ");
                if (parts.length != 5 || !(parts[0] + " ").equals(PREFIX) || parts[1].equals(id)) continue;
                if (parts[1].length() > 64 || !NAME.matcher(parts[3]).matches() || !KEY.matcher(parts[4]).matches()) continue;
                int port = Integer.parseInt(parts[2]);
                if (port <= 0 || port > 65535) continue;
                Peer peer = new Peer(packet.getAddress(), port, parts[3], parts[4], System.currentTimeMillis());
                Peer old = peers.put(parts[1], peer);
                if (old == null) {
                    LOG.info("Bobby Hive peer found: {} at {}:{}", parts[3], packet.getAddress().getHostAddress(), port);
                }
            } catch (NumberFormatException ignored) {
                // Malformed announce, ignore it.
            } catch (IOException e) {
                LOG.warn("Discovery receive failed", e);
                sleep(1_000);
            }
        }
    }

    private void acceptLoop() {
        while (true) {
            try {
                Socket socket = server.accept();
                if (!isLan(socket.getInetAddress())) {
                    socket.close();
                    continue;
                }
                daemon("bobbyhive-recv", () -> receiveLoop(socket));
            } catch (IOException e) {
                LOG.warn("Accept failed", e);
                sleep(1_000);
            }
        }
    }

    private void receiveLoop(Socket socket) {
        try (socket; DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()))) {
            String peerId = in.readUTF();
            if (peerId.length() > 64) throw new IOException("bad peer id");
            while (true) {
                // Handled on this thread: a slow receiver slows the sender down through TCP.
                onMessage.accept(peerId, Message.read(in));
            }
        } catch (IOException e) {
            LOG.debug("Peer {} closed: {}", socket.getInetAddress(), e.getMessage());
        }
    }

    // Only private, link-local and loopback addresses can talk to us.
    static boolean isLan(InetAddress addr) {
        return addr.isSiteLocalAddress() || addr.isLinkLocalAddress() || addr.isLoopbackAddress();
    }

    private static void daemon(String name, Runnable task) {
        Thread t = new Thread(task, name);
        t.setDaemon(true);
        t.start();
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Outgoing connection to one peer. */
    private final class Link {
        private final String peerId;
        private final BlockingQueue<Message> queue = new ArrayBlockingQueue<>(1024);
        private volatile boolean closed;

        Link(String peerId, Peer peer) {
            this.peerId = peerId;
            daemon("bobbyhive-send", () -> sendLoop(peer));
        }

        void offer(Message message) {
            queue.offer(message);
        }

        boolean put(Message message) throws InterruptedException {
            while (!closed) {
                if (queue.offer(message, 1, TimeUnit.SECONDS)) return true;
            }
            return false;
        }

        private void sendLoop(Peer peer) {
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(peer.addr, peer.port), 3_000);
                socket.setTcpNoDelay(true);
                DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
                out.writeUTF(id);
                Stats s = stats(peerId);
                while (true) {
                    Message message = queue.take();
                    message.write(out);
                    if (message instanceof ChunkFrame) s.sent.incrementAndGet();
                    if (queue.isEmpty()) out.flush();
                }
            } catch (SocketException e) {
                LOG.debug("Link to {} failed: {}", peer.addr, e.getMessage());
            } catch (IOException e) {
                LOG.warn("Link to {} failed", peer.addr, e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                // The next broadcast opens a new link.
                closed = true;
                links.remove(peerId, this);
            }
        }
    }
}
