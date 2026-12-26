package dev.carb.frontiermap.client;

import dev.carb.frontiermap.label.MapLabels;
import dev.carb.frontiermap.net.MapSyncPayloads;
import dev.carb.frontiermap.net.ServerMapSync;
import dev.carb.frontiermap.store.MapStore;
import dev.carb.frontiermap.store.Waypoint;
import dev.carb.frontiermap.tile.TileCodec;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * The client half of {@link ServerMapSync}: merges the server's copy of the map into this computer's at login, then tells
 * the server what changes, in small batches twice a second. Until the server says it keeps a copy (and always on a server
 * without the mod, or in singleplayer) nothing is sent and the map lives only on disk, as before. Client thread only,
 * except the queue of wanted tiles, which the map's thread fills.
 */
public final class MapSyncClient {
    private static final int FLUSH_TICKS = 10;
    private static final int CHUNK_PACKETS_PER_FLUSH = 4;
    /** Packets to the server stay well under the 32 KB vanilla limit. */
    private static final int WAYPOINTS_PER_PACKET = 32;
    private static final int LABEL_BYTES_PER_PACKET = 24_000;

    /** The server keeps a copy, and the merge is done. */
    private static boolean active;
    /** A hello that came before the world's map was open. */
    private static MapSyncPayloads.Hello waiting;
    private static final Map<Long, long[]> index = new HashMap<>();
    private static boolean indexDone;
    /** Ink marks changed before the merge: re-applied over the server's. */
    private static final List<Object[]> earlyInk = new ArrayList<>();
    private static final Set<String> earlyRemovals = new LinkedHashSet<>();
    private static final Map<Integer, Set<String>> outLabels = new HashMap<>();
    private static final Queue<List<Long>> wants = new ConcurrentLinkedQueue<>();
    private static int ticks;

    private MapSyncClient() {}

    public static void install() {
        ServerMapSync.onClient(new ServerMapSync.ClientSink() {
            @Override public void hello(MapSyncPayloads.Hello hello) { MapSyncClient.hello(hello); }
            @Override public void index(MapSyncPayloads.Index part) { MapSyncClient.index(part); }
            @Override public void tile(MapSyncPayloads.Tile tile) { MapSyncClient.tile(tile); }
        });
        MapLabels.onChange(MapSyncClient::labelChanged);
    }

    /** A new connection, or none: everything forgotten (what was not sent is found again at the next login). */
    static void reset() {
        active = false;
        waiting = null;
        index.clear();
        indexDone = false;
        earlyInk.clear();
        earlyRemovals.clear();
        outLabels.clear();
        wants.clear();
    }

    /** The world's map is open: a hello that waited is merged now. */
    static void opened() {
        MapSyncPayloads.Hello hello = waiting;
        waiting = null;
        if (hello != null) hello(hello);
    }

    private static void hello(MapSyncPayloads.Hello hello) {
        MapLabels.Memory local = MapLabels.memory();
        if (MapClient.store() == null || local == null) {
            waiting = hello;
            return;
        }
        Set<ResourceLocation> serverSeen = ids(hello.seen()), serverKnown = ids(hello.known()), serverFresh = ids(hello.fresh());
        Set<ResourceLocation> seen = union(local.seen(), serverSeen), known = union(local.known(), serverKnown);
        Set<ResourceLocation> fresh;
        if (hello.firstSync()) fresh = union(local.fresh(), serverFresh);
        else {                       // the server's ink marks, with what changed here before it answered
            fresh = new HashSet<>(serverFresh);
            for (Object[] change : earlyInk)
                if (change[0] == MapLabels.Change.FRESH) fresh.add((ResourceLocation) change[1]);
                else fresh.remove((ResourceLocation) change[1]);
        }
        earlyInk.clear();
        MapLabels.replace(new MapLabels.Memory(seen, known, fresh));
        queueLabels(MapSyncPayloads.SEEN, minus(seen, serverSeen));
        queueLabels(MapSyncPayloads.KNOWN, minus(known, serverKnown));
        queueLabels(MapSyncPayloads.FRESH, minus(fresh, serverFresh));
        queueLabels(MapSyncPayloads.SETTLED, minus(serverFresh, fresh));

        // Waypoints: the server's, plus those only here that were never removed anywhere.
        Set<String> removed = new HashSet<>(hello.removed());
        removed.addAll(earlyRemovals);
        Map<String, Waypoint> merged = new LinkedHashMap<>();
        for (Waypoint w : hello.waypoints())
            if (!earlyRemovals.contains(w.id())) merged.put(w.id(), w);
        List<Waypoint> put = new ArrayList<>();
        for (Waypoint w : MapWaypoints.all())
            if (!merged.containsKey(w.id()) && !removed.contains(w.id())) {
                merged.put(w.id(), w);
                put.add(w);
            }
        MapWaypoints.replaceAll(List.copyOf(merged.values()));
        if (!earlyRemovals.isEmpty())
            PacketDistributor.sendToServer(new MapSyncPayloads.Waypoints(List.of(), List.copyOf(earlyRemovals)));
        // A few at a time: a packet to the server must stay under 32 KB.
        for (int from = 0; from < put.size(); from += WAYPOINTS_PER_PACKET)
            PacketDistributor.sendToServer(new MapSyncPayloads.Waypoints(
                    List.copyOf(put.subList(from, Math.min(put.size(), from + WAYPOINTS_PER_PACKET))), List.of()));
        earlyRemovals.clear();
        active = true;
        if (indexDone) reconcile();
    }

    private static void index(MapSyncPayloads.Index part) {
        for (MapSyncPayloads.TileMask mask : part.tiles()) index.put(mask.key(), mask.bits());
        if (!part.last()) return;
        indexDone = true;
        if (active) reconcile();
    }

