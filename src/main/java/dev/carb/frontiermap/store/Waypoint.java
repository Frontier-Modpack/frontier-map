package dev.carb.frontiermap.store;

/**
 * A place a player marked by hand. Only what the sheet needs: no height. Colour is 0xRRGGBB; icon is an item id or null,
 * kept even when that item is missing, so it comes back with its mod. A waypoint that is {@code off} is kept but not shown
 * on the minimap or in the world; the large map draws it faded, so it can be switched on again.
 */
public record Waypoint(String id, String name, int x, int z, int colour, String icon, boolean off) {
    public static final int MAX_NAME = 32;
    private static final int MAX_ICON = 256;

    /** A waypoint that is shown. */
    public Waypoint(String id, String name, int x, int z, int colour, String icon) {
        this(id, name, x, z, colour, icon, false);
    }

    public Waypoint {
        name = name.length() > MAX_NAME ? name.substring(0, MAX_NAME) : name;
        colour &= 0xFFFFFF;
        icon = icon == null || icon.isBlank() || icon.length() > MAX_ICON ? null : icon;
    }
}
