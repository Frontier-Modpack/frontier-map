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

public final class FrontierMapApi {
    private static final List<MapLayer<MapMark>> MARKS = new CopyOnWriteArrayList<>();
    private static final List<MapLayer<MapArea>> AREAS = new CopyOnWriteArrayList<>();

    private static final List<MapLayer<MapPolyline>> LINES = new CopyOnWriteArrayList<>();
    private static final List<Supplier<List<MapSight>>> SIGHTS = new CopyOnWriteArrayList<>();
    private static BooleanSupplier enabled = () -> !net.neoforged.fml.ModList.get().isLoaded("frontier");
    private static BooleanSupplier hudVisible = () -> true;
    private static Supplier<Component> placeLabel = Component::empty;
    private static Function<String, Component> narrativeText = Component::translatable;

    private FrontierMapApi() {}

    public static void configure(BooleanSupplier enabled, BooleanSupplier hudVisible,
                                 Supplier<Component> placeLabel, Function<String, Component> narrativeText) {
        FrontierMapApi.enabled = enabled;
        FrontierMapApi.hudVisible = hudVisible;
        FrontierMapApi.placeLabel = placeLabel;
        FrontierMapApi.narrativeText = narrativeText;
    }

    public static void invalidateOverlays() { dev.carb.frontiermap.client.MapClient.invalidateOverlays(); }

    public static boolean enabled() { return enabled.getAsBoolean(); }
    public static boolean hudVisible() { return enabled() && hudVisible.getAsBoolean(); }
    public static Component placeLabel() { return placeLabel.get(); }
    public static Component text(String key) { return narrativeText.apply(key); }
    public static int minimapBottom() { return Minimap.bottom(); }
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

    public static void addSights(Supplier<List<MapSight>> source) {
        SIGHTS.add(source);
    }

    public static List<Supplier<List<MapSight>>> sightSources() {
        return SIGHTS;
    }

    public static void revealLabel(String id) {
        net.minecraft.resources.ResourceLocation label = net.minecraft.resources.ResourceLocation.tryParse(id);
        if (label != null) dev.carb.frontiermap.label.MapLabels.reveal(label);
    }

    public static void learnLabels(java.util.Collection<String> ids) {
        learnLabels(ids, true);
    }

    public static void learnLabels(java.util.Collection<String> ids, boolean announce) {
        java.util.List<net.minecraft.resources.ResourceLocation> labels = new java.util.ArrayList<>(ids.size());
        for (String id : ids) {
            net.minecraft.resources.ResourceLocation label = net.minecraft.resources.ResourceLocation.tryParse(id);
            if (label != null) labels.add(label);
        }
        java.util.List<dev.carb.frontiermap.label.MapLabel> fresh = dev.carb.frontiermap.label.MapLabels.learn(labels);
        if (announce) dev.carb.frontiermap.client.LabelCues.learned(fresh);
    }

    public static void setBuiltFlags(java.util.Collection<String> flags) {
        dev.carb.frontiermap.building.MapBuildings.setFlags(flags);
    }

    public static void setPlayerHomes(java.util.Collection<MapHome> homes) {
        dev.carb.frontiermap.building.MapBuildings.setHomes(homes);
    }

    public static boolean hasZone(String id) {
        return dev.carb.frontiermap.zone.MapZones.exists(id);
    }

    public static String zoneCommand(String id, String size) {
        return dev.carb.frontiermap.client.ZoneHint.command(id, size);
    }

    public static boolean showZone(String id, String size) {
        return dev.carb.frontiermap.client.ZoneHint.showZone(id, size);
    }

    public static boolean showArea(double x, double z, double radius) {
        return dev.carb.frontiermap.client.ZoneHint.show(net.minecraft.world.level.Level.OVERWORLD.location(),
                dev.carb.frontiermap.zone.ZoneShape.circle(x, z, radius));
    }

    public static void clearZone() {
        dev.carb.frontiermap.client.ZoneHint.clear();
    }

    public static boolean isLargeMap(Screen screen) {
        return MapScreen.showing(screen);
    }
}
