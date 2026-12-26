package dev.carb.frontiermap.api;

/**
 * A fixed place shown by a small sign in the player's view (see {@code WorldSights}). The name appears only when the
 * crosshair is almost on it. {@code maxDistance} is in blocks; zero or less means no limit.
 */
public record MapSight(double x, double y, double z, String name, MapIcon icon, double maxDistance) {}
