package dev.carb.frontiermap.zone;

import dev.carb.frontiermap.label.LabelShape;
import dev.carb.frontiermap.label.MapLabel;
import dev.carb.frontiermap.label.MapLabels;
import net.minecraft.resources.ResourceLocation;

import java.util.Map;

/**
 * The zones hints can point to. An id is looked up first among the zone files ({@code frontier_map/zones/}), then among
 * the place names ({@code frontier_map/labels/}); without a namespace it is {@code frontier}. Both tables are swapped
 * whole at a resource reload, so a lookup is safe from any thread (in singleplayer the server thread parses texts too).
 */
public final class MapZones {
    /** The namespace of an id written without one. */
    public static final String DEFAULT_NAMESPACE = "frontier";

    private static volatile Map<ResourceLocation, MapZone> zones = Map.of();

    private MapZones() {}

    static void setZones(Map<ResourceLocation, MapZone> next) {
        zones = Map.copyOf(next);
    }

    /** {@code bitter_lake} or {@code frontier:bitter_lake}; null if it is not a valid id. */
    public static ResourceLocation idOf(String id) {
        if (id == null || id.isBlank()) return null;
        String text = id.strip();
        return text.indexOf(':') >= 0 ? ResourceLocation.tryParse(text)
                : ResourceLocation.tryBuild(DEFAULT_NAMESPACE, text);
    }

    /** The zone at its own radius, or null if neither a zone file nor a place name has this id. */
    public static MapZone find(String id) {
        ResourceLocation key = idOf(id);
        if (key == null) return null;
        MapZone own = zones.get(key);
        if (own != null) return own;
        MapLabel label = MapLabels.index().byId(key);
        return label == null ? null : new MapZone(key, label.dimension(), shapeOf(label.shape()));
    }

    public static boolean exists(String id) {
        return find(id) != null;
    }

    /** A place name as a zone: its point, rectangle or line, with the reach a player needs to find the name. */
    private static ZoneShape shapeOf(LabelShape shape) {
        return switch (shape) {
            case LabelShape.Spot spot -> ZoneShape.circle(spot.x(), spot.z(), spot.radius());
            case LabelShape.Zone rect -> ZoneShape.rectangle(rect.west(), rect.north(), rect.east(), rect.south(), rect.margin());
            case LabelShape.Trail trail -> ZoneShape.line(trail.xs(), trail.zs(), trail.reach());
        };
    }
}
