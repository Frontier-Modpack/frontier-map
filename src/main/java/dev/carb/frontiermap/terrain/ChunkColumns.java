package dev.carb.frontiermap.terrain;

/**
 * What the map needs of one chunk, copied on the game thread so that shading and saving can run on the map's own thread.
 * Arrays are indexed z * 16 + x; {@code northHeights} is the last row of the chunk to the north, null if not loaded.
 */
public record ChunkColumns(int chunkX, int chunkZ, byte[] colorIds, short[] heights, byte[] waterDepths, short[] northHeights) {
    public static final int COLUMNS = 256;
}
