package dev.carb.frontiermap.client;

import dev.carb.frontiermap.store.Waypoint;
import dev.carb.frontiermap.store.WaypointStore;
import net.minecraft.client.Minecraft;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** The session's hand-made waypoints and whether the server allows them. Client thread only. */
public final class MapWaypoints {
    static final int[] PALETTE = {0xD9483B, 0xE8A33D, 0xF2E05A, 0x6DB33F, 0x38A89D, 0x4A90D9, 0x8E6BC2, 0xF2EAD6};

    private static WaypointStore store;
    private static List<Waypoint> all = List.of();
    private static boolean allowed = true;

    private MapWaypoints() {}

    static void open(Path folder) {
        close();
        store = new WaypointStore(folder);
        all = store.load();
    }

    static void close() {
        if (store != null) store.close();
        store = null;
        all = List.of();
        WaypointIcons.clear();
    }

    /** A new connection starts allowed until its server says otherwise. */
    static void forgetServerRule() { allowed = true; }

    /** From the server's packet. Nothing on disk changes: the waypoints return if it allows them again. */
    public static void setAllowed(boolean value) {
        allowed = value;
        Minecraft mc = Minecraft.getInstance();
        if (value) return;
        if (mc.screen instanceof WaypointScreen form) form.leave();
        else if (mc.screen instanceof ItemPickerScreen picker) picker.leaveForm();
    }

    static boolean allowed() { return allowed && store != null; }

    /** What the map draws: nothing at all while the server forbids waypoints. */
    static List<Waypoint> shown() {
        if (!allowed()) return List.of();
        if (shownOf != all) {
            shownOf = all;
            shownList = all.stream().filter(w -> !w.off()).toList();
        }
        return shownList;
    }

    private static List<Waypoint> shownOf, shownList = List.of();

    /** The large map's list: the switched-off waypoints too, drawn faded, so they can be found and switched on again. */
    static List<Waypoint> listed() { return allowed() ? all : List.of(); }

    static boolean canAdd() { return allowed() && all.size() < WaypointStore.MAX_WAYPOINTS; }

    /** The waypoint already on this exact block, if any. */
    static Waypoint at(int x, int z) {
        for (Waypoint w : listed())
            if (w.x() == x && w.z() == z) return w;
        return null;
    }

    static String newId() { return UUID.randomUUID().toString(); }

    /** Adds a waypoint, or replaces the one with the same id. */
    static void put(Waypoint waypoint) {
        if (!allowed()) return;
        List<Waypoint> next = new ArrayList<>(all);
        int at = indexOf(waypoint.id());
        if (at >= 0) next.set(at, waypoint);
        else if (next.size() < WaypointStore.MAX_WAYPOINTS) next.add(waypoint);
        else return;
        commit(next);
        MapSyncClient.waypointPut(waypoint);
    }

    static void remove(String id) {
        int at = indexOf(id);
        if (!allowed() || at < 0) return;
        List<Waypoint> next = new ArrayList<>(all);
        next.remove(at);
        commit(next);
        MapSyncClient.waypointRemoved(id);
    }

    /** Every waypoint, switched off or not, whatever the server allows: what the sync merges. */
    static List<Waypoint> all() { return all; }

    /** The list merged with the server's copy; saved on this computer too, nothing sent back. */
    static void replaceAll(List<Waypoint> merged) {
        if (store == null) return;
        commit(merged.size() > WaypointStore.MAX_WAYPOINTS ? merged.subList(0, WaypointStore.MAX_WAYPOINTS) : merged);
    }

    private static int indexOf(String id) {
        for (int i = 0; i < all.size(); i++)
            if (all.get(i).id().equals(id)) return i;
        return -1;
    }

    private static void commit(List<Waypoint> next) {
        all = List.copyOf(next);
        store.save(all);
    }
}
