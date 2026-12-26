package dev.carb.frontiermap.zone;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import org.slf4j.Logger;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * Reads {@code assets/<namespace>/frontier_map/zones/<id>.json} at every client resource reload. The zone's id is
 * {@code <namespace>:<file name>}. Format, only the shape is required:
 * <pre>
 * { "center": [x, z], "radius": 80,          // a point and the blocks around it ("at" is the same as "center")
 *   "path": [[x, z], ...], "radius": 40,     // or a line widened by the radius
 *   "area": [minX, minZ, maxX, maxZ],        // or a rectangle, widened by "radius" if given
 *   "dimension": "minecraft:overworld",
 *   "enabled": true,
 *   "note": "for whoever writes the file" }
 * </pre>
 * A point or a line without {@code radius} takes {@link #DEFAULT_RADIUS}. A broken file loses only its own zone.
 */
public final class ZoneLoader extends SimplePreparableReloadListener<Map<ResourceLocation, MapZone>> {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final FileToIdConverter FILES = FileToIdConverter.json("frontier_map/zones");
    private static final ResourceLocation OVERWORLD = ResourceLocation.withDefaultNamespace("overworld");
    static final double DEFAULT_RADIUS = 48;

    @Override
    protected Map<ResourceLocation, MapZone> prepare(ResourceManager manager, ProfilerFiller profiler) {
        Map<ResourceLocation, MapZone> zones = new HashMap<>();
        for (Map.Entry<ResourceLocation, Resource> entry : FILES.listMatchingResources(manager).entrySet()) {
            ResourceLocation id = FILES.fileToId(entry.getKey());
            try (BufferedReader reader = entry.getValue().openAsReader()) {
                MapZone zone = parse(id, JsonParser.parseReader(reader).getAsJsonObject());
                if (zone != null) zones.put(id, zone);
            } catch (IOException | RuntimeException e) {
                LOGGER.warn("Frontier Map: skipped zone {}: {}", id, e.toString());
            }
        }
        return zones;
    }

    @Override
    protected void apply(Map<ResourceLocation, MapZone> zones, ResourceManager manager, ProfilerFiller profiler) {
        MapZones.setZones(zones);
        LOGGER.info("Frontier Map: {} hint zones loaded", zones.size());
    }

    /** Null when switched off; throws on a malformed file. */
    static MapZone parse(ResourceLocation id, JsonObject o) {
        if (o.has("enabled") && !o.get("enabled").getAsBoolean()) return null;
        ResourceLocation dimension = o.has("dimension") ? ResourceLocation.parse(o.get("dimension").getAsString()) : OVERWORLD;
        Double given = o.has("radius") ? o.get("radius").getAsDouble() : null;
        if (given != null && (given < 0 || given.isNaN() || given.isInfinite()))
            throw new IllegalArgumentException("radius must be zero or more");
        ZoneShape shape;
        if (o.has("path")) {
            JsonArray points = o.getAsJsonArray("path");
            double[] xs = new double[points.size()], zs = new double[points.size()];
            for (int i = 0; i < xs.length; i++) {
                JsonArray p = points.get(i).getAsJsonArray();
                xs[i] = p.get(0).getAsDouble();
                zs[i] = p.get(1).getAsDouble();
            }
            shape = ZoneShape.line(xs, zs, given != null ? given : DEFAULT_RADIUS);
        } else if (o.has("area")) {
            JsonArray a = o.getAsJsonArray("area");
            if (a.size() != 4) throw new IllegalArgumentException("an area is [minX, minZ, maxX, maxZ]");
            shape = ZoneShape.rectangle(a.get(0).getAsDouble(), a.get(1).getAsDouble(), a.get(2).getAsDouble(),
                    a.get(3).getAsDouble(), given != null ? given : 0);
        } else {
            JsonArray at = o.has("center") ? o.getAsJsonArray("center") : o.has("at") ? o.getAsJsonArray("at") : null;
            if (at == null) throw new IllegalArgumentException("needs one of center, path or area");
            if (at.size() != 2) throw new IllegalArgumentException("center is [x, z]");
            shape = ZoneShape.circle(at.get(0).getAsDouble(), at.get(1).getAsDouble(), given != null ? given : DEFAULT_RADIUS);
        }
        return new MapZone(id, dimension, shape);
    }
}
