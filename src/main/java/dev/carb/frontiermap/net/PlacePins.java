package dev.carb.frontiermap.net;

import dev.carb.frontiermap.FrontierMap;
import io.netty.buffer.ByteBuf;
import net.minecraft.Util;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Pinned places: a double click on a deposit or a place name pings it and leaves a sign there for everyone, for a few
 * minutes. The server keeps them in memory, one per player, and says when one goes up or comes down; each client counts
 * the time left by itself. A pin travels with the place's id and never its name, which each client writes only if its
 * own player knows it. Optional on both sides, like {@link MapPings}; no client class is referenced here.
 */
public final class PlacePins {
    public static final int DEFAULT_MINUTES = 10;
    public static final int MAX_PLACE = 256;
    private static final int CHECK_TICKS = 20;

    /** Server thread only. */
    private static final PinBoard BOARD = new PinBoard();
    private static volatile Consumer<Pinned> clientPinned = pinned -> {};
    private static volatile Consumer<UUID> clientUnpinned = from -> {};

    private PlacePins() {}

    /** Client to server: pin this place, instead of the last one. */
    public record PinPlace(String place, int x, int z) implements CustomPacketPayload {
        public static final Type<PinPlace> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(FrontierMap.MODID, "pin_place"));
        static final StreamCodec<ByteBuf, PinPlace> CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(MAX_PLACE), PinPlace::place, ByteBufCodecs.VAR_INT, PinPlace::x,
                ByteBufCodecs.VAR_INT, PinPlace::z, PinPlace::new);

        @Override
        public Type<PinPlace> type() { return TYPE; }
    }

    /** Client to server: take down the sender's pin. */
    public record Unpin() implements CustomPacketPayload {
        public static final Type<Unpin> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(FrontierMap.MODID, "unpin"));
        static final StreamCodec<ByteBuf, Unpin> CODEC = StreamCodec.unit(new Unpin());

        @Override
        public Type<Unpin> type() { return TYPE; }
    }

    /** Server to client: a pin that stands, who put it up and the time it has left. */
    public record Pinned(UUID from, String name, String place, int x, int z, int leftMs) implements CustomPacketPayload {
        public static final Type<Pinned> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(FrontierMap.MODID, "pinned"));
        static final StreamCodec<ByteBuf, Pinned> CODEC = StreamCodec.composite(
                UUIDUtil.STREAM_CODEC, Pinned::from, ByteBufCodecs.stringUtf8(MapPings.MAX_NAME), Pinned::name,
                ByteBufCodecs.stringUtf8(MAX_PLACE), Pinned::place, ByteBufCodecs.VAR_INT, Pinned::x,
                ByteBufCodecs.VAR_INT, Pinned::z, ByteBufCodecs.VAR_INT, Pinned::leftMs, Pinned::new);

        private static Pinned of(PinBoard.Pin pin, long now) {
            return new Pinned(pin.from(), pin.name(), pin.place(), pin.x(), pin.z(), (int) (pin.until() - now));
        }

        @Override
        public Type<Pinned> type() { return TYPE; }
    }

    /** Server to client: this player's pin is gone. */
    public record Unpinned(UUID from) implements CustomPacketPayload {
        public static final Type<Unpinned> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(FrontierMap.MODID, "unpinned"));
        static final StreamCodec<ByteBuf, Unpinned> CODEC = UUIDUtil.STREAM_CODEC.map(Unpinned::new, Unpinned::from);

        @Override
        public Type<Unpinned> type() { return TYPE; }
    }

    /** Set by the client entry point, so this class never has to name client code. */
    public static void onClient(Consumer<Pinned> pinned, Consumer<UUID> unpinned) {
        clientPinned = pinned;
        clientUnpinned = unpinned;
    }

    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1").optional();
        registrar.playToServer(PinPlace.TYPE, PinPlace.CODEC, (pin, context) -> {
            if (context.player() instanceof ServerPlayer player)
                pin(player, pin, Util.getMillis(), WaypointRules.pinMinutes());
        });
        registrar.playToServer(Unpin.TYPE, Unpin.CODEC, (unpin, context) -> {
            if (context.player() instanceof ServerPlayer player) unpin(player.server, player.getUUID());
        });
        registrar.playToClient(Pinned.TYPE, Pinned.CODEC, (pinned, context) -> clientPinned.accept(pinned));
        registrar.playToClient(Unpinned.TYPE, Unpinned.CODEC, (gone, context) -> clientUnpinned.accept(gone.from()));
    }

    /**
     * Pings the place and pins it for this many minutes. A pin is a ping first: the same checks on the spot and the same
     * pace. With no minutes only the rings are seen.
     */
    public static void pin(ServerPlayer player, PinPlace asked, long now, int minutes) {
        if (!MapPings.ping(player, asked.x(), asked.z(), now) || minutes <= 0 || asked.place().isEmpty()) return;
        PinBoard.Pin pin = new PinBoard.Pin(player.getUUID(), MapPings.nameOf(player), asked.place(), asked.x(), asked.z(),
                now + minutes * 60_000L);
        BOARD.put(pin);
        sendToAll(player.server, Pinned.of(pin, now));
    }

    public static void unpin(MinecraftServer server, UUID from) {
        if (BOARD.remove(from)) sendToAll(server, new Unpinned(from));
    }

    /** What a player who joins now is told. */
    public static List<Pinned> standing(long now) {
        return BOARD.all().stream().filter(pin -> pin.until() > now).map(pin -> Pinned.of(pin, now)).toList();
    }

    /** Takes down what is over: pins out of time, and those whose player has arrived. */
    public static void check(MinecraftServer server, long now) {
        for (UUID from : BOARD.expire(now)) sendToAll(server, new Unpinned(from));
        for (PinBoard.Pin pin : List.copyOf(BOARD.all())) {
            ServerPlayer owner = server.getPlayerList().getPlayer(pin.from());
            if (owner != null && owner.serverLevel().dimension() == Level.OVERWORLD
                    && BOARD.arrive(pin.from(), owner.getX(), owner.getZ()))
                sendToAll(server, new Unpinned(pin.from()));
        }
    }

    public static void onTick(ServerTickEvent.Post event) {
        if (!BOARD.isEmpty() && event.getServer().getTickCount() % CHECK_TICKS == 0) check(event.getServer(), Util.getMillis());
    }

    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!BOARD.isEmpty() && event.getEntity() instanceof ServerPlayer player && MapReceivers.has(player, Pinned.TYPE))
            for (Pinned pinned : standing(Util.getMillis())) PacketDistributor.sendToPlayer(player, pinned);
    }

    /** The server options changed: with pins turned off, those standing come down. */
    static void rulesChanged(MinecraftServer server) {
        if (WaypointRules.pinMinutes() > 0) return;
        for (PinBoard.Pin pin : List.copyOf(BOARD.all())) unpin(server, pin.from());
    }

    public static void onServerStopped(ServerStoppedEvent event) { BOARD.clear(); }

    private static void sendToAll(MinecraftServer server, CustomPacketPayload payload) {
        for (ServerPlayer player : server.getPlayerList().getPlayers())
            if (MapReceivers.has(player, payload.type())) PacketDistributor.sendToPlayer(player, payload);
    }
}
