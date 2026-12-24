package dev.carb.frontiermap.zone;

import dev.carb.frontiermap.label.LabelShape;
import dev.carb.frontiermap.label.MapLabel;
import dev.carb.frontiermap.label.MapLabels;
import net.minecraft.resources.ResourceLocation;

import java.util.Map;

public final class MapZones {
    public static final String DEFAULT_NAMESPACE = "frontier";

    private static volatile Map<ResourceLocation, MapZone> zones = Map.of();

    private MapZones() {}

    static void setZones(Map<ResourceLocation, MapZone> next) {
        zones = Map.copyOf(next);
    }

    public static ResourceLocation idOf(String id) {
        if (id == null || id.isBlank()) return null;
        String text = id.strip();
        return text.indexOf(':') >= 0 ? ResourceLocation.tryParse(text)
                : ResourceLocation.tryBuild(DEFAULT_NAMESPACE, text);
    }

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

    private static ZoneShape shapeOf(LabelShape shape) {
        return switch (shape) {
            case LabelShape.Spot spot -> ZoneShape.circle(spot.x(), spot.z(), spot.radius());
            case LabelShape.Zone rect -> ZoneShape.rectangle(rect.west(), rect.north(), rect.east(), rect.south(), rect.margin());
            case LabelShape.Trail trail -> ZoneShape.line(trail.xs(), trail.zs(), trail.reach());
        };
    }
}
