package dev.carb.frontiermap.store;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** {@code waypoints.json} of one player and world. Reads once at login; writes off the game threads, only on a change. */
public final class WaypointStore implements AutoCloseable {
    public static final int MAX_WAYPOINTS = 256;
    private static final int VERSION = 1;
    private static final Logger LOGGER = LogUtils.getLogger();

    private final Path file;
    private final AtomicReference<List<Waypoint>> pending = new AtomicReference<>();
    /** Its thread only starts with the first save. */
    private final ExecutorService worker = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "Frontier Map waypoints");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });

    public WaypointStore(Path folder) {
        this.file = folder.resolve("waypoints.json");
    }

    /** A file that cannot be read is kept aside, so the next save never destroys it. */
    public List<Waypoint> load() {
        if (!Files.isRegularFile(file)) return List.of();
        try {
            return fromJson(JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject().getAsJsonArray("waypoints"));
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Frontier Map: could not read {}: {}", file.getFileName(), e.toString());
            keepCopy();
            return List.of();
        }
    }

    /** The {@code waypoints} array of the file (also used by the server's copy of a player's map). */
    public static List<Waypoint> fromJson(JsonArray entries) {
        List<Waypoint> out = new ArrayList<>(Math.min(entries.size(), MAX_WAYPOINTS));
        for (JsonElement entry : entries) {
            if (out.size() == MAX_WAYPOINTS) break;
            JsonObject o = entry.getAsJsonObject();
            out.add(new Waypoint(o.get("id").getAsString(), o.get("name").getAsString(),
                    o.get("x").getAsInt(), o.get("z").getAsInt(), o.get("colour").getAsInt(), iconOf(o),
                    o.has("off") && o.get("off").getAsBoolean()));
        }
        return List.copyOf(out);
    }

    /** Optional: files from before icons have none, and a wrong value only loses the icon. */
    private static String iconOf(JsonObject o) {
        JsonElement icon = o.get("icon");
        return icon != null && icon.isJsonPrimitive() && icon.getAsJsonPrimitive().isString() ? icon.getAsString() : null;
    }

    private void keepCopy() {
        Path copy = file.resolveSibling("waypoints.corrupt-" + System.currentTimeMillis() + ".json");
        try {
            Files.copy(file, copy);
        } catch (IOException e) {
            LOGGER.error("Frontier Map: could not keep a copy of {}", file.getFileName(), e);
        }
    }

    /** Takes an immutable list; several changes before the worker runs become one write. */
    public void save(List<Waypoint> waypoints) {
        if (pending.getAndSet(waypoints) == null) worker.execute(this::write);
    }

    private void write() {
        List<Waypoint> waypoints = pending.getAndSet(null);
        if (waypoints == null) return;
        JsonObject root = new JsonObject();
        root.addProperty("version", VERSION);
        root.add("waypoints", toJson(waypoints));
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(temp, new GsonBuilder().setPrettyPrinting().create().toJson(root), StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            LOGGER.error("Frontier Map: could not save {}", file.getFileName(), e);
        }
    }

    public static JsonArray toJson(List<Waypoint> waypoints) {
        JsonArray entries = new JsonArray();
        for (Waypoint w : waypoints) {
            JsonObject o = new JsonObject();
            o.addProperty("id", w.id());
            o.addProperty("name", w.name());
            o.addProperty("x", w.x());
            o.addProperty("z", w.z());
            o.addProperty("colour", w.colour());
            if (w.icon() != null) o.addProperty("icon", w.icon());
            if (w.off()) o.addProperty("off", true);
            entries.add(o);
        }
        return entries;
    }

    /** Finishes the last save; waits a few seconds at most. */
    @Override
    public void close() {
        worker.shutdown();
        try {
            if (!worker.awaitTermination(5, TimeUnit.SECONDS))
                LOGGER.warn("Frontier Map: still saving waypoints when leaving the world");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
