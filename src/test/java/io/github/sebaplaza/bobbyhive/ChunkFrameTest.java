package io.github.sebaplaza.bobbyhive;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class ChunkFrameTest {
    static byte[] encode(Message message) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        message.write(new DataOutputStream(bytes));
        return bytes.toByteArray();
    }

    static Message decode(byte[] bytes) throws IOException {
        return Message.read(new DataInputStream(new ByteArrayInputStream(bytes)));
    }

    @Test
    void chunkRoundTrip() throws IOException {
        ChunkFrame frame = new ChunkFrame("1.21.11/123/minecraft/overworld", -5, 7, 1234L, new byte[]{1, 2, 3});
        ChunkFrame back = (ChunkFrame) decode(encode(frame));
        assertEquals(frame.key(), back.key());
        assertEquals(-5, back.x());
        assertEquals(7, back.z());
        assertEquals(1234L, back.age());
        assertArrayEquals(frame.nbt(), back.nbt());
    }

    @Test
    void wantRoundTrip() throws IOException {
        Want want = new Want("k/1", new long[]{HiveIndex.pack(-1, 2), 42});
        Want back = (Want) decode(encode(want));
        assertEquals("k/1", back.key());
        assertArrayEquals(want.positions(), back.positions());
    }

    @Test
    void rejectsBadMessages() throws IOException {
        byte[] ok = encode(new ChunkFrame("k/1", 0, 0, 1, new byte[]{9}));
        byte[] badType = ok.clone();
        badType[0] = 99;
        assertThrows(IOException.class, () -> decode(badType));
        assertThrows(IOException.class, () -> decode(encode(new ChunkFrame("k/1", ChunkFrame.MAX_COORD + 1, 0, 1, new byte[]{9}))));
        assertThrows(IOException.class, () -> decode(encode(new ChunkFrame("k/1", 0, 0, 1, new byte[ChunkFrame.MAX_NBT + 1]))));
        assertThrows(IOException.class, () -> decode(encode(new ChunkFrame("k/1", 0, 0, 1, new byte[0]))));
        assertThrows(IOException.class, () -> decode(Arrays.copyOf(ok, ok.length - 1)));

        byte[] want = encode(new Want("k/1", new long[0]));
        // Patch the entry count (after type byte and the UTF key "k/1": 1 + 2 + 3 bytes) to a huge value.
        want[6] = 0x7F;
        assertThrows(IOException.class, () -> decode(want));
    }

    @Test
    void keyIgnoresServerAddress() {
        assertEquals("42/minecraft/overworld", ChunkFrame.keyOf(Path.of("6b6t.org", "42", "minecraft", "overworld")));
        assertEquals(ChunkFrame.keyOf(Path.of("6b6t.org", "42", "minecraft", "overworld")),
                ChunkFrame.keyOf(Path.of("play.6b6t.org_25565", "42", "minecraft", "overworld")));
        assertNotEquals(ChunkFrame.keyOf(Path.of("s", "42", "minecraft", "overworld")),
                ChunkFrame.keyOf(Path.of("s", "42", "minecraft", "the_nether")));
        assertNull(ChunkFrame.keyOf(Path.of("only-server")));
    }

    @Test
    void acceptsOnlyLanAddresses() throws IOException {
        assertTrue(HiveNet.isLan(InetAddress.getByName("192.168.2.31")));
        assertTrue(HiveNet.isLan(InetAddress.getByName("127.0.0.1")));
        assertFalse(HiveNet.isLan(InetAddress.getByName("8.8.8.8")));
    }
}
