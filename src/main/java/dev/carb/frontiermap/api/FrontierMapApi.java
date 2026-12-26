package dev.carb.frontiermap.api;

import dev.carb.frontiermap.client.MapScreen;
import net.minecraft.client.gui.screens.Screen;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.function.Function;
import net.minecraft.network.chat.Component;
import dev.carb.frontiermap.client.Minimap;
import java.util.concurrent.CopyOnWriteArrayList;

/** What other mods use. Client only: call it from client code, after checking {@code ModList.isLoaded("frontier_map")}. */
public final class FrontierMapApi {
    private static final List<MapLayer<MapMark>> MARKS = new CopyOnWriteArrayList<>();
    private static final List<MapLayer<MapArea>> AREAS = new CopyOnWriteArrayList<>();

    private static final List<MapLayer<MapPolyline>> LINES = new CopyOnWriteArrayList<>();
    private static final List<Supplier<List<MapSight>>> SIGHTS = new CopyOnWriteArrayList<>();
    /** Alone the map is simply on; with Frontier Core its client option decides, through {@link #configure}. */
    private static BooleanSupplier enabled = () -> !net.neoforged.fml.ModList.get().isLoaded("frontier");
    private static BooleanSupplier hudVisible = () -> true;
    private static Supplier<Component> placeLabel = Component::empty;
    private static Function<String, Component> narrativeText = Component::translatable;

    private FrontierMapApi() {}

    /** Runtime hooks keep Core optional and its client configuration authoritative. */
    public static void configure(BooleanSupplier enabled, BooleanSupplier hudVisible,
                                 Supplier<Component> placeLabel, Function<String, Component> narrativeText) {
        FrontierMapApi.enabled = enabled;
        FrontierMapApi.hudVisible = hudVisible;
        FrontierMapApi.placeLabel = placeLabel;
        FrontierMapApi.narrativeText = narrativeText;
    }

    /** Clear references before disposing composed icons; fresh snapshots are collected on the next client tick. */
    public static void invalidateOverlays() { dev.carb.frontiermap.client.MapClient.invalidateOverlays(); }

    public static boolean enabled() { return enabled.getAsBoolean(); }
    public static boolean hudVisible() { return enabled() && hudVisible.getAsBoolean(); }
    public static Component placeLabel() { return placeLabel.get(); }
    public static Component text(String key) { return narrativeText.apply(key); }
    public static int minimapBottom() { return Minimap.bottom(); }
    /** True when the map already draws this animal from the server's list of owned animals (players' herds and pets). */
    public static boolean drawsCreature(java.util.UUID id) { return dev.carb.frontiermap.client.MapPeople.hasCreature(id); }
    public static void addLines(MapLayer<MapPolyline> layer) { LINES.add(layer); }
    public static List<MapLayer<MapPolyline>> lineLayers() { return LINES; }

    public static void addMarks(MapLayer<MapMark> layer) {
        MARKS.add(layer);
    }

    public static void addAreas(MapLayer<MapArea> layer) {
        AREAS.add(layer);
    }

    public static List<MapLayer<MapMark>> markLayers() {
        return MARKS;
    }

    public static List<MapLayer<MapArea>> areaLayers() {
        return AREAS;
    }

    /** Places shown by a small sign in the player's view. Read every frame: return the same list until it changes. */
    public static void addSights(Supplier<List<MapSight>> source) {
        SIGHTS.add(source);
    }

    public static List<Supplier<List<MapSight>>> sightSources() {
        return SIGHTS;
    }

    /**
     * Finds a place and its name together, as a buried deposit at its first strike: the label id is {@code
     * <namespace>:<file name>} of its
     * file in {@code frontier_map/labels/}, whose {@code "reveal"} is {@code "api"} (walking never finds those). Safe to
     * repeat, saved with the names found by walking. Client thread only, after the world is open.
     */
    public static void revealLabel(String id) {
        net.minecraft.resources.ResourceLocation label = net.minecraft.resources.ResourceLocation.tryParse(id);
        if (label != null) dev.carb.frontiermap.label.MapLabels.reveal(label);
    }

