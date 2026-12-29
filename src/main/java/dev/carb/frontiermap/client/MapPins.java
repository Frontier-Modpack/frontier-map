package dev.carb.frontiermap.client;

import dev.carb.frontiermap.api.FrontierMapApi;
import dev.carb.frontiermap.net.PinBoard;
import dev.carb.frontiermap.net.PlacePins;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * The pinned places this client knows of ({@link PlacePins}): told by the server, or, where the server does not have
 * them, only the player's own. Client thread only.
 */
public final class MapPins {
    /** A pin fades over its last moments. */
    private static final float FADE_MS = 15_000;
    private static final int CHECK_TICKS = 20;

    private static final PinBoard BOARD = new PinBoard();
    private static int ticks;

    private MapPins() {}

    public static void pinned(PlacePins.Pinned pin) {
        BOARD.put(new PinBoard.Pin(pin.from(), pin.name(), pin.place(), pin.x(), pin.z(), Util.getMillis() + pin.leftMs()));
    }

    public static void unpinned(UUID from) { BOARD.remove(from); }

    static void clear() { BOARD.clear(); }

    /** Every client tick in a world; looks once a second, and only while something is pinned. */
    static void tick(Minecraft mc) {
        if (BOARD.isEmpty() || ++ticks % CHECK_TICKS != 0) return;
        BOARD.expire(Util.getMillis());
        // A server that keeps the pins also sees who arrives.
        if (!serverKeeps(mc.getConnection())) BOARD.arrive(mc.player.getUUID(), mc.player.getX(), mc.player.getZ());
    }

    /** What the maps and the view draw: nothing while the server forbids waypoints. */
    static Collection<PinBoard.Pin> shown() {
        return !BOARD.isEmpty() && MapWaypoints.allowed() && FrontierMapApi.hudVisible() ? BOARD.all() : List.of();
    }

    static float alpha(PinBoard.Pin pin) { return Mth.clamp((pin.until() - Util.getMillis()) / FADE_MS, 0, 1); }

    /** The player's own pin, or null. */
    static PinBoard.Pin mine() {
        var player = Minecraft.getInstance().player;
        return player == null || shown().isEmpty() ? null : BOARD.of(player.getUUID());
    }

    /** Pings the place and pins it for everyone, instead of the last one; the pinned place itself is let go. */
    static void toggle(MapPlace place) {
        Minecraft mc = Minecraft.getInstance();
        ClientPacketListener connection = mc.getConnection();
        if (connection == null || mc.player == null) return;
        PinBoard.Pin mine = mine();
        if (mine != null && place.isAt(mine)) {
            if (serverKeeps(connection)) PacketDistributor.sendToServer(new PlacePins.Unpin());
            else BOARD.remove(mine.from());
        } else if (!serverKeeps(connection)) {
            PingRings.send(place.x(), place.z());
            if (MapWaypoints.allowed())
                BOARD.put(new PinBoard.Pin(mc.player.getUUID(), mc.player.getGameProfile().getName(), place.id(),
                        place.x(), place.z(), Util.getMillis() + PlacePins.DEFAULT_MINUTES * 60_000L));
        } else if (place.id().length() > PlacePins.MAX_PLACE) PingRings.send(place.x(), place.z());
        else if (PingRings.takeTurn()) PacketDistributor.sendToServer(new PlacePins.PinPlace(place.id(), place.x(), place.z()));
    }

    private static boolean serverKeeps(ClientPacketListener connection) {
        return connection != null && connection.hasChannel(PlacePins.PinPlace.TYPE);
    }
}
