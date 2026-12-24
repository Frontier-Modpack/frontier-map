package dev.carb.frontiermap.building;

import dev.carb.frontiermap.api.MapHome;
import dev.carb.frontiermap.label.MapLabels;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

public final class MapBuildings {
    public static final int OWN_HOME_ORDER = 30, OTHER_HOME_ORDER = 20;
    private static final ResourceLocation OWN_HOME = ResourceLocation.fromNamespaceAndPath("frontier_map", "textures/gui/building/home_own.png");
    private static final ResourceLocation OTHER_HOME = ResourceLocation.fromNamespaceAndPath("frontier_map", "textures/gui/building/home_other.png");
    private static final ResourceLocation OVERWORLD = ResourceLocation.withDefaultNamespace("overworld");
    private static List<MapBuilding> files = List.of();
    private static List<MapBuilding> homes = List.of();
    private static List<MapBuilding> buildings = List.of();
    private static Set<String> flags = Set.of();

    private MapBuildings() {}

    static void setBuildings(List<MapBuilding> loaded) {
        files = List.copyOf(loaded);
        merge();
    }

    public static void setHomes(Collection<MapHome> next) {
        List<MapBuilding> out = new ArrayList<>(next.size());
        int i = 0;
        for (MapHome home : next)
            out.add(new MapBuilding(ResourceLocation.fromNamespaceAndPath("frontier_map", "home/" + i++),
                    home.own() ? OWN_HOME : OTHER_HOME, home.title(), null, home.x(), home.z(), OVERWORLD, List.of(), null,
                    home.own() ? OWN_HOME_ORDER : OTHER_HOME_ORDER));
        homes = List.copyOf(out);
        merge();
    }

    private static void merge() {
        List<MapBuilding> sorted = new ArrayList<>(files.size() + homes.size());
        sorted.addAll(files);
        sorted.addAll(homes);
        sorted.sort(Comparator.comparingInt(MapBuilding::order).reversed().thenComparing(b -> b.id().toString()));
        buildings = List.copyOf(sorted);
    }

    public static List<MapBuilding> all() { return buildings; }

    public static void setFlags(Collection<String> next) {
        flags = Set.copyOf(next);
        MapLabels.flagsChanged();
    }

    public static boolean hasFlags(List<String> required) { return flags.containsAll(required); }

    public static void clearFlags() {
        flags = Set.of();
        MapLabels.flagsChanged();
    }

    public static void clearHomes() {
        if (homes.isEmpty()) return;
        homes = List.of();
        merge();
    }

    public static boolean shown(MapBuilding building) {
        return flags.containsAll(building.requires())
                && (building.foundWith() == null || MapLabels.seen(building.foundWith()));
    }
}
