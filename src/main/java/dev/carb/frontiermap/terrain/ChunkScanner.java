package dev.carb.frontiermap.terrain;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;

/** Reads the surface of a loaded chunk. Runs on the game thread, so it only follows the heightmap down to the first colour. */
public final class ChunkScanner {
    private static final int MAX_WATER_DEPTH = 32;

    private ChunkScanner() {}

    public static ChunkColumns scan(Level level, LevelChunk chunk, LevelChunk north) {
        byte[] colors = new byte[ChunkColumns.COLUMNS];
        short[] heights = new short[ChunkColumns.COLUMNS];
        byte[] depths = new byte[ChunkColumns.COLUMNS];
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int originX = chunk.getPos().getMinBlockX();
        int originZ = chunk.getPos().getMinBlockZ();
        int floor = level.getMinBuildHeight();

        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                int i = z * 16 + x;
                int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                pos.set(originX + x, y, originZ + z);
                BlockState state = chunk.getBlockState(pos);
                MapColor color = state.getMapColor(level, pos);
                while (color == MapColor.NONE && y > floor) {
                    pos.setY(--y);
                    state = chunk.getBlockState(pos);
                    color = state.getMapColor(level, pos);
                }
                heights[i] = (short) y;
                colors[i] = (byte) color.id;
                if (!state.getFluidState().isEmpty())
                    depths[i] = (byte) waterDepth(level, chunk, pos, y, floor);
            }
        }
        return new ChunkColumns(chunk.getPos().x, chunk.getPos().z, colors, heights, depths, northRow(north));
    }

    private static int waterDepth(Level level, LevelChunk chunk, BlockPos.MutableBlockPos pos, int top, int floor) {
        int depth = 1;
        for (int y = top - 1; y > floor && depth < MAX_WATER_DEPTH; y--) {
            pos.setY(y);
            if (chunk.getBlockState(pos).getFluidState().isEmpty())
                break;
            depth++;
        }
        return depth;
    }

    private static short[] northRow(LevelChunk north) {
        if (north == null)
            return null;
        short[] row = new short[16];
        for (int x = 0; x < 16; x++)
            row[x] = (short) north.getHeight(Heightmap.Types.WORLD_SURFACE, x, 15);
        return row;
    }
}
