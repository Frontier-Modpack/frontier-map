package dev.carb.frontiermap.api;

import java.util.List;
import net.minecraft.network.chat.Component;

/** A path in block coordinates; width is in GUI pixels. */
public record MapPolyline(List<Point> points, int argb, float width, Component title) {
    public record Point(double x, double z) {}

    public MapPolyline {
        points = List.copyOf(points);
        if (!Float.isFinite(width) || width <= 0 || points.stream().anyMatch(p ->
                !Double.isFinite(p.x()) || !Double.isFinite(p.z())))
            throw new IllegalArgumentException("Invalid map path");
    }
}
