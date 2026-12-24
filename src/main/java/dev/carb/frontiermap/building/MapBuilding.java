package dev.carb.frontiermap.building;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

public record MapBuilding(ResourceLocation id, ResourceLocation icon, Component name, String translate, int x, int z,
                          ResourceLocation dimension, List<String> requires, ResourceLocation foundWith, int order) {
    public static final int ICON_SIZE = 14;

    public MapBuilding {
        requires = List.copyOf(requires);
    }

    public Component title() {
        return name != null ? name : dev.carb.frontiermap.api.FrontierMapApi.text(translate);
    }
}
