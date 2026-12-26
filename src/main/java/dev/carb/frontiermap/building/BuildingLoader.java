package dev.carb.frontiermap.building;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Reads {@code assets/<namespace>/frontier_map/buildings/<id>.json} at every client resource reload, one file per
 * building. The building's id is {@code <namespace>:<file name>}. Format:
 * <pre>
 * { "icon": "sheriff",                       // textures/gui/building/sheriff.png of frontier_map, or "ns:name"
 *   "name": "Saloon",                        // a proper name, never translated
 *   "translate": "some.lang.key",            // or a language key (the narrative language of the API)
 *   "at": [x, z],                            // the middle of the building
 *   "requires": "mypack:site/butcher_shop",  // a flag set by FrontierMapApi#setBuiltFlags, or a list of them (all
 *                                            // must hold); "always" or nothing: the building always stands
 *   "found_with": "mypack:old_town",         // optional: only after this place name is found
 *   "order": 50,                             // optional: higher wins where two icons would touch
 *   "dimension": "minecraft:overworld",
 *   "enabled": true,
 *   "note": "for whoever writes the file" }
 * </pre>
 * A broken file loses only its own building and leaves a warning in the log.
 */
public final class BuildingLoader extends SimplePreparableReloadListener<List<MapBuilding>> {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final FileToIdConverter FILES = FileToIdConverter.json("frontier_map/buildings");
    private static final ResourceLocation OVERWORLD = ResourceLocation.withDefaultNamespace("overworld");
    /** The word that means no condition. */
    public static final String ALWAYS = "always";
    static final int DEFAULT_ORDER = 50;

    @Override
    protected List<MapBuilding> prepare(ResourceManager manager, ProfilerFiller profiler) {
        List<MapBuilding> buildings = new ArrayList<>();
        for (Map.Entry<ResourceLocation, Resource> entry : FILES.listMatchingResources(manager).entrySet()) {
            ResourceLocation id = FILES.fileToId(entry.getKey());
            try (BufferedReader reader = entry.getValue().openAsReader()) {
                MapBuilding building = parse(id, JsonParser.parseReader(reader).getAsJsonObject());
                if (building != null) buildings.add(building);
            } catch (IOException | RuntimeException e) {
                LOGGER.warn("Frontier Map: skipped building {}: {}", id, e.toString());
            }
        }
        return buildings;
    }

    @Override
    protected void apply(List<MapBuilding> buildings, ResourceManager manager, ProfilerFiller profiler) {
        MapBuildings.setBuildings(buildings);
        LOGGER.info("Frontier Map: {} building icons loaded", buildings.size());
    }

    /** Null when switched off; throws on a malformed file. */
    public static MapBuilding parse(ResourceLocation id, JsonObject o) {
        if (o.has("enabled") && !o.get("enabled").getAsBoolean()) return null;
        String icon = string(o, "icon", "");
        if (icon.isBlank()) throw new IllegalArgumentException("needs an icon");
        ResourceLocation iconId = icon.indexOf(':') >= 0 ? ResourceLocation.parse(icon)
                : ResourceLocation.fromNamespaceAndPath("frontier_map", icon);
        ResourceLocation texture = iconId.withPath(p -> "textures/gui/building/" + p + ".png");
        String name = string(o, "name", "").strip();
        String translate = string(o, "translate", "").strip();
        if (name.isEmpty() && translate.isEmpty()) throw new IllegalArgumentException("needs a name or a translate key");
        JsonArray at = o.has("at") ? o.getAsJsonArray("at") : null;
        if (at == null || at.size() != 2) throw new IllegalArgumentException("at is [x, z]");
        ResourceLocation dimension = o.has("dimension") ? ResourceLocation.parse(o.get("dimension").getAsString()) : OVERWORLD;
        String found = string(o, "found_with", "").strip();
        int order = o.has("order") ? o.get("order").getAsInt() : DEFAULT_ORDER;
        return new MapBuilding(id, texture, name.isEmpty() ? null : net.minecraft.network.chat.Component.literal(name), translate.isEmpty() ? null : translate,
                (int) Math.floor(at.get(0).getAsDouble()), (int) Math.floor(at.get(1).getAsDouble()), dimension,
                requires(o.get("requires")), found.isEmpty() ? null : ResourceLocation.parse(found), order);
    }

    /** Nothing, {@code "always"}, a flag or a list of flags; "always" in a list counts for nothing. */
    public static List<String> requires(JsonElement e) {
        List<String> out = new ArrayList<>();
        if (e == null || e.isJsonNull()) return out;
        if (e.isJsonArray()) {
            for (JsonElement flag : e.getAsJsonArray()) add(out, flag.getAsString());
        } else add(out, e.getAsString());
        return out;
    }

    private static void add(List<String> out, String flag) {
        String text = flag.strip();
        if (text.isEmpty()) throw new IllegalArgumentException("empty flag in requires");
        if (!text.equals(ALWAYS)) out.add(text);
    }

    private static String string(JsonObject o, String key, String fallback) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? fallback : e.getAsString();
    }
}
