package io.github.sebaplaza.bobbyhive;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/** Everything that goes over a TCP link. Each message starts with a type byte. */
sealed interface Message permits ChunkFrame, Want {
    byte CHUNK = 1;
    byte WANT = 3;
    int MAX_KEY = 512;

    void write(DataOutputStream out) throws IOException;

    // Peers are untrusted: every reader checks its fields before it allocates or uses them.
    static Message read(DataInputStream in) throws IOException {
        byte type = in.readByte();
        return switch (type) {
            case CHUNK -> ChunkFrame.readBody(in);
            case WANT -> Want.readBody(in);
            default -> throw new IOException("bad message type " + type);
        };
    }

    static String readKey(DataInputStream in) throws IOException {
        String key = in.readUTF();
        if (key.isEmpty() || key.length() > MAX_KEY) throw new IOException("bad key length");
        return key;
    }
}
