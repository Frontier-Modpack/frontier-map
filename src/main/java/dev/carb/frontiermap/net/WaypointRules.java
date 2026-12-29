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

/**
 * The server's say on player waypoints, and the home of the server options ({@code frontier_map-server.toml}),
 * including those {@link MapPresence} reads. Optional on both sides: a server without the mod never sends it, so waypoints
 * stay allowed, and a client without the mod simply never receives it. No client class is referenced here.
 */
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
    private static final ModConfigSpec.IntValue PIN_MINUTES = BUILDER
            .comment("How many minutes a place stays pinned for everyone after a player double clicks it on the large map.",
                    "0 turns pinned places off; so does allowWaypoints = false. Pings on the map work either way.")
            .defineInRange("pinMinutes", PlacePins.DEFAULT_MINUTES, 0, 120);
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

    /** Set by the client entry point, so this class never has to name client code. */
    public static void onClient(Consumer<Boolean> receiver) { clientReceiver = receiver; }

    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional().playToClient(Payload.TYPE, Payload.CODEC,
                (payload, context) -> clientReceiver.accept(payload.allowed()));
    }

    public static void onServerStarted(ServerStartedEvent event) { lastSent = allowed(); }

    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) send(player, allowed());
    }

    /** The config watcher runs on its own thread: the check moves to the server's. */
    public static void onConfigReload(ModConfigEvent.Reloading event) {
        if (event.getConfig().getSpec() != SPEC) return;
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server != null) server.execute(() -> {
            broadcastIfChanged(server);
            PlacePins.rulesChanged(server);
        });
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

    /** Whether waypoint changes from clients are taken ({@link ServerMapSync}). */
    static boolean allowedNow() { return allowed(); }

    /** For {@link PlacePins}: how long a pin stands, 0 when there are none. */
    static int pinMinutes() { return !allowed() ? 0 : SPEC.isLoaded() ? PIN_MINUTES.get() : PlacePins.DEFAULT_MINUTES; }

    /** Read by {@link MapPresence}; both default to true until the config is loaded. */
    static boolean showPlayers() { return !SPEC.isLoaded() || SHOW_PLAYERS.get(); }

    static boolean showPlayerCreatures() { return !SPEC.isLoaded() || SHOW_PLAYER_CREATURES.get(); }
}
