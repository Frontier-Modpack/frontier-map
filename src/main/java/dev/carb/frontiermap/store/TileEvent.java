package dev.carb.frontiermap.store;

public sealed interface TileEvent {
    record Image(long key, boolean detail, byte[] pixels) implements TileEvent {}

    record Patch(long key, int chunkX, int chunkZ, byte[] pixels) implements TileEvent {}
}
