package dev.carb.frontiermap.api;

import net.minecraft.network.chat.Component;

/** Higher order is drawn on top. Title is a tooltip, label is printed beside the icon, badge sits over the icon. */
public record MapMark(int x, int z, MapIcon icon, Component title, int order, Component label, MapIcon badge,
                      boolean person) {
    /** A mark that is not a person. {@code person} marks are the ones the minimap draws a little smaller, like the players' faces. */
    public MapMark(int x, int z, MapIcon icon, Component title, int order, Component label, MapIcon badge) {
        this(x, z, icon, title, order, label, badge, false);
    }

    public MapMark(int x, int z, MapIcon icon, Component title, int order) {
        this(x, z, icon, title, order, null, null, false);
    }
}
