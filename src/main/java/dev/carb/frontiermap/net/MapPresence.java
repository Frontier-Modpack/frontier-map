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

/**
 * Where the other players and their animals are, for everyone's map, at any distance in the Overworld.
 *
 * <p>Animals that can have an owner are indexed when they join the Overworld and dropped when they really leave it;
 * the world is never scanned and no chunk is ever loaded. Once a second, and only if some client has the channel, the
 * server lists who is shown and sends each player only what changed for him: who appeared, who went, who moved at
 * least {@link #MOVE} blocks, or turned grey or back. A full list goes at login, at respawn and at every change of
 * dimension. Everybody receives his own animals too, in a brass ring; nobody receives himself.
 *
 * <p>An animal with an owner that goes out of the loaded land stays on the map in grey ({@code stale}) where it was
 * last seen, also after a restart: {@link LastSeen} remembers it. The memory follows the same rare check and the
 * moment the animal leaves; it is forgotten when the animal dies, is discarded, changes dimension or loses its owner.
 * Players who log out are never remembered.
 *
 * <p>Optional on both sides, like {@link WaypointRules}; no client class is referenced here.
 */
public final class MapPresence {
    private static final int PERIOD = 20;
    private static final int MOVE = 3;
    private static final int MAX_NAME = 64;
    /** Keeps a full list well under the packet limit; the rest follow in the next checks. */
    private static final int MAX_SPOTS = 4096;
    private static final ResourceLocation PLAYER_TYPE = BuiltInRegistries.ENTITY_TYPE.getKey(EntityType.PLAYER);

    /** Overworld entities that can have an owner, by entity UUID; tamed or not, since taming comes after joining. */
    private static final Map<UUID, Entity> CREATURES = new HashMap<>();
    /** What each receiving player has been sent, by subject UUID. Missing: he needs a full list first. */
    private static final Map<UUID, Map<UUID, Sent>> SENT = new HashMap<>();
    private static volatile Consumer<Update> clientReceiver = update -> {};
    private static int ticks;
    private static int lastRules = -1;
    /** The Overworld's memory of animals out of sight, taken once per server run. */
    private static LastSeen memory;

    private MapPresence() {}

    private record Sent(int x, int z, String name, String ownerName, boolean stale) {}

    /**
     * One player or animal on the map. For a player {@code owner} is himself and {@code ownerName} is empty.
     * {@code stale}: an animal out of the loaded land, shown where it was last seen; never a player.
     */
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

    /**
     * Server to client. The two options travel in every packet, so a client empties what it holds as soon as one is
     * turned off. With {@code reset} the client forgets everything before taking {@code put}.
     */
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

    /** Set by the client entry point, so this class never has to name client code. */
    public static void onClient(Consumer<Update> receiver) { clientReceiver = receiver; }

