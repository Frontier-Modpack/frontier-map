package dev.carb.frontiermap.label;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/**
 * Reads one label file. Format, all keys but the shape optional:
 * <pre>
 * { "kind": "peak",                       // town, region, water, peak, place, mine, deposit, ruin, street
 *   "name": "Toad Peak",                  // a proper name, never translated
 *   "translate": "some.lang.key",         // or a language key
 *   "biome": "mypack:frost_peaks",        // or a biome id: its name follows the game language
 *   "at": [x, z], "radius": 40,           // a point and its discovery radius
 *   "area": [minX, minZ, maxX, maxZ],     // or a rectangle (the name sits on "at" when both are given)
 *   "path": [[x, z], ...],                // or a line, the name runs along it
 *   "width": 10,                          // blocks across the line (default 4): on it when wide, beside it when narrow
 *   "dimension": "minecraft:overworld",
 *   "min_zoom": 0.5, "max_zoom": 8,       // real pixels per block, instead of the kind's range
 *   "reveal": "walk",                     // "walk" (default): found by passing through; "api": only FrontierMapApi#revealLabel
 *   "requires": "mypack:site/old_mill", // optional: a flag (or a list, all needed) from FrontierMapApi#setBuiltFlags,
 *                                         // like a building's; until set the label is not drawn nor found by walking
 *   "enabled": true }
 * </pre>
 */
final class LabelParser {
    private static final ResourceLocation OVERWORLD = ResourceLocation.withDefaultNamespace("overworld");

    /** Blocks across a line on the ground when its file gives no {@code width}: a creek or a street. */
    private static final double DEFAULT_WIDTH = 4;

    private LabelParser() {}

    /** The label, or null when the file is switched off or has no name; throws on a malformed file. */
    static MapLabel parse(ResourceLocation id, JsonObject o) {
        if (o.has("enabled") && !o.get("enabled").getAsBoolean()) return null;
        LabelKind kind = LabelKind.byName(string(o, "kind", ""));
        if (kind == null) throw new IllegalArgumentException("unknown kind '" + string(o, "kind", "") + "'");
        Component text = text(o);
        if (text == null) return null;
        double radius = o.has("radius") ? o.get("radius").getAsDouble() : kind.reach;
        LabelShape shape = shape(o, radius);
        ResourceLocation dimension = o.has("dimension") ? ResourceLocation.parse(o.get("dimension").getAsString()) : OVERWORLD;
        double min = o.has("min_zoom") ? o.get("min_zoom").getAsDouble() : kind.minZoom;
        double max = o.has("max_zoom") ? o.get("max_zoom").getAsDouble() : kind.maxZoom;
        String reveal = string(o, "reveal", "walk");
        if (!reveal.equals("walk") && !reveal.equals("api"))
            throw new IllegalArgumentException("reveal is 'walk' or 'api', not '" + reveal + "'");
        String learn = string(o, "learn", "sight");
        if (!learn.equals("sight") && !learn.equals("source"))
            throw new IllegalArgumentException("learn is 'sight' or 'source', not '" + learn + "'");
        return new MapLabel(id, kind, text, dimension, shape, min, max, reveal.equals("api"), learn.equals("source"),
                dev.carb.frontiermap.building.BuildingLoader.requires(o.get("requires")));
    }

    private static Component text(JsonObject o) {
        String name = string(o, "name", "").strip();
        if (!name.isEmpty()) return Component.literal(name);
        String key = string(o, "translate", "");
        if (!key.isEmpty()) return Component.translatable(key);
        String biome = string(o, "biome", "");
        if (!biome.isEmpty()) {
            ResourceLocation b = ResourceLocation.parse(biome);
            return Component.translatable("biome." + b.getNamespace() + "." + b.getPath().replace('/', '.'));
        }
        return null;
    }

    private static LabelShape shape(JsonObject o, double radius) {
        if (o.has("path")) {
            JsonArray points = o.getAsJsonArray("path");
            if (points.size() < 2) throw new IllegalArgumentException("a path needs two points");
            double[] xs = new double[points.size()], zs = new double[points.size()];
            for (int i = 0; i < xs.length; i++) {
                JsonArray p = points.get(i).getAsJsonArray();
                xs[i] = p.get(0).getAsDouble();
                zs[i] = p.get(1).getAsDouble();
            }
            return LabelShape.Trail.of(xs, zs, radius, o.has("width") ? o.get("width").getAsDouble() : DEFAULT_WIDTH);
        }
        if (o.has("area")) {
            JsonArray a = o.getAsJsonArray("area");
            if (a.size() != 4) throw new IllegalArgumentException("an area is [minX, minZ, maxX, maxZ]");
            double west = Math.min(a.get(0).getAsDouble(), a.get(2).getAsDouble());
            double east = Math.max(a.get(0).getAsDouble(), a.get(2).getAsDouble());
            double north = Math.min(a.get(1).getAsDouble(), a.get(3).getAsDouble());
            double south = Math.max(a.get(1).getAsDouble(), a.get(3).getAsDouble());
            double ax = (west + east) / 2, az = (north + south) / 2;
            if (o.has("at")) {
                JsonArray at = o.getAsJsonArray("at");
                ax = at.get(0).getAsDouble();
                az = at.get(1).getAsDouble();
            }
            return new LabelShape.Zone(west, north, east, south, ax, az, o.has("radius") ? radius : 0);
        }
        if (o.has("at")) {
            JsonArray at = o.getAsJsonArray("at");
            return new LabelShape.Spot(at.get(0).getAsDouble(), at.get(1).getAsDouble(), radius);
        }
        throw new IllegalArgumentException("needs one of at, area or path");
    }

    private static String string(JsonObject o, String key, String fallback) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? fallback : e.getAsString();
    }
}
