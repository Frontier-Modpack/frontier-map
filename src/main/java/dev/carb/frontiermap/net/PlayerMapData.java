package dev.carb.frontiermap.net;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import dev.carb.frontiermap.store.Waypoint;
import dev.carb.frontiermap.store.WaypointStore;
import dev.carb.frontiermap.tile.MapTile;
import dev.carb.frontiermap.tile.TileCodec;
import dev.carb.frontiermap.tile.TileKey;
import org.slf4j.Logger;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One player's map as the server keeps it, in {@code <world>/frontier_map/<UUID>/}: {@code player.json} for the places,
 * the ink marks and the waypoints, and the same tile files the client writes. The small data belongs to the server thread;
 * the tiles and their masks to the map's worker thread ({@link ServerMapSync}), which also does every disk access.
 */
final class PlayerMapData {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int VERSION = 1;
    /** Tiles of one player (16 384 blocks square): far more than any map of the pack, a cap against a client gone wrong. */
    static final int MAX_TILES = 1024;
    private static final int TILES_IN_MEMORY = 8;

    final Path folder;

    // ---- server thread ----
    boolean migrated;
    final Set<String> seen = new LinkedHashSet<>();
    final Set<String> known = new LinkedHashSet<>();
    final Set<String> fresh = new LinkedHashSet<>();
    final Map<String, Waypoint> waypoints = new LinkedHashMap<>();
    /** Ids of removed waypoints, so an old copy on some computer cannot bring them back; the oldest go first. */
    final Set<String> removed = new LinkedHashSet<>();
    boolean dirty;

