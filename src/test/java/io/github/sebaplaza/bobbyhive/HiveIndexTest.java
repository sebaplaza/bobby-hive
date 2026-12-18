package io.github.sebaplaza.bobbyhive;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class HiveIndexTest {
    /** Writes a region file header with the given chunks (local index 0..1023) and write times in seconds. */
    private static void region(Path dir, int rx, int rz, int[] chunks, int[] seconds) throws IOException {
        ByteBuffer buf = ByteBuffer.allocate(8192);
        for (int i = 0; i < chunks.length; i++) {
            buf.putInt(chunks[i] * 4, 0x000201); // any non-zero location
            buf.putInt(4096 + chunks[i] * 4, seconds[i]);
        }
        Files.write(dir.resolve("r." + rx + "." + rz + ".mca"), buf.array());
    }

    @Test
    void packMatchesChunkPos() {
        long pos = HiveIndex.pack(-3, 7);
        assertEquals(-3, HiveIndex.unpackX(pos));
        assertEquals(7, HiveIndex.unpackZ(pos));
        assertEquals(-3L & 0xFFFFFFFFL | (7L << 32), pos);
    }

    @Test
    void scansRegionHeaders(@TempDir Path dir) throws IOException {
        // Chunk 33 in region (-1, 2) = local (1, 1) = chunk (-31, 65).
        region(dir, -1, 2, new int[]{0, 33}, new int[]{10, 20});
        Long2LongOpenHashMap ages = HiveIndex.scanRegions(dir);
        assertEquals(2, ages.size());
        assertEquals(10_000L, ages.get(HiveIndex.pack(-32, 64)));
        assertEquals(20_000L, ages.get(HiveIndex.pack(-31, 65)));
    }

    @Test
    void savedAgesWinOnlyForExistingChunks(@TempDir Path dir) throws IOException {
        region(dir, 0, 0, new int[]{0}, new int[]{10});
        HiveIndex index = HiveIndex.load(dir);
        index.put(HiveIndex.pack(0, 0), 99_999L);
        index.put(HiveIndex.pack(500, 500), 5L); // its region file does not exist
        index.saveIfDirty();

        HiveIndex back = HiveIndex.load(dir);
        assertEquals(99_999L, back.age(HiveIndex.pack(0, 0)));
        assertEquals(0L, back.age(HiveIndex.pack(500, 500)));
    }

    @Test
    void missingSkipsKnownChunksNearestFirst(@TempDir Path dir) throws IOException {
        // We have chunks (0,0) and (1,0).
        region(dir, 0, 0, new int[]{0, 1}, new int[]{10, 20});
        HiveIndex index = HiveIndex.load(dir);
        LongArrayList missing = index.missing(0, 0, 1);
        assertEquals(9 - 2, missing.size());
        assertFalse(missing.contains(HiveIndex.pack(0, 0)));
        assertFalse(missing.contains(HiveIndex.pack(1, 0)));
        // Direct neighbours come before the corners.
        long first = missing.getLong(0), last = missing.getLong(missing.size() - 1);
        assertEquals(1, Math.abs(HiveIndex.unpackX(first)) + Math.abs(HiveIndex.unpackZ(first)));
        assertEquals(2, Math.abs(HiveIndex.unpackX(last)) + Math.abs(HiveIndex.unpackZ(last)));
    }
}
