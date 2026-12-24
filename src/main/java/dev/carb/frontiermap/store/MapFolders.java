package dev.carb.frontiermap.store;

import java.nio.file.Path;
import java.util.UUID;

public final class MapFolders {
    private MapFolders() {}

    public static Path of(Path gameDir, String worldKey, UUID player) {
        return gameDir.resolve("frontier_map").resolve(safe(worldKey)).resolve(player.toString());
    }

    static String safe(String name) {
        String cleaned = name.replaceAll("[^a-zA-Z0-9_-]", "_");
        return cleaned.isEmpty() ? "unnamed" : cleaned;
    }
}
