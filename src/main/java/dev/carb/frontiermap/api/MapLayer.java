package dev.carb.frontiermap.api;

import net.minecraft.client.Minecraft;

import java.util.Map;

/**
 * Something that fills the map: same shape as Frontier Core's {@code MapOverlays.Layer}, so its {@code collect} methods
 * move over almost as they are. Called on the client thread, a couple of times a second and only while a map is showing.
 *
 * @param <T> {@link MapMark} or {@link MapArea}
 */
@FunctionalInterface
public interface MapLayer<T> {
    /** Puts what should be on the map now into {@code out}, under ids that stay the same between calls. */
    void collect(Minecraft minecraft, Map<String, T> out);
}
