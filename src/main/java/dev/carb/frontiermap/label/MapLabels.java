package dev.carb.frontiermap.label;

import net.minecraft.resources.ResourceLocation;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;

public final class MapLabels {
    private static final int CHECK_TICKS = 20;
    private static final double MOVE_BLOCKS = 4;

    private static volatile LabelIndex index = LabelIndex.EMPTY;
    private static LabelMemory memory;
    private static final List<ResourceLocation> early = new ArrayList<>();
    private static int generation;
    private static int ticks;
    private static double lastX = Double.NaN, lastZ;

    private MapLabels() {}

    public enum Change { SEEN, KNOWN, FRESH, SETTLED }

    private static BiConsumer<Change, ResourceLocation> listener = (change, id) -> {};

    public static void onChange(BiConsumer<Change, ResourceLocation> next) { listener = next; }

    private static void seenNow(ResourceLocation id) { if (memory.add(id)) listener.accept(Change.SEEN, id); }

    private static boolean learnNow(ResourceLocation id) {
        if (!memory.learn(id)) return false;
        listener.accept(Change.KNOWN, id);
        return true;
    }

    private static void freshNow(ResourceLocation id) { if (memory.markFresh(id)) listener.accept(Change.FRESH, id); }

    public record Memory(Set<ResourceLocation> seen, Set<ResourceLocation> known, Set<ResourceLocation> fresh) {}

    public static Memory memory() {
        return memory == null ? null : new Memory(memory.seenIds(), memory.knownIds(), memory.freshIds());
    }

    public static void replace(Memory merged) {
        if (memory == null) return;
        memory.replace(merged.seen(), merged.known(), merged.fresh());
        lastX = Double.NaN;
    }

    static void setLabels(LabelIndex next) {
        index = next;
        generation++;
        lastX = Double.NaN;
    }

    public static boolean standing(MapLabel label) {
        return label.requires().isEmpty() || dev.carb.frontiermap.building.MapBuildings.hasFlags(label.requires());
    }

    public static void flagsChanged() { lastX = Double.NaN; }

    public static LabelIndex index() { return index; }

    public static int generation() { return generation; }

    public static void open(Path folder) {
        close();
        memory = new LabelMemory(folder);
        lastX = Double.NaN;
        early.forEach(MapLabels::learnNow);
        early.clear();
    }

    public static void close() {
        if (memory != null) memory.close();
        memory = null;
    }

    public static boolean seen(MapLabel label) { return seen(label.id()); }

    public static boolean seen(ResourceLocation id) { return memory != null && memory.has(id); }

    public static boolean known(ResourceLocation id) { return memory != null && memory.knows(id); }

    public static boolean named(MapLabel label) {
        return seen(label.id()) && (!label.needsSource() || known(label.id()));
    }

    public static void tick(double x, double z, ResourceLocation dimension) {
        if (memory == null || index.isEmpty() || ++ticks < CHECK_TICKS) return;
        ticks = 0;
        if (!Double.isNaN(lastX) && Math.hypot(x - lastX, z - lastZ) < MOVE_BLOCKS) return;
        lastX = x;
        lastZ = z;
        List<MapLabel> near = new ArrayList<>();
        index.collect(x, z, x, z, near);
        for (MapLabel label : near)
            if (label.dimension().equals(dimension) && !label.revealedByApi() && standing(label) && !memory.has(label.id())
                    && label.shape().reaches(x, z)) {
                seenNow(label.id());
                if (label.needsSource() && memory.knows(label.id())) freshNow(label.id());
            }
    }

    public static void reveal(ResourceLocation id) {
        if (memory == null) return;
        boolean wasNamed = memory.has(id) && memory.knows(id);
        seenNow(id);
        learnNow(id);
        if (!wasNamed && index.byId(id) != null) freshNow(id);
    }

    public static boolean fresh(ResourceLocation id) { return memory != null && memory.isFresh(id); }

    public static void settle(ResourceLocation id) {
        if (memory != null && memory.settle(id)) listener.accept(Change.SETTLED, id);
    }

    public static List<MapLabel> learn(Iterable<ResourceLocation> ids) {
        if (memory == null) {
            ids.forEach(early::add);
            return List.of();
        }
        List<MapLabel> fresh = new ArrayList<>();
        for (ResourceLocation id : ids) {
            if (!learnNow(id)) continue;
            MapLabel label = index.byId(id);
            if (label == null) continue;
            fresh.add(label);
            if (memory.has(id)) freshNow(id);
        }
        return fresh;
    }
}
