package dev.carb.frontiermap.api;

import net.minecraft.network.chat.Component;

/**
 * Higher order is drawn on top. Title is a tooltip, label is printed beside the icon, badge sits over the icon.
 * {@code person} marks are the ones the minimap draws a little smaller, like the players' faces. A {@code place} can be
 * pinned for everyone with a double click ({@link #asPlace}).
 */
public record MapMark(int x, int z, MapIcon icon, Component title, int order, Component label, MapIcon badge,
                      boolean person, boolean place) {
    public MapMark(int x, int z, MapIcon icon, Component title, int order, Component label, MapIcon badge, boolean person) {
        this(x, z, icon, title, order, label, badge, person, false);
    }

    /** A mark that is not a person. */
    public MapMark(int x, int z, MapIcon icon, Component title, int order, Component label, MapIcon badge) {
        this(x, z, icon, title, order, label, badge, false);
    }

    public MapMark(int x, int z, MapIcon icon, Component title, int order) {
        this(x, z, icon, title, order, null, null, false);
    }

    /**
     * The same mark as a fixed place that players can pin. Its id must be the same on every client: the others get that
     * id and the spot, and see the icon and the title only if their own map has the mark too, so neither gives anything
     * away.
     */
    public MapMark asPlace() { return new MapMark(x, z, icon, title, order, label, badge, person, true); }
}
