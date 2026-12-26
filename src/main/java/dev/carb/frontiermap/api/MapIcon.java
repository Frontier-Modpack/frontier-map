package dev.carb.frontiermap.api;

import net.minecraft.resources.ResourceLocation;

/** A complete texture, with a pixel anchor and opacity. */
public record MapIcon(ResourceLocation texture, int width, int height, int anchorX, int anchorY, float opacity) {
    public static final int DEFAULT_SIZE = 6;
    public MapIcon(ResourceLocation texture, int size) { this(texture, size, size, size / 2, size / 2, 1); }
    public static MapIcon of(ResourceLocation texture) { return new MapIcon(texture, DEFAULT_SIZE); }
    /** One of the map's own 16 by 16 icons, {@code textures/gui/icon/<name>.png}, with its point in the middle. */
    public static MapIcon art(String name, float opacity) {
        return new MapIcon(ResourceLocation.fromNamespaceAndPath("frontier_map", "textures/gui/icon/" + name + ".png"),
                DEFAULT_SIZE, DEFAULT_SIZE, DEFAULT_SIZE / 2, DEFAULT_SIZE / 2, opacity);
    }
    /**
     * The sign of an owned animal, {@code textures/gui/icon/<kind>_<mine|other|stale>_o.png}: 8 px of picture with its
     * 1 px metal outline, drawn 1:1 at 10 px like the animals of the map's own list ({@code tools/gen_map_creature_icons.py}).
     */
    public static MapIcon creature(String kind, String side, float opacity) {
        return new MapIcon(ResourceLocation.fromNamespaceAndPath("frontier_map", "textures/gui/icon/" + kind + "_" + side + "_o.png"),
                10, 10, 5, 5, opacity);
    }
    public int size() { return width; }
}
