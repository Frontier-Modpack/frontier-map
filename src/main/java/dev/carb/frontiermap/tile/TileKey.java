package dev.carb.frontiermap.tile;

/** A tile's position packed in a long. A tile covers 32 x 32 chunks, the same squares as Minecraft's region files. */
public final class TileKey {
    public static final int CHUNK_SHIFT = 5;
    public static final int BLOCK_SHIFT = 9;

    private TileKey() {}

    public static long of(int tileX, int tileZ) {
        return (long) tileX << 32 | tileZ & 0xFFFFFFFFL;
    }

    public static int x(long key) {
        return (int) (key >> 32);
    }

    public static int z(long key) {
        return (int) key;
    }

    public static String fileName(int tileX, int tileZ) {
        return "t." + tileX + "." + tileZ + ".fmt";
    }
}
