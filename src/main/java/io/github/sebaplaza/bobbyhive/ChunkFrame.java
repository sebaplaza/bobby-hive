package io.github.sebaplaza.bobbyhive;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Path;

/**
 * One chunk: Bobby storage key, chunk position, age, gzip-compressed chunk NBT.
 * The age is the time (epoch ms) when a client got this chunk from the server. Peers keep it when they forward it.
 */
public record ChunkFrame(String key, int x, int z, long age, byte[] nbt) implements Message {
    static final int MAX_NBT = 2 << 20;
    static final int MAX_COORD = 30_000_000 / 16; // world border in chunks

    @Override
    public void write(DataOutputStream out) throws IOException {
        out.writeByte(CHUNK);
        out.writeUTF(key);
        out.writeInt(x);
        out.writeInt(z);
        out.writeLong(age);
        out.writeInt(nbt.length);
        out.write(nbt);
    }

    static ChunkFrame readBody(DataInputStream in) throws IOException {
        String key = Message.readKey(in);
        int x = in.readInt();
        int z = in.readInt();
        if (Math.abs(x) > MAX_COORD || Math.abs(z) > MAX_COORD) throw new IOException("chunk out of world");
        long age = in.readLong();
        int len = in.readInt();
        if (len <= 0 || len > MAX_NBT) throw new IOException("bad nbt length " + len);
        byte[] nbt = new byte[len];
        in.readFully(nbt);
        return new ChunkFrame(key, x, z, age, nbt);
    }

    /**
     * Same key on every PC that plays in the same world: Bobby's path under .bobby/ without the server
     * name (seed/namespace/dimension). One server has many addresses (6b6t.org, play.6b6t.org),
     * the seed hash it sends does not change.
     */
    static String keyOf(Path relative) {
        if (relative.getNameCount() < 2) return null;
        return relative.subpath(1, relative.getNameCount()).toString().replace('\\', '/');
    }
}
