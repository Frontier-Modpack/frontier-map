package dev.carb.frontiermap.zone;

import net.minecraft.resources.ResourceLocation;

public record MapZone(ResourceLocation id, ResourceLocation dimension, ZoneShape shape) {}
