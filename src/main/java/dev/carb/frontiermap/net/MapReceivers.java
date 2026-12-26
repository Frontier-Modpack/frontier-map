package dev.carb.frontiermap.net;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

/** Who can be sent a map packet: a player with a real connection whose client has the channel. */
final class MapReceivers {
    private MapReceivers() {}

    /** Players with no network channel (mock players of game tests, other mods) would crash {@code hasChannel}. */
    static boolean has(ServerPlayer player, CustomPacketPayload.Type<?> type) {
        return player.connection != null && player.connection.getConnection().channel() != null
                && player.connection.hasChannel(type);
    }
}
