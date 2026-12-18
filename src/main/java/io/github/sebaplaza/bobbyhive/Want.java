package io.github.sebaplaza.bobbyhive;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/** Chunks a client is missing around its player, nearest first. Peers that have them send them. */
record Want(String key, long[] positions) implements Message {
    static final int MAX_ENTRIES = 20_000;

    @Override
    public void write(DataOutputStream out) throws IOException {
        out.writeByte(WANT);
        out.writeUTF(key);
        out.writeInt(positions.length);
        for (long pos : positions) out.writeLong(pos);
    }

    static Want readBody(DataInputStream in) throws IOException {
        String key = Message.readKey(in);
        int n = in.readInt();
        if (n < 0 || n > MAX_ENTRIES) throw new IOException("bad want size " + n);
        long[] positions = new long[n];
        for (int i = 0; i < n; i++) positions[i] = in.readLong();
        return new Want(key, positions);
    }
}
