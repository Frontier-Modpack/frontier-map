package dev.carb.frontiermap.zone;

import net.minecraft.resources.ResourceLocation;

/** A zone a hint can point to: where it lies, in which dimension. {@code shape} is the zone at its own radius. */
public record MapZone(ResourceLocation id, ResourceLocation dimension, ZoneShape shape) {}
