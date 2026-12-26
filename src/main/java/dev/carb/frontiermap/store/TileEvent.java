package dev.carb.frontiermap.store;

/** What the map's thread hands to the render thread, which owns the textures. */
public sealed interface TileEvent {
    /** A tile read for display; {@code pixels} is null if nothing has been surveyed there. */
    record Image(long key, boolean detail, byte[] pixels) implements TileEvent {}

    /** One chunk of an open tile changed (16 x 16 packed colours at chunk position {@code chunkX, chunkZ} in the tile). */
    record Patch(long key, int chunkX, int chunkZ, byte[] pixels) implements TileEvent {}
}
