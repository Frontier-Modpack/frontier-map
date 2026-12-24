package dev.carb.frontiermap.api;

import net.minecraft.network.chat.Component;

public record MapHome(int x, int z, boolean own, Component title) {}
