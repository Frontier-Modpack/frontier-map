package dev.carb.frontiermap.label;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

final class LabelMemory implements AutoCloseable {
    private static final int VERSION = 2;
    private static final Logger LOGGER = LogUtils.getLogger();

    private final Path file;
    private final Set<ResourceLocation> seen = new HashSet<>();
    private final Set<ResourceLocation> known = new HashSet<>();
    private final Set<ResourceLocation> fresh = new HashSet<>();
    private final AtomicReference<Snapshot> pending = new AtomicReference<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "Frontier Map labels");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });

    LabelMemory(Path folder) {
        this.file = folder.resolve("labels.json");
        load();
    }

    private record Snapshot(Set<String> seen, Set<String> known, Set<String> fresh) {}

    boolean has(ResourceLocation id) { return seen.contains(id); }

    boolean knows(ResourceLocation id) { return known.contains(id); }

    boolean add(ResourceLocation id) {
        if (!seen.add(id)) return false;
        save();
        return true;
    }

    boolean learn(ResourceLocation id) {
        if (!known.add(id)) return false;
        save();
        return true;
    }

    boolean isFresh(ResourceLocation id) { return fresh.contains(id); }

    boolean markFresh(ResourceLocation id) {
        if (!fresh.add(id)) return false;
        save();
        return true;
    }

    boolean settle(ResourceLocation id) {
        if (!fresh.remove(id)) return false;
        save();
        return true;
    }

    Set<ResourceLocation> seenIds() { return Set.copyOf(seen); }

    Set<ResourceLocation> knownIds() { return Set.copyOf(known); }

    Set<ResourceLocation> freshIds() { return Set.copyOf(fresh); }

    void replace(Set<ResourceLocation> seen, Set<ResourceLocation> known, Set<ResourceLocation> fresh) {
        this.seen.clear();
        this.seen.addAll(seen);
        this.known.clear();
        this.known.addAll(known);
        this.fresh.clear();
        this.fresh.addAll(fresh);
        save();
    }

    private void save() {
        if (pending.getAndSet(new Snapshot(strings(seen), strings(known), strings(fresh))) == null) worker.execute(this::write);
    }

    private static Set<String> strings(Set<ResourceLocation> ids) {
        Set<String> out = new TreeSet<>();
        for (ResourceLocation id : ids) out.add(id.toString());
        return out;
    }

    private void load() {
        if (!Files.isRegularFile(file)) return;
        try {
            JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            for (JsonElement e : root.getAsJsonArray("seen")) seen.add(ResourceLocation.parse(e.getAsString()));
            if (root.has("known"))
                for (JsonElement e : root.getAsJsonArray("known")) known.add(ResourceLocation.parse(e.getAsString()));
            else known.addAll(seen);
            if (root.has("fresh"))
                for (JsonElement e : root.getAsJsonArray("fresh")) fresh.add(ResourceLocation.parse(e.getAsString()));
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Frontier Map: could not read {}: {}", file.getFileName(), e.toString());
            seen.clear();
            known.clear();
            fresh.clear();
            try {
                Files.copy(file, file.resolveSibling("labels.corrupt-" + System.currentTimeMillis() + ".json"));
            } catch (IOException copy) {
                LOGGER.error("Frontier Map: could not keep a copy of {}", file.getFileName(), copy);
            }
        }
    }

    private void write() {
        Snapshot ids = pending.getAndSet(null);
        if (ids == null) return;
        JsonArray seenArray = new JsonArray(), knownArray = new JsonArray(), freshArray = new JsonArray();
        ids.seen().forEach(seenArray::add);
        ids.known().forEach(knownArray::add);
        ids.fresh().forEach(freshArray::add);
        JsonObject root = new JsonObject();
        root.addProperty("version", VERSION);
        root.add("seen", seenArray);
        root.add("known", knownArray);
        if (!freshArray.isEmpty()) root.add("fresh", freshArray);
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

    @Override
    public void close() {
        worker.shutdown();
        try {
            if (!worker.awaitTermination(5, TimeUnit.SECONDS))
                LOGGER.warn("Frontier Map: still saving place names when leaving the world");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
