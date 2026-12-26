package dev.carb.frontiermap.label;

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
 * Reads {@code assets/<namespace>/frontier_map/labels/<id>.json}, one file per name, at every client resource reload.
 * The label's id is {@code <namespace>:<file name>}; a resource pack can replace a file or switch it off.
 */
public final class LabelLoader extends SimplePreparableReloadListener<List<MapLabel>> {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final FileToIdConverter FILES = FileToIdConverter.json("frontier_map/labels");

    @Override
    protected List<MapLabel> prepare(ResourceManager manager, ProfilerFiller profiler) {
        List<MapLabel> labels = new ArrayList<>();
        for (Map.Entry<ResourceLocation, Resource> entry : FILES.listMatchingResources(manager).entrySet()) {
            ResourceLocation id = FILES.fileToId(entry.getKey());
            try (BufferedReader reader = entry.getValue().openAsReader()) {
                MapLabel label = LabelParser.parse(id, JsonParser.parseReader(reader).getAsJsonObject());
                if (label != null) labels.add(label);
            } catch (IOException | RuntimeException e) {     // one bad file loses its own name, never the others
                LOGGER.warn("Frontier Map: skipped label {}: {}", id, e.toString());
            }
        }
        return labels;
    }

    @Override
    protected void apply(List<MapLabel> labels, ResourceManager manager, ProfilerFiller profiler) {
        MapLabels.setLabels(new LabelIndex(labels));
        LOGGER.info("Frontier Map: {} place names loaded", labels.size());
    }
}
