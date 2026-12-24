package dev.carb.frontiermap.store;

public record Waypoint(String id, String name, int x, int z, int colour, String icon, boolean off) {
    public static final int MAX_NAME = 32;
    private static final int MAX_ICON = 256;

    public Waypoint(String id, String name, int x, int z, int colour, String icon) {
        this(id, name, x, z, colour, icon, false);
    }

    public Waypoint {
        name = name.length() > MAX_NAME ? name.substring(0, MAX_NAME) : name;
        colour &= 0xFFFFFF;
        icon = icon == null || icon.isBlank() || icon.length() > MAX_ICON ? null : icon;
    }
}
