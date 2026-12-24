package dev.carb.frontiermap.net;

import dev.carb.frontiermap.api.CreatureOwners;
import com.mojang.authlib.GameProfile;
import dev.carb.frontiermap.FrontierMap;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.GameProfileCache;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

public final class MapPresence {
    private static final int PERIOD = 20;
    private static final int MOVE = 3;
    private static final int MAX_NAME = 64;
    private static final int MAX_SPOTS = 4096;
    private static final ResourceLocation PLAYER_TYPE = BuiltInRegistries.ENTITY_TYPE.getKey(EntityType.PLAYER);

    private static final Map<UUID, Entity> CREATURES = new HashMap<>();
    private static final Map<UUID, Map<UUID, Sent>> SENT = new HashMap<>();
    private static volatile Consumer<Update> clientReceiver = update -> {};
    private static int ticks;
    private static int lastRules = -1;
    private static LastSeen memory;

    private MapPresence() {}

    private record Sent(int x, int z, String name, String ownerName, boolean stale) {}

    public record Spot(UUID id, boolean player, int x, int z, ResourceLocation type, String name,
                       UUID owner, String ownerName, boolean stale) {
        void write(FriendlyByteBuf buf) {
            buf.writeUUID(id);
            buf.writeBoolean(player);
            buf.writeVarInt(x);
            buf.writeVarInt(z);
            buf.writeResourceLocation(type);
            buf.writeUtf(name, MAX_NAME);
            buf.writeUUID(owner);
            buf.writeUtf(ownerName, MAX_NAME);
            buf.writeBoolean(stale);
        }

        static Spot read(FriendlyByteBuf buf) {
            return new Spot(buf.readUUID(), buf.readBoolean(), buf.readVarInt(), buf.readVarInt(),
                    buf.readResourceLocation(), buf.readUtf(MAX_NAME), buf.readUUID(), buf.readUtf(MAX_NAME),
                    buf.readBoolean());
        }
    }

    public record Update(boolean players, boolean creatures, boolean reset, List<Spot> put, List<UUID> gone)
            implements CustomPacketPayload {
        public static final Type<Update> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(FrontierMap.MODID, "presence"));
        static final StreamCodec<FriendlyByteBuf, Update> CODEC = CustomPacketPayload.codec(Update::write, Update::read);

        private void write(FriendlyByteBuf buf) {
            buf.writeBoolean(players);
            buf.writeBoolean(creatures);
            buf.writeBoolean(reset);
            buf.writeVarInt(put.size());
            for (Spot spot : put) spot.write(buf);
            buf.writeVarInt(gone.size());
            for (UUID id : gone) buf.writeUUID(id);
        }

        private static Update read(FriendlyByteBuf buf) {
            boolean players = buf.readBoolean(), creatures = buf.readBoolean(), reset = buf.readBoolean();
            int putCount = count(buf);
            List<Spot> put = new ArrayList<>(putCount);
            for (int i = 0; i < putCount; i++) put.add(Spot.read(buf));
            int goneCount = count(buf);
            List<UUID> gone = new ArrayList<>(goneCount);
            for (int i = 0; i < goneCount; i++) gone.add(buf.readUUID());
            return new Update(players, creatures, reset, put, gone);
        }

        private static int count(FriendlyByteBuf buf) {
            int n = buf.readVarInt();
            if (n < 0 || n > MAX_SPOTS) throw new DecoderException("Frontier Map: too many map spots: " + n);
            return n;
        }

