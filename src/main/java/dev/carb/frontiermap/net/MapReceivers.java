package dev.carb.frontiermap.net;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

final class MapReceivers {
    private MapReceivers() {}

    static boolean has(ServerPlayer player, CustomPacketPayload.Type<?> type) {
        return player.connection != null && player.connection.getConnection().channel() != null
                && player.connection.hasChannel(type);
    }
}
