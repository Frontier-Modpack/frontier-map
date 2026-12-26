package dev.carb.frontiermap.store;

import java.nio.file.Path;
import java.util.UUID;

/** Where a player's survey of a world lives: {@code <game>/frontier_map/<world>/<player>/}. */
public final class MapFolders {
    private MapFolders() {}

    public static Path of(Path gameDir, String worldKey, UUID player) {
        return gameDir.resolve("frontier_map").resolve(safe(worldKey)).resolve(player.toString());
    }

    /** A folder name that is valid everywhere and cannot climb out of the map folder. */
    static String safe(String name) {
        String cleaned = name.replaceAll("[^a-zA-Z0-9_-]", "_");
        return cleaned.isEmpty() ? "unnamed" : cleaned;
    }
}