    /** Version 2: {@link Spot#stale}. Both sides must agree, as with any payload of an optional channel. */
    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar("2").optional().playToClient(Update.TYPE, Update.CODEC,
                (update, context) -> clientReceiver.accept(update));
    }

    // ---- index -----------------------------------------------------------------------------------------------

    /** Registered at the lowest priority without cancelled events, so a join someone else stopped is never indexed. */
    public static void onJoin(EntityJoinLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel level && level.dimension() == Level.OVERWORLD
                && CreatureOwners.candidate(event.getEntity()))
            CREATURES.put(event.getEntity().getUUID(), event.getEntity());
    }

    /**
     * Also fired when a section only stops being tracked, with the entity still in place: then it stays indexed and
     * the rare check shows its memory while it is out of sight. When a chunk is unloaded its section is hidden first
     * (this event, no removal reason yet) and the entity is marked {@code UNLOADED_TO_CHUNK} afterwards without a
     * second event: the rare check finds it removed. Only our own map changes here.
     */
    public static void onLeave(EntityLeaveLevelEvent event) {
        Entity entity = event.getEntity();
        if (!(event.getLevel() instanceof ServerLevel level) || !CreatureOwners.candidate(entity)) return;
        if (level.dimension() == Level.OVERWORLD) left(level.getServer(), level, entity, new HashMap<>());
        if (entity.isRemoved()) CREATURES.remove(entity.getUUID(), entity);
    }

    /** {@link Entity#setRemoved} sets the reason before the section manager stops tracking and this event is posted. */
    private static void left(MinecraftServer server, ServerLevel overworld, Entity entity, Map<UUID, String> ownerNames) {
        LastSeen memory = memory(server);
        Spot spot = keepsMemory(entity) ? spotOf(server, entity, ownerNames) : null;
        if (spot == null) memory.forget(entity.getUUID());
        else memory.left(spot, overworld.getGameTime());
    }

    /** Unloaded with its chunk or with the player riding it: it is still somewhere out there. */
    private static boolean keepsMemory(Entity entity) {
        Entity.RemovalReason reason = entity.getRemovalReason();
        if (reason == null) return entity.isAlive();    // its section only stopped being tracked
        return switch (reason) {
            case UNLOADED_TO_CHUNK, UNLOADED_WITH_PLAYER -> true;
            case KILLED, DISCARDED, CHANGED_DIMENSION -> false;
        };
    }

    private static LastSeen memory(MinecraftServer server) {
        if (memory == null) memory = LastSeen.of(server);
        return memory;
    }

    // ---- sending ---------------------------------------------------------------------------------------------

    public static void onTick(ServerTickEvent.Post event) {
        if (++ticks % PERIOD != 0) return;
        MinecraftServer server = event.getServer();
        ServerLevel overworld = server.overworld();
        List<Spot> animals = look(server, overworld);   // every check, so the memories follow even with nobody to tell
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

    /** The config watcher runs on its own thread: the check moves to the server's. */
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

    /** A full list for one player, or an empty one that clears his map when he is elsewhere or nothing is shown. */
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
            if (put.size() >= MAX_SPOTS) break;     // the rest are new at the next check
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
            if (put.size() >= MAX_SPOTS) continue;  // kept as it was: sent at the next check
            put.add(spot);
            sent.put(spot.id(), sent(spot));
        }
        List<UUID> gone = new ArrayList<>();
        for (Iterator<UUID> it = sent.keySet().iterator(); it.hasNext(); ) {
            UUID id = it.next();
            if (seen.contains(id)) continue;
            if (gone.size() >= MAX_SPOTS) break;    // still on his map until the next check
            gone.add(id);
            it.remove();
        }
        if (!put.isEmpty() || !gone.isEmpty())
            PacketDistributor.sendToPlayer(receiver, new Update(players, creatures, false, put, gone));
    }

    private static boolean hiddenFrom(ServerPlayer receiver, Spot spot) {
        return spot.id().equals(receiver.getUUID());     // the own animals are sent too: they get their own ring
    }

    private static boolean moved(Sent old, Spot spot) {
        int dx = spot.x() - old.x(), dz = spot.z() - old.z();
        return dx * dx + dz * dz >= MOVE * MOVE;
    }

    private static Sent sent(Spot spot) {
        return new Sent(spot.x(), spot.z(), spot.name(), spot.ownerName(), spot.stale());
    }

    /** Everyone shown right now, the same list for all receivers: players, then the animals of {@link #look}. */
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

    /**
     * The animals with an owner: those in sight where they are, then the remembered ones in grey. Keeps the
     * memories up to date on the way; reads only the index and the memory, never the world.
     */
    private static List<Spot> look(MinecraftServer server, ServerLevel overworld) {
        LastSeen memory = memory(server);
        long time = overworld.getGameTime();
        Map<UUID, String> ownerNames = new HashMap<>();
        Set<UUID> inSight = new HashSet<>();
        List<Spot> out = new ArrayList<>();
        for (Iterator<Entity> it = CREATURES.values().iterator(); it.hasNext(); ) {
            Entity entity = it.next();
            if (entity.isRemoved()) {   // unloaded with its chunk, or dead before its section stopped being tracked
                it.remove();
                left(server, overworld, entity, ownerNames);
                continue;
            }
            // Indexed but in a section that is not tracked now: its memory shows until it comes back.
            if (overworld.getEntity(entity.getUUID()) != entity) continue;
            Spot spot = entity.isAlive() ? spotOf(server, entity, ownerNames) : null;
            if (spot == null) {         // dying, or without an owner (never tamed, or set free)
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

    /** The animal as it is now, or null when nobody owns it. */
    private static Spot spotOf(MinecraftServer server, Entity entity, Map<UUID, String> ownerNames) {
        UUID owner = CreatureOwners.ownerOf(entity);
        if (owner == null) return null;
        String ownerName = ownerNames.computeIfAbsent(owner, id -> ownerName(server, id));
        String name = entity.hasCustomName() ? trim(entity.getCustomName().getString()) : "";
        return new Spot(entity.getUUID(), false, Mth.floor(entity.getX()), Mth.floor(entity.getZ()),
                BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()), name, owner, ownerName, false);
    }

    /** From the players online, else the server's name cache (memory only); empty if neither knows him. */
    private static String ownerName(MinecraftServer server, UUID id) {
        ServerPlayer online = server.getPlayerList().getPlayer(id);
        if (online != null) return trim(online.getGameProfile().getName());
        GameProfileCache cache = server.getProfileCache();
        if (cache == null) return "";
        return cache.get(id).map(GameProfile::getName).map(MapPresence::trim).orElse("");
    }

    static String trim(String text) { return text.length() > MAX_NAME ? text.substring(0, MAX_NAME) : text; }
}
