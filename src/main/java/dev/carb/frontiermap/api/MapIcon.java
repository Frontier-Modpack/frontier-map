package dev.carb.frontiermap.api;

import net.minecraft.resources.ResourceLocation;

public record MapIcon(ResourceLocation texture, int width, int height, int anchorX, int anchorY, float opacity) {
    public static final int DEFAULT_SIZE = 6;
    public MapIcon(ResourceLocation texture, int size) { this(texture, size, size, size / 2, size / 2, 1); }
    public static MapIcon of(ResourceLocation texture) { return new MapIcon(texture, DEFAULT_SIZE); }
    public static MapIcon art(String name, float opacity) {
        return new MapIcon(ResourceLocation.fromNamespaceAndPath("frontier_map", "textures/gui/icon/" + name + ".png"),
                DEFAULT_SIZE, DEFAULT_SIZE, DEFAULT_SIZE / 2, DEFAULT_SIZE / 2, opacity);
    }
    public static MapIcon creature(String kind, String side, float opacity) {
        return new MapIcon(ResourceLocation.fromNamespaceAndPath("frontier_map", "textures/gui/icon/" + kind + "_" + side + "_o.png"),
                10, 10, 5, 5, opacity);
    }
    public int size() { return width; }
}
