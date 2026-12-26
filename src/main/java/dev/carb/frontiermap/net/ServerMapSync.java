package dev.carb.frontiermap.net;

import com.mojang.logging.LogUtils;
import dev.carb.frontiermap.store.Waypoint;
import dev.carb.frontiermap.tile.TileCodec;
import net.minecraft.Util;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.slf4j.Logger;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Each player's map kept on the server, so a new computer or a new Prism instance finds it again. Optional
 * on both sides like {@link WaypointRules}: without the mod on the server, or for the owner of a singleplayer world, nothing is
 * sent and the client keeps its map only on disk as before. At login the server sends the small data and an index of its
 * tiles; the client asks for the tiles it lacks and uploads, in batches, the chunks the server lacks (the first time, its
 * whole map). Everything merges as a union: an empty client never erases anything. All disk work runs on one worker thread;
 * tiles go out a little each tick. No client class is referenced here.
 */
public final class ServerMapSync {
    private static final Logger LOGGER = LogUtils.getLogger();
    /** Bytes of tiles sent to one player in one tick (about 2.5 MB a second). */
    private static final int TILE_BYTES_PER_TICK = 128 * 1024;
    /** Uploads of chunks accepted from one player in one second; the client sends far fewer. */
    private static final int CHUNK_PACKETS_PER_SECOND = 20;
    private static final int SMALL_SAVE_TICKS = 100;
    private static final long TILE_SAVE_SECONDS = 30;

    private static final Map<UUID, PlayerMapData> ONLINE = new HashMap<>();
    /** Maps still being read; a quick logout and login again must not mix two of them. */
    private static final Map<UUID, PlayerMapData> PENDING = new HashMap<>();
    private static final Map<UUID, Queue<MapSyncPayloads.Tile>> OUTGOING = new HashMap<>();
    private static final Map<UUID, long[]> PACE = new HashMap<>();
    private static ScheduledExecutorService worker;
    private static int ticks;

    /** What the client entry point hands in, so this class never names client code. */
    public interface ClientSink {
        void hello(MapSyncPayloads.Hello hello);
        void index(MapSyncPayloads.Index index);
        void tile(MapSyncPayloads.Tile tile);
    }

    private static volatile ClientSink client;

    private ServerMapSync() {}

