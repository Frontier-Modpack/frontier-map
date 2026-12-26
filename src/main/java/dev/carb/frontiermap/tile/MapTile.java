package dev.carb.frontiermap.tile;

import java.util.Arrays;

/**
 * 512 x 512 blocks of the map, one byte per block: a vanilla packed map colour (colour id x 4 + brightness), with 0 for
 * blank paper. A byte per pixel keeps a tile at 256 KB in memory and makes it compress very well on disk.
 */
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

    /** Writes one chunk (256 packed colours, row by row); true if anything changed. */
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

    /** The 256 colours of one chunk, row by row (the layout {@link #writeChunk} takes). */
    public byte[] readChunk(int chunkX, int chunkZ) {
        byte[] out = new byte[256];
        for (int z = 0; z < 16; z++)
            System.arraycopy(pixels, (chunkZ * 16 + z) * SIZE + chunkX * 16, out, z * 16, 16);
        return out;
    }

    /** A copy of the chunks seen, a bit each (bit = chunkZ * 32 + chunkX). */
    public long[] seenMask() {
        return seenChunks.clone();
    }

    /**
     * Takes from another copy of this tile the chunks this one has never seen; those already seen here stay as they are.
     * True if anything was added.
     */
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

    /** The tile at a quarter of the size, for the far zoom levels. */
    public byte[] overview() {
        byte[] out = new byte[OVERVIEW_SIZE * OVERVIEW_SIZE];
        for (int z = 0; z < OVERVIEW_SIZE; z++)
            for (int x = 0; x < OVERVIEW_SIZE; x++)
                out[z * OVERVIEW_SIZE + x] = commonest(pixels, SIZE, x * OVERVIEW_STEP, z * OVERVIEW_STEP);
        return out;
    }

    /**
     * The commonest colour of a 4 x 4 block square. Averaging would invent colours outside the palette; blank paper only
     * wins when the whole square is blank, so thin explored edges do not vanish at a distance.
     */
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