    /**
     * Teaches names: ids as for {@link #revealLabel}, of labels with {@code "learn": "source"}. The name is
     * written once the player has also found the place; until then a found place shows a «?»,
     * and a name learned elsewhere does not give the place away. Send only the new ones, or all of them at login: it is
     * idempotent and saved with the names found. Names really new give the signs (a pen on paper once per call, the ink
     * on the large map, the name under the minimap when the player stands in the place); see {@link
     * #learnLabels(java.util.Collection, boolean)}
     * for what is only restored. Client thread only.
     */
    public static void learnLabels(java.util.Collection<String> ids) {
        learnLabels(ids, true);
    }

    /**
     * As {@link #learnLabels(java.util.Collection)}; with {@code announce} false (the names sent at login, what the player
     * already knew) they are saved without any sign.
     */
    public static void learnLabels(java.util.Collection<String> ids, boolean announce) {
        java.util.List<net.minecraft.resources.ResourceLocation> labels = new java.util.ArrayList<>(ids.size());
        for (String id : ids) {
            net.minecraft.resources.ResourceLocation label = net.minecraft.resources.ResourceLocation.tryParse(id);
            if (label != null) labels.add(label);
        }
        java.util.List<dev.carb.frontiermap.label.MapLabel> fresh = dev.carb.frontiermap.label.MapLabels.learn(labels);
        if (announce) dev.carb.frontiermap.client.LabelCues.learned(fresh);
    }

    // --- building icons ---

    /**
     * The flags of the world that say which buildings stand, replacing those given before: a building file in
     * {@code frontier_map/buildings/} shows its icon only when every flag of its {@code "requires"} is here (those with
     * none always show). Flags are free text chosen by the caller; Frontier Core sends {@code <ns>:site/<id>} for a
     * finished building site, {@code <ns>:change/<id>} for a town change placed and {@code <ns>:arrival/<id>} for an
     * arrival given. Call it only when they change and after login; they are forgotten at logout. Client thread only.
     */
    public static void setBuiltFlags(java.util.Collection<String> flags) {
        dev.carb.frontiermap.building.MapBuildings.setFlags(flags);
    }

    /**
     * The players' homes, replacing those given before: each shows on both maps with the building icons,
     * one picture for the homes this player lives in and another for everybody else's, with its title as the tooltip of
     * the large map. Frontier Core sends them at login and when a home is bought, freed or shared. Forgotten at logout.
     * Client thread only.
     */
    public static void setPlayerHomes(java.util.Collection<MapHome> homes) {
        dev.carb.frontiermap.building.MapBuildings.setHomes(homes);
    }

    // --- zones of hints ---

    /**
     * Whether a hint can point to this zone: the id ({@code bitter_lake}, or with a namespace, {@code frontier} when
     * none is written) of a file in {@code frontier_map/zones/} or, failing that, of a place name in
     * {@code frontier_map/labels/}. Reads tables swapped whole at a resource reload: safe from any thread.
     */
    public static boolean hasZone(String id) {
        return dev.carb.frontiermap.zone.MapZones.exists(id);
    }

    /**
     * The client command that opens the large map on a zone, for a {@code ClickEvent.Action.RUN_COMMAND} in a text (chat,
     * books and any screen that passes its clicks to {@code Screen#handleComponentClicked}). {@code size} is
     * {@code small}, {@code medium} or {@code large}; anything else is medium. The command never reaches the server.
     */
    public static String zoneCommand(String id, String size) {
        return dev.carb.frontiermap.client.ZoneHint.command(id, size);
    }

    /**
     * Opens the large map framed on a zone, widened by {@code size}, with the area washed over it; the area stays on the
     * maps until the player walks into it or another is opened. No point, no centre mark, no coordinates, and the place's
     * name only if the player has already found it. False (and nothing happens) without such a zone, with the map off
     * or in another dimension. Client thread only.
     */
    public static boolean showZone(String id, String size) {
        return dev.carb.frontiermap.client.ZoneHint.showZone(id, size);
    }

    /** The same for any round area: {@code radius} blocks around a point of the Overworld, drawn as it is. */
    public static boolean showArea(double x, double z, double radius) {
        return dev.carb.frontiermap.client.ZoneHint.show(net.minecraft.world.level.Level.OVERWORLD.location(),
                dev.carb.frontiermap.zone.ZoneShape.circle(x, z, radius));
    }

    /** Forgets the area of the last hint, if any. Client thread only. */
    public static void clearZone() {
        dev.carb.frontiermap.client.ZoneHint.clear();
    }

    /** True for the large map, the one screen that does not stop walking on a trail. */
    public static boolean isLargeMap(Screen screen) {
        return MapScreen.showing(screen);
    }
}
