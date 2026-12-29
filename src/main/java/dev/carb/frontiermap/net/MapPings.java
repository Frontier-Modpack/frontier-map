package dev.carb.frontiermap.net;

import dev.carb.frontiermap.FrontierMap;
import io.netty.buffer.ByteBuf;
import net.minecraft.Util;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Pings on the map: a player double clicks a spot and everyone in the same dimension sees rings there. The server
 * checks the spot and the pace, then passes it on. Optional on both sides, like {@link WaypointRules}; no client class
 * is referenced here.
 */
public final class MapPings {
    /** At most one ping per player in this time. */
    public static final long COOLDOWN_MS = 2000;
    static final int MAX_NAME = 64;

    /** Last accepted ping per player, server thread only; forgotten at logout. */
    private static final Map<UUID, Long> LAST = new HashMap<>();
    private static volatile Consumer<Shown> clientReceiver = shown -> {};

    private MapPings() {}

    /** Client to server: the block the player double clicked. */
    public record Ping(int x, int z) implements CustomPacketPayload {
        public static final Type<Ping> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(FrontierMap.MODID, "ping"));
        static final StreamCodec<ByteBuf, Ping> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Ping::x, ByteBufCodecs.VAR_INT, Ping::z, Ping::new);

        @Override
        public Type<Ping> type() { return TYPE; }
    }

    /** Server to client: a ping to show, with who made it. */
    public record Shown(int x, int z, UUID from, String name) implements CustomPacketPayload {
        public static final Type<Shown> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(FrontierMap.MODID, "ping_shown"));
        static final StreamCodec<ByteBuf, Shown> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Shown::x, ByteBufCodecs.VAR_INT, Shown::z,
                UUIDUtil.STREAM_CODEC, Shown::from, ByteBufCodecs.stringUtf8(MAX_NAME), Shown::name, Shown::new);

        @Override
        public Type<Shown> type() { return TYPE; }
    }

    /** Set by the client entry point, so this class never has to name client code. */
    public static void onClient(Consumer<Shown> receiver) { clientReceiver = receiver; }

    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1").optional();
        registrar.playToServer(Ping.TYPE, Ping.CODEC, MapPings::onPing);
        registrar.playToClient(Shown.TYPE, Shown.CODEC, (shown, context) -> clientReceiver.accept(shown));
    }

    /** Runs on the server thread. */
    private static void onPing(Ping ping, IPayloadContext context) {
        if (context.player() instanceof ServerPlayer player) ping(player, ping.x(), ping.z(), Util.getMillis());
    }

    /** Shows a ping to everyone in the Overworld. Anything out of place is dropped without a word, and answers false. */
    static boolean ping(ServerPlayer player, int x, int z, long now) {
        ServerLevel level = player.serverLevel();
        // The map is drawn only in the Overworld.
        if (level.dimension() != Level.OVERWORLD) return false;
        if (!level.getWorldBorder().isWithinBounds(x + 0.5, z + 0.5)) return false;
        Long last = LAST.get(player.getUUID());
        if (last != null && now - last < COOLDOWN_MS) return false;
        LAST.put(player.getUUID(), now);
        Shown shown = new Shown(x, z, player.getUUID(), nameOf(player));
        for (ServerPlayer other : level.players())
            if (MapReceivers.has(other, Shown.TYPE)) PacketDistributor.sendToPlayer(other, shown);
        return true;
    }

    static String nameOf(ServerPlayer player) {
        String name = player.getGameProfile().getName();
        return name.length() > MAX_NAME ? name.substring(0, MAX_NAME) : name;
    }

    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) { LAST.remove(event.getEntity().getUUID()); }

    public static void onServerStopped(ServerStoppedEvent event) { LAST.clear(); }
}
