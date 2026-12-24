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

public final class MapPings {
    public static final long COOLDOWN_MS = 2000;
    private static final int MAX_NAME = 64;

    private static final Map<UUID, Long> LAST = new HashMap<>();
    private static volatile Consumer<Shown> clientReceiver = shown -> {};

    private MapPings() {}

    public record Ping(int x, int z) implements CustomPacketPayload {
        public static final Type<Ping> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(FrontierMap.MODID, "ping"));
        static final StreamCodec<ByteBuf, Ping> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Ping::x, ByteBufCodecs.VAR_INT, Ping::z, Ping::new);

        @Override
        public Type<Ping> type() { return TYPE; }
    }

    public record Shown(int x, int z, UUID from, String name) implements CustomPacketPayload {
        public static final Type<Shown> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(FrontierMap.MODID, "ping_shown"));
        static final StreamCodec<ByteBuf, Shown> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Shown::x, ByteBufCodecs.VAR_INT, Shown::z,
                UUIDUtil.STREAM_CODEC, Shown::from, ByteBufCodecs.stringUtf8(MAX_NAME), Shown::name, Shown::new);

        @Override
        public Type<Shown> type() { return TYPE; }
    }

    public static void onClient(Consumer<Shown> receiver) { clientReceiver = receiver; }

    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1").optional();
        registrar.playToServer(Ping.TYPE, Ping.CODEC, MapPings::onPing);
        registrar.playToClient(Shown.TYPE, Shown.CODEC, (shown, context) -> clientReceiver.accept(shown));
    }

    private static void onPing(Ping ping, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player)) return;
        ServerLevel level = player.serverLevel();
        if (level.dimension() != Level.OVERWORLD) return;
        if (!level.getWorldBorder().isWithinBounds(ping.x() + 0.5, ping.z() + 0.5)) return;
        long now = Util.getMillis();
        Long last = LAST.get(player.getUUID());
        if (last != null && now - last < COOLDOWN_MS) return;
        LAST.put(player.getUUID(), now);
        String name = player.getGameProfile().getName();
        if (name.length() > MAX_NAME) name = name.substring(0, MAX_NAME);
        Shown shown = new Shown(ping.x(), ping.z(), player.getUUID(), name);
        for (ServerPlayer other : level.players())
            if (MapReceivers.has(other, Shown.TYPE)) PacketDistributor.sendToPlayer(other, shown);
    }

    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) { LAST.remove(event.getEntity().getUUID()); }

    public static void onServerStopped(ServerStoppedEvent event) { LAST.clear(); }
}
