package dev.carb.frontiermap.terrain;

/**
 * Turns colours and heights into packed map colours with the rule of vanilla maps: a block higher than its northern
 * neighbour is lit, a lower one is in shade, and water gets darker with depth. The checker term gives vanilla's dither.
 */
public final class TerrainShade {
    static final int LOW = 0;
    static final int NORMAL = 1;
    static final int HIGH = 2;

    private TerrainShade() {}

    public static byte[] shade(ChunkColumns chunk) {
        byte[] out = new byte[ChunkColumns.COLUMNS];
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                int i = z * 16 + x;
                int colorId = chunk.colorIds()[i] & 0xFF;
                if (colorId == 0)
                    continue;
                int odd = chunk.chunkX() * 16 + x + chunk.chunkZ() * 16 + z & 1;
                int depth = chunk.waterDepths()[i] & 0xFF;
                int brightness = depth > 0 ? waterBrightness(depth, odd)
                        : landBrightness(chunk.heights()[i] - northHeight(chunk, x, z), odd);
                out[i] = (byte) (colorId << 2 | brightness);
            }
        }
        return out;
    }

    private static int northHeight(ChunkColumns chunk, int x, int z) {
        if (z > 0)
            return chunk.heights()[(z - 1) * 16 + x];
        return chunk.northHeights() != null ? chunk.northHeights()[x] : chunk.heights()[x];
    }

    static int landBrightness(int rise, int odd) {
        double slope = rise + (odd - 0.5) * 0.4;
        return slope > 0.6 ? HIGH : slope < -0.6 ? LOW : NORMAL;
    }

    static int waterBrightness(int depth, int odd) {
        double shade = depth * 0.1 + odd * 0.2;
        return shade < 0.5 ? HIGH : shade > 0.9 ? LOW : NORMAL;
    }
}
