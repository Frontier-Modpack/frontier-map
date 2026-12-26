package dev.carb.frontiermap.api;

import net.minecraft.network.chat.Component;

/**
 * A player's home on both maps: drawn with the building icons, one picture for the homes the player lives in ({@code
 * own}) and another for
 * everybody else's. {@code x}, {@code z} is the block the icon sits on (the Overworld); {@code title} is the tooltip of the
 * large map, already in the narrative language (never a coordinate).
 */
public record MapHome(int x, int z, boolean own, Component title) {}
