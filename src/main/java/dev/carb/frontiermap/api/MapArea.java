package dev.carb.frontiermap.api;

import net.minecraft.network.chat.Component;

/**
 * A rectangle of blocks (both corners inclusive), with ARGB fill and outline. {@code title} may be null.
 * {@code round}: the ellipse inside the rectangle (a circle for a square). {@code pulse}: fill and outline throb,
 * worked out at drawing time (about once a second, never fully gone), so the layer is not collected again for it.
 */
public record MapArea(int minX, int minZ, int maxX, int maxZ, int fillArgb, int strokeArgb, Component title,
                      boolean round, boolean pulse) {
    public MapArea(int minX, int minZ, int maxX, int maxZ, int fillArgb, int strokeArgb, Component title) {
        this(minX, minZ, maxX, maxZ, fillArgb, strokeArgb, title, false, false);
    }

    /** A pulsing circle of {@code radius} blocks around a point. */
    public static MapArea pulsingCircle(int centerX, int centerZ, int radius, int fillArgb, int strokeArgb,
                                        Component title) {
        return new MapArea(centerX - radius, centerZ - radius, centerX + radius, centerZ + radius,
                fillArgb, strokeArgb, title, true, true);
    }
}
