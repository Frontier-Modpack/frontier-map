package dev.carb.frontiermap.api;

import net.minecraft.client.Minecraft;

import java.util.Map;

@FunctionalInterface
public interface MapLayer<T> {
    void collect(Minecraft minecraft, Map<String, T> out);
}
