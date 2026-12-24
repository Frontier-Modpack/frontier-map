package dev.carb.frontiermap.net;

import dev.carb.frontiermap.FrontierMap;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.util.function.Consumer;

public final class WaypointRules {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();
    private static final ModConfigSpec.BooleanValue ALLOW = BUILDER
            .comment("Let players make their own waypoints on Frontier Map. When false they are hidden and locked,",
                    "but stay saved on each player's computer and come back if this is turned on again.")
            .define("allowWaypoints", true);
    private static final ModConfigSpec.BooleanValue SHOW_PLAYERS = BUILDER
            .comment("Show every player's face on everyone's Frontier Map, at any distance in the Overworld.",
                    "When false nobody else is shown, not even players close by.")
            .define("showPlayers", true);
    private static final ModConfigSpec.BooleanValue SHOW_PLAYER_CREATURES = BUILDER
            .comment("Show the animals that belong to other players (horses, donkeys, mules, tamed animals) on the map,",
                    "at any distance in the Overworld. Out of the loaded land they stay in grey where they were last seen.",
                    "When false nothing is sent, but the server keeps remembering where they were.")
            .define("showPlayerCreatures", true);
    public static final ModConfigSpec SPEC = BUILDER.build();

    private static volatile Consumer<Boolean> clientReceiver = allowed -> {};
    private static Boolean lastSent;

    private WaypointRules() {}

    public record Payload(boolean allowed) implements CustomPacketPayload {
        public static final Type<Payload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(FrontierMap.MODID, "waypoint_rules"));
        static final StreamCodec<ByteBuf, Payload> CODEC = ByteBufCodecs.BOOL.map(Payload::new, Payload::allowed);

        @Override
        public Type<Payload> type() { return TYPE; }
    }

    public static void onClient(Consumer<Boolean> receiver) { clientReceiver = receiver; }

    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional().playToClient(Payload.TYPE, Payload.CODEC,
                (payload, context) -> clientReceiver.accept(payload.allowed()));
    }

    public static void onServerStarted(ServerStartedEvent event) { lastSent = allowed(); }

    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) send(player, allowed());
    }

    public static void onConfigReload(ModConfigEvent.Reloading event) {
        if (event.getConfig().getSpec() != SPEC) return;
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server != null) server.execute(() -> broadcastIfChanged(server));
    }

    private static void broadcastIfChanged(MinecraftServer server) {
        boolean now = allowed();
        if (lastSent != null && lastSent == now) return;
        lastSent = now;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) send(player, now);
    }

    private static void send(ServerPlayer player, boolean allowed) {
        if (MapReceivers.has(player, Payload.TYPE))
            PacketDistributor.sendToPlayer(player, new Payload(allowed));
    }

    private static boolean allowed() { return !SPEC.isLoaded() || ALLOW.get(); }

    static boolean allowedNow() { return allowed(); }

    static boolean showPlayers() { return !SPEC.isLoaded() || SHOW_PLAYERS.get(); }

    static boolean showPlayerCreatures() { return !SPEC.isLoaded() || SHOW_PLAYER_CREATURES.get(); }
}