    public static void onClient(ClientSink sink) { client = sink; }

    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1").optional();
        registrar.playToClient(MapSyncPayloads.Hello.TYPE, MapSyncPayloads.Hello.CODEC, (p, c) -> { if (client != null) client.hello(p); });
        registrar.playToClient(MapSyncPayloads.Index.TYPE, MapSyncPayloads.Index.CODEC, (p, c) -> { if (client != null) client.index(p); });
        registrar.playToClient(MapSyncPayloads.Tile.TYPE, MapSyncPayloads.Tile.CODEC, (p, c) -> { if (client != null) client.tile(p); });
        registrar.playToServer(MapSyncPayloads.Want.TYPE, MapSyncPayloads.Want.CODEC, ServerMapSync::onWant);
        registrar.playToServer(MapSyncPayloads.Chunks.TYPE, MapSyncPayloads.Chunks.CODEC, ServerMapSync::onChunks);
        registrar.playToServer(MapSyncPayloads.Labels.TYPE, MapSyncPayloads.Labels.CODEC, ServerMapSync::onLabels);
        registrar.playToServer(MapSyncPayloads.Waypoints.TYPE, MapSyncPayloads.Waypoints.CODEC, ServerMapSync::onWaypoints);
    }

    // ---- lifecycle ----

    private static ScheduledExecutorService worker() {
        if (worker == null) {
            worker = Executors.newSingleThreadScheduledExecutor(task -> {
                Thread thread = new Thread(task, "Frontier Map server");
                thread.setDaemon(true);
                thread.setPriority(Thread.MIN_PRIORITY);
                return thread;
            });
            worker.scheduleWithFixedDelay(ServerMapSync::saveAllTiles, TILE_SAVE_SECONDS, TILE_SAVE_SECONDS, TimeUnit.SECONDS);
        }
        return worker;
    }

    private static void work(Runnable task) {
        try {
            worker().execute(() -> {
                try {
                    task.run();
                } catch (RuntimeException e) {
                    LOGGER.error("Frontier Map: server map work failed", e);
                }
            });
        } catch (RejectedExecutionException ignored) {
            // The server is stopping.
        }
    }

    /** Worker thread: the tiles of everyone online. The map is copied because players come and go on the server thread. */
    private static final Map<UUID, PlayerMapData> WORKER_VIEW = new java.util.concurrent.ConcurrentHashMap<>();

    private static void saveAllTiles() {
        WORKER_VIEW.values().forEach(PlayerMapData::saveTiles);
    }

    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        MinecraftServer server = player.server;
        // The owner of a singleplayer world keeps the map on the same computer already; guests on LAN are kept here.
        if (server.isSingleplayerOwner(player.getGameProfile()) || !MapReceivers.has(player, MapSyncPayloads.Hello.TYPE))
            return;
        UUID id = player.getUUID();
        PlayerMapData data = new PlayerMapData(server.getWorldPath(LevelResource.ROOT).resolve("frontier_map").resolve(id.toString()));
        PENDING.put(id, data);
        work(() -> {
            data.loadSmall();
            WORKER_VIEW.put(id, data);
            List<MapSyncPayloads.TileMask> index = data.loadIndex();
            server.execute(() -> start(server, id, data, index));
        });
    }

    /** Server thread, once the player's map is read. */
    private static void start(MinecraftServer server, UUID id, PlayerMapData data, List<MapSyncPayloads.TileMask> index) {
        ServerPlayer player = server.getPlayerList().getPlayer(id);
        if (PENDING.get(id) != data || player == null) {        // left (and maybe came back) while it was read
            work(() -> WORKER_VIEW.remove(id, data));
            return;
        }
        PENDING.remove(id);
        ONLINE.put(id, data);
        OUTGOING.put(id, new ConcurrentLinkedQueue<>());
        boolean first = !data.migrated;
        PacketDistributor.sendToPlayer(player, new MapSyncPayloads.Hello(first, List.copyOf(data.seen), List.copyOf(data.known),
                List.copyOf(data.fresh), List.copyOf(data.waypoints.values()), List.copyOf(data.removed), index.size()));
        if (first) {
            data.migrated = true;            // the client merges its ink marks now; later it takes the server's
            data.dirty = true;
        }
        int from = 0;
        do {
            int to = Math.min(index.size(), from + MapSyncPayloads.MAX_TILES_PER_PACKET);
            PacketDistributor.sendToPlayer(player, new MapSyncPayloads.Index(List.copyOf(index.subList(from, to)), to == index.size()));
            from = to;
        } while (from < index.size());
    }

    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID id = event.getEntity().getUUID();
        OUTGOING.remove(id);
        PACE.remove(id);
        PENDING.remove(id);
        PlayerMapData data = ONLINE.remove(id);
        if (data == null) return;
        String small = data.dirty ? data.snapshot() : null;
        work(() -> {
            if (small != null) data.writeSmall(small);
            data.closeTiles();
            WORKER_VIEW.remove(id, data);
        });
    }

    /** Everything saved before the world closes; waits a few seconds at most. */
    public static void onServerStopping(ServerStoppingEvent event) {
        for (PlayerMapData data : ONLINE.values()) {
            String small = data.dirty ? data.snapshot() : null;
            work(() -> {
                if (small != null) data.writeSmall(small);
                data.closeTiles();
            });
        }
        ONLINE.clear();
        PENDING.clear();
        OUTGOING.clear();
        PACE.clear();
        if (worker == null) return;
        worker.shutdown();
        try {
            if (!worker.awaitTermination(10, TimeUnit.SECONDS))
                LOGGER.warn("Frontier Map: still saving the players' maps when the server stopped");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        worker = null;
        WORKER_VIEW.clear();
    }

    public static void onTick(ServerTickEvent.Post event) {
        if (ONLINE.isEmpty()) return;
        MinecraftServer server = event.getServer();
        for (Map.Entry<UUID, Queue<MapSyncPayloads.Tile>> entry : OUTGOING.entrySet()) {
            Queue<MapSyncPayloads.Tile> queue = entry.getValue();
            if (queue.isEmpty()) continue;
            ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
            if (player == null) continue;
            int budget = TILE_BYTES_PER_TICK;
            MapSyncPayloads.Tile tile;
            while (budget > 0 && (tile = queue.poll()) != null) {
                PacketDistributor.sendToPlayer(player, tile);
                budget -= tile.data().length;
            }
        }
        if (++ticks % SMALL_SAVE_TICKS == 0)
            for (PlayerMapData data : ONLINE.values())
                if (data.dirty) {
                    String small = data.snapshot();
                    work(() -> data.writeSmall(small));
                }
    }

    // ---- from the client (server thread) ----

    private static PlayerMapData dataOf(IPayloadContext context) {
        return context.player() instanceof ServerPlayer player ? ONLINE.get(player.getUUID()) : null;
    }

    private static void onWant(MapSyncPayloads.Want want, IPayloadContext context) {
        PlayerMapData data = dataOf(context);
        if (data == null) return;
        UUID id = context.player().getUUID();
        Queue<MapSyncPayloads.Tile> queue = OUTGOING.get(id);
        List<Long> keys = new ArrayList<>(new java.util.LinkedHashSet<>(want.keys()));
        work(() -> {
            for (long key : keys) {
                if (!data.hasTile(key)) continue;
                byte[] bytes = data.tileBytes(key);
                if (bytes != null && bytes.length <= MapSyncPayloads.MAX_TILE_BYTES) queue.add(new MapSyncPayloads.Tile(key, bytes));
            }
        });
    }

    private static void onChunks(MapSyncPayloads.Chunks upload, IPayloadContext context) {
        PlayerMapData data = dataOf(context);
        if (data == null || upload.chunks().isEmpty() || !(context.player() instanceof ServerPlayer player)) return;
        long now = Util.getMillis();
        long[] pace = PACE.computeIfAbsent(player.getUUID(), k -> new long[2]);
        if (now - pace[0] >= 1000) { pace[0] = now; pace[1] = 0; }
        if (++pace[1] > CHUNK_PACKETS_PER_SECOND) return;
        ServerLevel overworld = player.server.overworld();
        List<Long> chunks = new ArrayList<>(upload.chunks().size());
        for (long packed : upload.chunks()) {
            ChunkPos pos = new ChunkPos(packed);
            if (overworld.getWorldBorder().isWithinBounds(pos)) chunks.add(packed);
            else return;                  // a chunk the map can never have: the whole packet is wrong
        }
        byte[] compressed = upload.pixels();
        work(() -> {
            try {
                data.writeChunks(chunks, TileCodec.inflateExactly(compressed, chunks.size() * 256));
            } catch (IOException e) {
                LOGGER.debug("Frontier Map: refused an upload: {}", e.getMessage());
            }
        });
    }

    private static void onLabels(MapSyncPayloads.Labels labels, IPayloadContext context) {
        PlayerMapData data = dataOf(context);
        if (data == null) return;
        boolean changed = false;
        for (String raw : labels.ids()) {
            ResourceLocation parsed = ResourceLocation.tryParse(raw);
            if (parsed == null) continue;
            String id = parsed.toString();
            changed |= switch (labels.kind()) {
                case MapSyncPayloads.SEEN -> PlayerMapData.addCapped(data.seen, id, MapSyncPayloads.MAX_LABELS);
                case MapSyncPayloads.KNOWN -> PlayerMapData.addCapped(data.known, id, MapSyncPayloads.MAX_LABELS);
                case MapSyncPayloads.FRESH -> PlayerMapData.addCapped(data.fresh, id, MapSyncPayloads.MAX_LABELS);
                case MapSyncPayloads.SETTLED -> data.fresh.remove(id);
                default -> false;
            };
        }
        data.dirty |= changed;
    }

    private static void onWaypoints(MapSyncPayloads.Waypoints change, IPayloadContext context) {
        PlayerMapData data = dataOf(context);
        if (data == null || !WaypointRules.allowedNow()) return;
        for (Waypoint w : change.put()) {
            if (w.id().isBlank()) continue;
            if (!data.waypoints.containsKey(w.id()) && data.waypoints.size() >= dev.carb.frontiermap.store.WaypointStore.MAX_WAYPOINTS)
                continue;
            data.waypoints.put(w.id(), w);
            data.removed.remove(w.id());
            data.dirty = true;
        }
        for (String id : change.removed()) {
            if (data.waypoints.remove(id) != null) data.dirty = true;
            data.tombstone(id);
            data.dirty = true;
        }
    }
}
