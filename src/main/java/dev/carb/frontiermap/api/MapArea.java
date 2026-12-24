package dev.carb.frontiermap.api;

import net.minecraft.network.chat.Component;

public record MapArea(int minX, int minZ, int maxX, int maxZ, int fillArgb, int strokeArgb, Component title,
                      boolean round, boolean pulse) {
    public MapArea(int minX, int minZ, int maxX, int maxZ, int fillArgb, int strokeArgb, Component title) {
        this(minX, minZ, maxX, maxZ, fillArgb, strokeArgb, title, false, false);
    }

    public static MapArea pulsingCircle(int centerX, int centerZ, int radius, int fillArgb, int strokeArgb,
                                        Component title) {
        return new MapArea(centerX - radius, centerZ - radius, centerX + radius, centerZ + radius,
                fillArgb, strokeArgb, title, true, true);
    }
}
