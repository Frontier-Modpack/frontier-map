package dev.carb.frontiermap.label;

import net.minecraft.resources.ResourceLocation;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * The loaded place names and what this player has found. Client thread only (the index is swapped on reload, which also
 * runs there). Discovery is one cheap check a second, and only after the player has moved a few blocks.
 */
public final class MapLabels {
    private static final int CHECK_TICKS = 20;
    private static final double MOVE_BLOCKS = 4;

    /** Swapped whole at a reload; also read by the zone lookup, which may run off the client thread. */
    private static volatile LabelIndex index = LabelIndex.EMPTY;
    private static LabelMemory memory;
    /** Names learned before the world was open (a login packet may come first): applied by {@link #open}. */
    private static final List<ResourceLocation> early = new ArrayList<>();
    private static int generation;
    private static int ticks;
    private static double lastX = Double.NaN, lastZ;

    private MapLabels() {}

    /** What changed in the player's memory of places, told to whoever keeps a copy (the server's, through the client sync). */
    public enum Change { SEEN, KNOWN, FRESH, SETTLED }

    private static BiConsumer<Change, ResourceLocation> listener = (change, id) -> {};

    /** Client thread only; one listener. */
    public static void onChange(BiConsumer<Change, ResourceLocation> next) { listener = next; }

    private static void seenNow(ResourceLocation id) { if (memory.add(id)) listener.accept(Change.SEEN, id); }

    private static boolean learnNow(ResourceLocation id) {
        if (!memory.learn(id)) return false;
        listener.accept(Change.KNOWN, id);
        return true;
    }

    private static void freshNow(ResourceLocation id) { if (memory.markFresh(id)) listener.accept(Change.FRESH, id); }

    /** The places seen, names known and names waiting for their ink, or null before the world is open. */
    public record Memory(Set<ResourceLocation> seen, Set<ResourceLocation> known, Set<ResourceLocation> fresh) {}

    public static Memory memory() {
        return memory == null ? null : new Memory(memory.seenIds(), memory.knownIds(), memory.freshIds());
    }

    /** Puts in a merged memory (from the server's copy) without telling the listener. Client thread only. */
    public static void replace(Memory merged) {
        if (memory == null) return;
        memory.replace(merged.seen(), merged.known(), merged.fresh());
        lastX = Double.NaN;
    }

    static void setLabels(LabelIndex next) {
        index = next;
        generation++;
        lastX = Double.NaN;      // the next check looks again where the player stands
    }

    /** Whether the label exists now: all the flags it requires are set. Cheap, no state of its own. */
    public static boolean standing(MapLabel label) {
        return label.requires().isEmpty() || dev.carb.frontiermap.building.MapBuildings.hasFlags(label.requires());
    }

    /** The built flags changed: look again where the player stands (a label may have just appeared). */
    public static void flagsChanged() { lastX = Double.NaN; }

    public static LabelIndex index() { return index; }

    /** Changes whenever the labels are reloaded: caches built from them are stale. */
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

    /** Whether the player has found the place with this id (by walking or through the API). */
    public static boolean seen(ResourceLocation id) { return memory != null && memory.has(id); }

    /** Whether the player has learned the name with this id (a source, or the place itself when it needs none). */
    public static boolean known(ResourceLocation id) { return memory != null && memory.knows(id); }

    /**
     * Whether the map writes the name: the place found and, for {@code "learn": "source"}, its name learned. A place
     * found without its name shows a «?»; a name learned without the place shows nothing.
     */
    public static boolean named(MapLabel label) {
        return seen(label.id()) && (!label.needsSource() || known(label.id()));
    }

    /** Called every client tick while the map is active; only acts once a second and after the player has moved. */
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
                if (label.needsSource() && memory.knows(label.id())) freshNow(label.id());   // the «?» becomes a name
            }
    }

    /**
     * Finds a name without walking there (labels with {@code "reveal": "api"}). Idempotent, saved with the others; does
     * nothing before the world is open. Client thread only.
     */
    public static void reveal(ResourceLocation id) {
        if (memory == null) return;
        boolean wasNamed = memory.has(id) && memory.knows(id);
        seenNow(id);
        learnNow(id);
        if (!wasNamed && index.byId(id) != null) freshNow(id);
    }

    /** Whether this name appeared on the map and still waits for its ink animation on the large map. */
    public static boolean fresh(ResourceLocation id) { return memory != null && memory.isFresh(id); }

    /** The ink animation of this name is over: forgotten, saved. */
    public static void settle(ResourceLocation id) {
        if (memory != null && memory.settle(id)) listener.accept(Change.SETTLED, id);
    }

    /**
     * Learns names (place unseen or not): saved, idempotent; before the world is open they wait for it. Ids of
     * no label are kept
     * too, so a label added later finds them. Client thread only. Returns the labels whose names are really new, for the
     * signs that tell the player (sound, minimap line); names that wait for the world to open give none.
     */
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
            if (memory.has(id)) freshNow(id);    // the place is already found: its «?» becomes a name
        }
        return fresh;
    }
}
