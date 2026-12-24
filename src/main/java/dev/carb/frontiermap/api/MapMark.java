package dev.carb.frontiermap.api;

import net.minecraft.network.chat.Component;

public record MapMark(int x, int z, MapIcon icon, Component title, int order, Component label, MapIcon badge,
                      boolean person) {
    public MapMark(int x, int z, MapIcon icon, Component title, int order, Component label, MapIcon badge) {
        this(x, z, icon, title, order, label, badge, false);
    }

    public MapMark(int x, int z, MapIcon icon, Component title, int order) {
        this(x, z, icon, title, order, null, null, false);
    }
}
