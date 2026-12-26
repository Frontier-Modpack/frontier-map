package dev.carb.frontiermap.building;

import dev.carb.frontiermap.api.MapHome;
import dev.carb.frontiermap.label.MapLabels;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * The building icons loaded from the resources and the flags that say which buildings stand. The flags come from the
 * game through {@code FrontierMapApi#setBuiltFlags} (in the pack: Frontier Core, from the server, only when they change
 * and at login); without them only the buildings with no condition show. The players' homes come the same way
 * ({@code FrontierMapApi#setPlayerHomes}) and join the list with their own icons, above the town's houses and under its
 * shops. Client thread only.
 */
public final class MapBuildings {
    /** The order of the homes the player lives in and of everybody else's: over the town's houses (10), under shops (50). */
    public static final int OWN_HOME_ORDER = 30, OTHER_HOME_ORDER = 20;
    private static final ResourceLocation OWN_HOME = ResourceLocation.fromNamespaceAndPath("frontier_map", "textures/gui/building/home_own.png");
    private static final ResourceLocation OTHER_HOME = ResourceLocation.fromNamespaceAndPath("frontier_map", "textures/gui/building/home_other.png");
    private static final ResourceLocation OVERWORLD = ResourceLocation.withDefaultNamespace("overworld");
    private static List<MapBuilding> files = List.of();
    private static List<MapBuilding> homes = List.of();
    private static List<MapBuilding> buildings = List.of();
    private static Set<String> flags = Set.of();

    private MapBuildings() {}

    /** Sorted by order, highest first: those win where two icons would touch. */
    static void setBuildings(List<MapBuilding> loaded) {
        files = List.copyOf(loaded);
        merge();
    }

    /** The players' homes now, replacing the old ones; an empty list at logout. */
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

    /** The flags of the world now, replacing the old ones. */
    public static void setFlags(Collection<String> next) {
        flags = Set.copyOf(next);
        MapLabels.flagsChanged();
    }

    /** Whether every one of these flags is set. */
    public static boolean hasFlags(List<String> required) { return flags.containsAll(required); }

    /** Forgotten when leaving the world: the next one sends its own. */
    public static void clearFlags() {
        flags = Set.of();
        MapLabels.flagsChanged();
    }

    /** The homes too are of the world just left. */
    public static void clearHomes() {
        if (homes.isEmpty()) return;
        homes = List.of();
        merge();
    }

    /** Whether the building stands (all its flags are set) and its place has been found, if it asks for one. */
    public static boolean shown(MapBuilding building) {
        return flags.containsAll(building.requires())
                && (building.foundWith() == null || MapLabels.seen(building.foundWith()));
    }
}