    private static void reconcile() {
        MapStore store = MapClient.store();
        if (store == null) return;
        store.reconcile(new HashMap<>(index), wants::add);
        index.clear();
    }

    private static void tile(MapSyncPayloads.Tile tile) {
        MapStore store = MapClient.store();
        if (store != null) store.merge(tile.key(), tile.data());
    }

    private static void labelChanged(MapLabels.Change change, ResourceLocation id) {
        if (!active) {
            // Seen and known are merged as a union anyway; only the ink marks need remembering.
            if ((change == MapLabels.Change.FRESH || change == MapLabels.Change.SETTLED) && earlyInk.size() < MapSyncPayloads.MAX_LABELS)
                earlyInk.add(new Object[] {change, id});
            return;
        }
        int kind = switch (change) {
            case SEEN -> MapSyncPayloads.SEEN;
            case KNOWN -> MapSyncPayloads.KNOWN;
            case FRESH -> MapSyncPayloads.FRESH;
            case SETTLED -> MapSyncPayloads.SETTLED;
        };
        Set<String> out = outLabels.computeIfAbsent(kind, k -> new LinkedHashSet<>());
        out.add(id.toString());
        // the other ink kind may not be queued at all: never remove from an immutable empty set
        Set<String> other = kind == MapSyncPayloads.FRESH ? outLabels.get(MapSyncPayloads.SETTLED)
                : kind == MapSyncPayloads.SETTLED ? outLabels.get(MapSyncPayloads.FRESH) : null;
        if (other != null) other.remove(id.toString());
    }

    static void waypointPut(Waypoint waypoint) {
        if (active) PacketDistributor.sendToServer(new MapSyncPayloads.Waypoints(List.of(waypoint), List.of()));
    }

    static void waypointRemoved(String id) {
        if (active) PacketDistributor.sendToServer(new MapSyncPayloads.Waypoints(List.of(), List.of(id)));
        else if (earlyRemovals.size() < 256) earlyRemovals.add(id);
    }

    /** Every client tick while in a world. */
    static void tick() {
        if (!active || ++ticks % FLUSH_TICKS != 0 || Minecraft.getInstance().getConnection() == null) return;
        // Labels, wanted tiles and chunks in the order they happened: seen before fresh, so the server never
        // marks a place it does not have.
        for (int kind = MapSyncPayloads.SEEN; kind <= MapSyncPayloads.SETTLED; kind++) {
            Set<String> ids = outLabels.remove(kind);
            if (ids != null && !ids.isEmpty()) sendLabels(kind, new ArrayList<>(ids));
        }
        List<Long> wanted;
        while ((wanted = wants.poll()) != null)
            for (int from = 0; from < wanted.size(); from += MapSyncPayloads.MAX_TILES_PER_PACKET)
                PacketDistributor.sendToServer(new MapSyncPayloads.Want(List.copyOf(
                        wanted.subList(from, Math.min(wanted.size(), from + MapSyncPayloads.MAX_TILES_PER_PACKET)))));
        MapStore store = MapClient.store();
        if (store == null) return;
        for (int packet = 0; packet < CHUNK_PACKETS_PER_FLUSH; packet++) {
            List<Long> chunks = new ArrayList<>(MapSyncPayloads.MAX_CHUNKS_PER_PACKET);
            byte[] pixels = new byte[MapSyncPayloads.MAX_CHUNKS_PER_PACKET * 256];
            MapStore.Upload next;
            while (chunks.size() < MapSyncPayloads.MAX_CHUNKS_PER_PACKET && (next = store.pollUpload()) != null) {
                System.arraycopy(next.pixels(), 0, pixels, chunks.size() * 256, 256);
                chunks.add(next.chunk());
            }
            if (chunks.isEmpty()) return;
            byte[] packed = TileCodec.deflateBytes(java.util.Arrays.copyOf(pixels, chunks.size() * 256));
            if (packed.length <= MapSyncPayloads.MAX_CHUNK_BYTES)
                PacketDistributor.sendToServer(new MapSyncPayloads.Chunks(chunks, packed));
        }
    }

    private static void queueLabels(int kind, Set<ResourceLocation> ids) {
        if (ids.isEmpty()) return;
        Set<String> out = outLabels.computeIfAbsent(kind, k -> new LinkedHashSet<>());
        for (ResourceLocation id : ids) out.add(id.toString());
    }

    private static void sendLabels(int kind, List<String> ids) {
        List<String> part = new ArrayList<>();
        int bytes = 0;
        for (String id : ids) {
            int size = id.length() * 3 + 3;
            if (!part.isEmpty() && (bytes + size > LABEL_BYTES_PER_PACKET || part.size() == MapSyncPayloads.MAX_LABELS)) {
                PacketDistributor.sendToServer(new MapSyncPayloads.Labels(kind, List.copyOf(part)));
                part.clear();
                bytes = 0;
            }
            part.add(id);
            bytes += size;
        }
        if (!part.isEmpty()) PacketDistributor.sendToServer(new MapSyncPayloads.Labels(kind, List.copyOf(part)));
    }

    private static Set<ResourceLocation> ids(List<String> raw) {
        Set<ResourceLocation> out = new HashSet<>();
        for (String s : raw) {
            ResourceLocation id = ResourceLocation.tryParse(s);
            if (id != null) out.add(id);
        }
        return out;
    }

    private static Set<ResourceLocation> union(Set<ResourceLocation> a, Set<ResourceLocation> b) {
        Set<ResourceLocation> out = new HashSet<>(a);
        out.addAll(b);
        return out;
    }

    private static Set<ResourceLocation> minus(Set<ResourceLocation> a, Set<ResourceLocation> b) {
        Set<ResourceLocation> out = new HashSet<>(a);
        out.removeAll(b);
        return out;
    }
}