        @Override
        public Type<Update> type() { return TYPE; }
    }

    public static void onClient(Consumer<Update> receiver) { clientReceiver = receiver; }

    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar("2").optional().playToClient(Update.TYPE, Update.CODEC,
                (update, context) -> clientReceiver.accept(update));
    }

    public static void onJoin(EntityJoinLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel level && level.dimension() == Level.OVERWORLD
                && CreatureOwners.candidate(event.getEntity()))
            CREATURES.put(event.getEntity().getUUID(), event.getEntity());
    }

    public static void onLeave(EntityLeaveLevelEvent event) {
        Entity entity = event.getEntity();
        if (!(event.getLevel() instanceof ServerLevel level) || !CreatureOwners.candidate(entity)) return;
        if (level.dimension() == Level.OVERWORLD) left(level.getServer(), level, entity, new HashMap<>());
        if (entity.isRemoved()) CREATURES.remove(entity.getUUID(), entity);
    }

    private static void left(MinecraftServer server, ServerLevel overworld, Entity entity, Map<UUID, String> ownerNames) {
        LastSeen memory = memory(server);
        Spot spot = keepsMemory(entity) ? spotOf(server, entity, ownerNames) : null;
        if (spot == null) memory.forget(entity.getUUID());
        else memory.left(spot, overworld.getGameTime());
    }

    private static boolean keepsMemory(Entity entity) {
        Entity.RemovalReason reason = entity.getRemovalReason();
        if (reason == null) return entity.isAlive();
        return switch (reason) {
            case UNLOADED_TO_CHUNK, UNLOADED_WITH_PLAYER -> true;
            case KILLED, DISCARDED, CHANGED_DIMENSION -> false;
        };
    }

    private static LastSeen memory(MinecraftServer server) {
        if (memory == null) memory = LastSeen.of(server);
        return memory;
    }

    public static void onTick(ServerTickEvent.Post event) {
        if (++ticks % PERIOD != 0) return;
        MinecraftServer server = event.getServer();
        ServerLevel overworld = server.overworld();
        List<Spot> animals = look(server, overworld);
        boolean players = WaypointRules.showPlayers(), creatures = WaypointRules.showPlayerCreatures();
        if (!players && !creatures) return;
        List<ServerPlayer> receivers = new ArrayList<>();
        for (ServerPlayer player : overworld.players())
            if (MapReceivers.has(player, Update.TYPE)) receivers.add(player);
        if (receivers.isEmpty()) return;
        List<Spot> now = gather(overworld, players, creatures ? animals : List.of());
        for (ServerPlayer receiver : receivers) {
            Map<UUID, Sent> sent = SENT.get(receiver.getUUID());
            if (sent == null) snapshot(receiver, now, players, creatures);
            else sendChanges(receiver, sent, now, players, creatures);
        }
    }

    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) snapshot(player);
    }

    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) snapshot(player);
    }

    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) snapshot(player);
    }

    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) { SENT.remove(event.getEntity().getUUID()); }

    public static void onServerStopped(ServerStoppedEvent event) {
        CREATURES.clear();
        SENT.clear();
        memory = null;
        lastRules = -1;
        ticks = 0;
    }

    public static void onConfigReload(ModConfigEvent.Reloading event) {
        if (event.getConfig().getSpec() != WaypointRules.SPEC) return;
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server != null) server.execute(() -> {
            int rules = rules();
            if (rules == lastRules) return;
            lastRules = rules;
            for (ServerPlayer player : server.getPlayerList().getPlayers()) snapshot(player);
        });
    }

    private static int rules() {
        return (WaypointRules.showPlayers() ? 1 : 0) | (WaypointRules.showPlayerCreatures() ? 2 : 0);
    }

    private static void snapshot(ServerPlayer player) {
        if (!MapReceivers.has(player, Update.TYPE)) return;
        MinecraftServer server = player.server;
        boolean players = WaypointRules.showPlayers(), creatures = WaypointRules.showPlayerCreatures();
        lastRules = rules();
        ServerLevel overworld = server.overworld();
        List<Spot> now = player.level().dimension() == Level.OVERWORLD && (players || creatures)
                ? gather(overworld, players, creatures ? look(server, overworld) : List.of()) : List.of();
        snapshot(player, now, players, creatures);
    }

    private static void snapshot(ServerPlayer receiver, List<Spot> now, boolean players, boolean creatures) {
        Map<UUID, Sent> sent = new HashMap<>();
        List<Spot> put = new ArrayList<>();
        for (Spot spot : now) {
            if (hiddenFrom(receiver, spot)) continue;
            if (put.size() >= MAX_SPOTS) break;
            put.add(spot);
            sent.put(spot.id(), sent(spot));
        }
        SENT.put(receiver.getUUID(), sent);
        PacketDistributor.sendToPlayer(receiver, new Update(players, creatures, true, put, List.of()));
    }

    private static void sendChanges(ServerPlayer receiver, Map<UUID, Sent> sent, List<Spot> now,
                                    boolean players, boolean creatures) {
        List<Spot> put = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (Spot spot : now) {
            if (hiddenFrom(receiver, spot)) continue;
            seen.add(spot.id());
            Sent old = sent.get(spot.id());
            if (old != null && !moved(old, spot) && old.name().equals(spot.name())
                    && old.ownerName().equals(spot.ownerName()) && old.stale() == spot.stale()) continue;
            if (put.size() >= MAX_SPOTS) continue;
            put.add(spot);
            sent.put(spot.id(), sent(spot));
        }
        List<UUID> gone = new ArrayList<>();
        for (Iterator<UUID> it = sent.keySet().iterator(); it.hasNext(); ) {
            UUID id = it.next();
            if (seen.contains(id)) continue;
            if (gone.size() >= MAX_SPOTS) break;
            gone.add(id);
            it.remove();
        }
        if (!put.isEmpty() || !gone.isEmpty())
            PacketDistributor.sendToPlayer(receiver, new Update(players, creatures, false, put, gone));
    }

    private static boolean hiddenFrom(ServerPlayer receiver, Spot spot) {
        return spot.id().equals(receiver.getUUID());
    }

    private static boolean moved(Sent old, Spot spot) {
        int dx = spot.x() - old.x(), dz = spot.z() - old.z();
        return dx * dx + dz * dz >= MOVE * MOVE;
    }

    private static Sent sent(Spot spot) {
        return new Sent(spot.x(), spot.z(), spot.name(), spot.ownerName(), spot.stale());
    }

    private static List<Spot> gather(ServerLevel overworld, boolean players, List<Spot> animals) {
        List<Spot> out = new ArrayList<>();
        if (players)
            for (ServerPlayer player : overworld.players()) {
                if (player.isSpectator() || player.isInvisible()) continue;
                out.add(new Spot(player.getUUID(), true, Mth.floor(player.getX()), Mth.floor(player.getZ()),
                        PLAYER_TYPE, trim(player.getGameProfile().getName()), player.getUUID(), "", false));
            }
        out.addAll(animals);
        return out;
    }

    private static List<Spot> look(MinecraftServer server, ServerLevel overworld) {
        LastSeen memory = memory(server);
        long time = overworld.getGameTime();
        Map<UUID, String> ownerNames = new HashMap<>();
        Set<UUID> inSight = new HashSet<>();
        List<Spot> out = new ArrayList<>();
        for (Iterator<Entity> it = CREATURES.values().iterator(); it.hasNext(); ) {
            Entity entity = it.next();
            if (entity.isRemoved()) {
                it.remove();
                left(server, overworld, entity, ownerNames);
                continue;
            }
            if (overworld.getEntity(entity.getUUID()) != entity) continue;
            Spot spot = entity.isAlive() ? spotOf(server, entity, ownerNames) : null;
            if (spot == null) {
                memory.forget(entity.getUUID());
                continue;
            }
            memory.see(spot, time, MOVE);
            inSight.add(spot.id());
            out.add(spot);
        }
        for (Map.Entry<UUID, LastSeen.Memory> entry : memory.all())
            if (!inSight.contains(entry.getKey())) out.add(entry.getValue().spot(entry.getKey()));
        return out;
    }

    private static Spot spotOf(MinecraftServer server, Entity entity, Map<UUID, String> ownerNames) {
        UUID owner = CreatureOwners.ownerOf(entity);
        if (owner == null) return null;
        String ownerName = ownerNames.computeIfAbsent(owner, id -> ownerName(server, id));
        String name = entity.hasCustomName() ? trim(entity.getCustomName().getString()) : "";
        return new Spot(entity.getUUID(), false, Mth.floor(entity.getX()), Mth.floor(entity.getZ()),
                BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()), name, owner, ownerName, false);
    }

    private static String ownerName(MinecraftServer server, UUID id) {
        ServerPlayer online = server.getPlayerList().getPlayer(id);
        if (online != null) return trim(online.getGameProfile().getName());
        GameProfileCache cache = server.getProfileCache();
        if (cache == null) return "";
        return cache.get(id).map(GameProfile::getName).map(MapPresence::trim).orElse("");
    }

    static String trim(String text) { return text.length() > MAX_NAME ? text.substring(0, MAX_NAME) : text; }
}
