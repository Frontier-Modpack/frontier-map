package dev.carb.frontiermap.client;

import dev.carb.frontiermap.store.MapStore;
import dev.carb.frontiermap.terrain.ChunkScanner;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * Chunks waiting to be read. The client has no event for a single block changing, so besides chunks that arrive, the few
 * around the player are read again every few seconds; the store ignores those that are unchanged. A slice of each tick
 * at most, whatever the backlog.
 */
final class CaptureQueue {
    private static final long BUDGET_NANOS = 1_000_000;
    private static final int REFRESH_TICKS = 100;
    private static final int REFRESH_RADIUS = 2;

    private final LongLinkedOpenHashSet pending = new LongLinkedOpenHashSet();
    /** Chunks shaded without their northern neighbour: read again when it arrives, so their top row is right. */
    private final LongOpenHashSet missingNorth = new LongOpenHashSet();
    private int ticks;

    void add(ChunkPos pos) {
        pending.add(pos.toLong());
    }

    void clear() {
        pending.clear();
        missingNorth.clear();
    }

    void tick(ClientLevel level, ChunkPos playerChunk, MapStore store) {
        if (++ticks % REFRESH_TICKS == 0)
            for (int z = -REFRESH_RADIUS; z <= REFRESH_RADIUS; z++)
                for (int x = -REFRESH_RADIUS; x <= REFRESH_RADIUS; x++)
                    pending.add(ChunkPos.asLong(playerChunk.x + x, playerChunk.z + z));

        long deadline = System.nanoTime() + BUDGET_NANOS;
        while (!pending.isEmpty() && System.nanoTime() < deadline)
            capture(level, pending.removeFirstLong(), store);
    }

    private void capture(ClientLevel level, long key, MapStore store) {
        int x = ChunkPos.getX(key);
        int z = ChunkPos.getZ(key);
        LevelChunk chunk = level.getChunkSource().getChunk(x, z, false);
        if (chunk == null || chunk.isEmpty())
            return;
        LevelChunk north = level.getChunkSource().getChunk(x, z - 1, false);
        if (north != null && north.isEmpty())
            north = null;
        var columns = ChunkScanner.scan(level, chunk, north);
        WorldSights.noteChunk(columns);
        store.accept(columns);
        if (north == null)
            missingNorth.add(key);
        else
            missingNorth.remove(key);
        long south = ChunkPos.asLong(x, z + 1);
        if (missingNorth.contains(south))
            pending.add(south);
    }
}
