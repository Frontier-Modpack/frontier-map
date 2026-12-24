package dev.carb.frontiermap.tile;

import java.util.Arrays;

public final class MapTile {
    public static final int SIZE = 512;
    public static final int CHUNKS = 32;
    public static final int OVERVIEW_SIZE = 128;
    private static final int OVERVIEW_STEP = SIZE / OVERVIEW_SIZE;

    private final byte[] pixels;
    private final long[] seenChunks;
    private boolean dirty;

    public MapTile() {
        this(new byte[SIZE * SIZE], new long[CHUNKS * CHUNKS / Long.SIZE]);
    }

    MapTile(byte[] pixels, long[] seenChunks) {
        this.pixels = pixels;
        this.seenChunks = seenChunks;
    }

    public boolean writeChunk(int chunkX, int chunkZ, byte[] column) {
        boolean changed = markSeen(chunkX, chunkZ);
        int originX = chunkX * 16;
        int originZ = chunkZ * 16;
        for (int z = 0; z < 16; z++) {
            int to = (originZ + z) * SIZE + originX;
            int from = z * 16;
            if (!Arrays.equals(pixels, to, to + 16, column, from, from + 16)) {
                System.arraycopy(column, from, pixels, to, 16);
                changed = true;
            }
        }
        dirty |= changed;
        return changed;
    }

    private boolean markSeen(int chunkX, int chunkZ) {
        int bit = chunkZ * CHUNKS + chunkX;
        long mask = 1L << bit;
        int word = bit >>> 6;
        boolean fresh = (seenChunks[word] & mask) == 0;
        seenChunks[word] |= mask;
        return fresh;
    }

    public boolean hasSeen(int chunkX, int chunkZ) {
        int bit = chunkZ * CHUNKS + chunkX;
        return (seenChunks[bit >>> 6] & 1L << bit) != 0;
    }

    public byte[] readChunk(int chunkX, int chunkZ) {
        byte[] out = new byte[256];
        for (int z = 0; z < 16; z++)
            System.arraycopy(pixels, (chunkZ * 16 + z) * SIZE + chunkX * 16, out, z * 16, 16);
        return out;
    }

    public long[] seenMask() {
        return seenChunks.clone();
    }

    public boolean mergeFrom(MapTile other) {
        boolean changed = false;
        for (int word = 0; word < seenChunks.length; word++) {
            long missing = other.seenChunks[word] & ~seenChunks[word];
            while (missing != 0) {
                int bit = word * Long.SIZE + Long.numberOfTrailingZeros(missing);
                missing &= missing - 1;
                writeChunk(bit % CHUNKS, bit / CHUNKS, other.readChunk(bit % CHUNKS, bit / CHUNKS));
                changed = true;
            }
        }
        return changed;
    }

    public byte pixel(int x, int z) {
        return pixels[z * SIZE + x];
    }

    public byte[] copyPixels() {
        return pixels.clone();
    }

    byte[] pixels() {
        return pixels;
    }

    long[] seenChunks() {
        return seenChunks;
    }

    public boolean dirty() {
        return dirty;
    }

    public void markSaved() {
        dirty = false;
    }

    public byte[] overview() {
        byte[] out = new byte[OVERVIEW_SIZE * OVERVIEW_SIZE];
        for (int z = 0; z < OVERVIEW_SIZE; z++)
            for (int x = 0; x < OVERVIEW_SIZE; x++)
                out[z * OVERVIEW_SIZE + x] = commonest(pixels, SIZE, x * OVERVIEW_STEP, z * OVERVIEW_STEP);
        return out;
    }

    public static byte commonest(byte[] source, int stride, int left, int top) {
        byte best = 0;
        int bestCount = 0;
        for (int i = 0; i < OVERVIEW_STEP * OVERVIEW_STEP; i++) {
            byte candidate = source[(top + i / OVERVIEW_STEP) * stride + left + i % OVERVIEW_STEP];
            if (candidate == 0)
                continue;
            int count = 0;
            for (int j = 0; j < OVERVIEW_STEP * OVERVIEW_STEP; j++)
                if (source[(top + j / OVERVIEW_STEP) * stride + left + j % OVERVIEW_STEP] == candidate)
                    count++;
            if (count > bestCount) {
                bestCount = count;
                best = candidate;
            }
        }
        return best;
    }
}