    // ---- worker thread ----
    private final Map<Long, long[]> masks = new HashMap<>();
    private final Map<Long, MapTile> tiles = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, MapTile> eldest) {
            if (size() <= TILES_IN_MEMORY) return false;
            saveTile(eldest.getKey(), eldest.getValue());
            return true;
        }
    };

    PlayerMapData(Path folder) {
        this.folder = folder;
    }

    // ---- small data (read on the worker before the server thread uses it, written from a snapshot) ----

    void loadSmall() {
        Path file = folder.resolve("player.json");
        if (!Files.isRegularFile(file)) return;
        try {
            JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            migrated = root.has("migrated") && root.get("migrated").getAsBoolean();
            readStrings(root, "seen", seen);
            readStrings(root, "known", known);
            readStrings(root, "fresh", fresh);
            readStrings(root, "removed", removed);
            if (root.has("waypoints"))
                for (Waypoint w : WaypointStore.fromJson(root.getAsJsonArray("waypoints"))) waypoints.put(w.id(), w);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Frontier Map: could not read {}: {}", file, e.toString());
            seen.clear(); known.clear(); fresh.clear(); removed.clear(); waypoints.clear();
            migrated = false;          // the client's copy will be merged again
            try {
                Files.copy(file, file.resolveSibling("player.corrupt-" + System.currentTimeMillis() + ".json"));
            } catch (IOException copy) {
                LOGGER.error("Frontier Map: could not keep a copy of {}", file, copy);
            }
        }
    }

    private static void readStrings(JsonObject root, String name, Set<String> into) {
        if (!root.has(name)) return;
        for (JsonElement e : root.getAsJsonArray(name)) into.add(e.getAsString());
    }

    /** Server thread: the file to write, built from the current state. */
    String snapshot() {
        JsonObject root = new JsonObject();
        root.addProperty("version", VERSION);
        root.addProperty("migrated", migrated);
        root.add("seen", strings(seen));
        root.add("known", strings(known));
        root.add("fresh", strings(fresh));
        root.add("waypoints", WaypointStore.toJson(List.copyOf(waypoints.values())));
        root.add("removed", strings(removed));
        dirty = false;
        return new GsonBuilder().setPrettyPrinting().create().toJson(root);
    }

    private static JsonArray strings(Set<String> values) {
        JsonArray out = new JsonArray();
        values.forEach(out::add);
        return out;
    }

    /** Worker thread. */
    void writeSmall(String json) {
        Path file = folder.resolve("player.json");
        Path temp = file.resolveSibling("player.json.tmp");
        try {
            Files.createDirectories(folder);
            Files.writeString(temp, json, StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            LOGGER.error("Frontier Map: could not save {}", file, e);
        }
    }

    /** Server thread: adds within the cap; true if anything changed. */
    static boolean addCapped(Set<String> set, String id, int cap) {
        if (set.size() >= cap && !set.contains(id)) return false;
        return set.add(id);
    }

    /** Server thread: remembers a removed id, letting the oldest go past the cap. */
    void tombstone(String id) {
        removed.remove(id);
        removed.add(id);
        Iterator<String> oldest = removed.iterator();
        while (removed.size() > MapSyncPayloads.MAX_REMOVED) {
            oldest.next();
            oldest.remove();
        }
    }

    // ---- tiles (worker thread) ----

    /** Reads only the heads of the tile files: the index sent at login. */
    List<MapSyncPayloads.TileMask> loadIndex() {
        masks.clear();
        if (Files.isDirectory(folder)) {
            try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, "t.*.fmt")) {
                for (Path file : files) {
                    String[] parts = file.getFileName().toString().split("\\.");
                    if (parts.length != 4) continue;
                    long key;
                    try {
                        key = TileKey.of(Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
                    } catch (NumberFormatException e) {
                        continue;
                    }
                    try (InputStream in = new BufferedInputStream(Files.newInputStream(file), 256)) {
                        masks.put(key, TileCodec.readSeen(in));
                    } catch (IOException e) {
                        LOGGER.warn("Frontier Map: unreadable tile {} of {}: {}", file.getFileName(), folder.getFileName(), e.getMessage());
                    }
                }
            } catch (IOException e) {
                LOGGER.warn("Frontier Map: could not list the tiles of {}: {}", folder.getFileName(), e.getMessage());
            }
        }
        List<MapSyncPayloads.TileMask> out = new ArrayList<>(masks.size());
        masks.forEach((key, bits) -> out.add(new MapSyncPayloads.TileMask(key, bits.clone())));
        return out;
    }

    boolean hasTile(long key) { return masks.containsKey(key); }

    /** The tile in its file format, or null if the server has none. */
    byte[] tileBytes(long key) {
        MapTile tile = tile(key, false);
        return tile == null ? null : TileCodec.toBytes(tile);
    }

    /** Writes uploaded chunks (each 256 colours in {@code pixels}, in the order of {@code chunks}). */
    void writeChunks(List<Long> chunks, byte[] pixels) {
        for (int i = 0; i < chunks.size(); i++) {
            long packed = chunks.get(i);
            int chunkX = (int) packed, chunkZ = (int) (packed >> 32);      // ChunkPos#toLong
            long key = TileKey.of(chunkX >> TileKey.CHUNK_SHIFT, chunkZ >> TileKey.CHUNK_SHIFT);
            if (!masks.containsKey(key) && masks.size() >= MAX_TILES) continue;
            MapTile tile = tile(key, true);
            byte[] column = new byte[256];
            System.arraycopy(pixels, i * 256, column, 0, 256);
            tile.writeChunk(chunkX & MapTile.CHUNKS - 1, chunkZ & MapTile.CHUNKS - 1, column);
            masks.put(key, tile.seenMask());
        }
    }

    private MapTile tile(long key, boolean create) {
        MapTile tile = tiles.get(key);
        if (tile != null) return tile;
        Path file = folder.resolve(TileKey.fileName(TileKey.x(key), TileKey.z(key)));
        if (Files.isRegularFile(file)) {
            try (InputStream in = new BufferedInputStream(Files.newInputStream(file))) {
                tile = TileCodec.read(in);
            } catch (IOException e) {
                LOGGER.warn("Frontier Map: unreadable tile {} of {}, starting it again: {}", file.getFileName(),
                        folder.getFileName(), e.getMessage());
            }
        }
        if (tile == null) {
            if (!create) return null;
            tile = new MapTile();
        }
        tiles.put(key, tile);
        return tile;
    }

    void saveTiles() {
        tiles.forEach(this::saveTile);
    }

    /** Saves and lets go of the tiles in memory (the player left). */
    void closeTiles() {
        saveTiles();
        tiles.clear();
        masks.clear();
    }

    private void saveTile(long key, MapTile tile) {
        if (!tile.dirty()) return;
        Path file = folder.resolve(TileKey.fileName(TileKey.x(key), TileKey.z(key)));
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.createDirectories(folder);
            try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(temp))) {
                TileCodec.write(tile, out);
            }
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            tile.markSaved();
        } catch (IOException e) {
            LOGGER.error("Frontier Map: could not save tile {} of {}", file.getFileName(), folder.getFileName(), e);
        }
    }
}
