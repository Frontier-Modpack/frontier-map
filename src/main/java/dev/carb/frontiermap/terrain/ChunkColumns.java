package dev.carb.frontiermap.terrain;

public record ChunkColumns(int chunkX, int chunkZ, byte[] colorIds, short[] heights, byte[] waterDepths, short[] northHeights) {
    public static final int COLUMNS = 256;
}
