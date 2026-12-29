package dev.carb.frontiermap.client;

import dev.carb.frontiermap.api.FrontierMapApi;
import dev.carb.frontiermap.label.MapLabels;
import dev.carb.frontiermap.store.MapFolders;
import dev.carb.frontiermap.store.MapStore;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;

import java.nio.file.Path;

/**
 * Starts and stops the survey with the session, and feeds it the chunks the client receives. The folder on this computer is
 * always written; when the server keeps a copy too ({@link MapSyncClient}) it is merged in at login.
 */
public final class MapClient {
    private static final CaptureQueue QUEUE = new CaptureQueue();
    private static MapStore store;
    private static TileTextures textures;
    private static int ticks;
    private static boolean overlaysInvalidated;
    private static Component placeLabel = Component.empty();

    static Component placeLabel() { return placeLabel; }

    /** Release snapshot references before an integration releases its icon textures. Client thread only. */
    public static void invalidateOverlays() {
        MapCanvas.clear();
        placeLabel = Component.empty();
        overlaysInvalidated = true;
    }

    static TileTextures textures() { return textures; }

    private MapClient() {}

    static MapStore store() {
        return store;
    }

    /** The large map framed on this rectangle of blocks, or null while the map is not running (off, elsewhere, no world). */
    static MapScreen screenFraming(double minX, double minZ, double maxX, double maxZ) {
        if (store == null || textures == null) return null;
        return MapScreen.framing(store, minX, minZ, maxX, maxZ);
    }

    public static void onLogin(ClientPlayerNetworkEvent.LoggingIn event) {
        closeStore();
        MapSyncClient.reset();
        Minecraft mc = Minecraft.getInstance();
        Path folder = MapFolders.of(mc.gameDirectory.toPath(), worldKey(mc), event.getPlayer().getUUID());
        store = new MapStore(folder);
        MapWaypoints.open(folder);
        MapLabels.open(folder);
        MapSyncClient.opened();
    }

    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        MapSyncClient.reset();
        closeStore();
        PingRings.clear();
        MapPins.clear();
        MapWaypoints.forgetServerRule();
        MapPeople.clear();
        dev.carb.frontiermap.building.MapBuildings.clearFlags();
        dev.carb.frontiermap.building.MapBuildings.clearHomes();
    }

    private static void closeStore() {
        QUEUE.clear();
        ZoneHint.clear();
        MapWaypoints.close();
        MapLabels.close();
        LabelCues.clear();
        MapCanvas.clear();
        placeLabel = Component.empty();
        if (textures != null) { textures.close(); textures = null; }
        if (store != null) {
            store.close();
            store = null;
        }
    }

    private static String worldKey(Minecraft mc) {
        if (mc.getSingleplayerServer() != null) {
            Path root = mc.getSingleplayerServer().getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
            return "world_" + root.getFileName();
        }
        ServerData server = mc.getCurrentServer();
        return server != null ? "server_" + server.ip : "lan";
    }

    /** Respawn and change of dimension: the server's people list starts again. */
    public static void onClone(ClientPlayerNetworkEvent.Clone event) { MapPeople.clear(); }

    public static void onChunkLoad(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ClientLevel level && level.dimension() == Level.OVERWORLD
                && event.getChunk() instanceof LevelChunk chunk && !onlyFilmed(chunk.getPos()))
            QUEUE.add(chunk.getPos());
    }

    /** A chunk a scene's camera flies over, far from the player (Frontier Core, {@code FarView}): seen, not surveyed. */
    private static boolean onlyFilmed(ChunkPos pos) {
        Minecraft mc = Minecraft.getInstance();
        return !FrontierMapApi.hudVisible() && mc.player != null
                && mc.player.chunkPosition().getChessboardDistance(pos) > mc.options.getEffectiveRenderDistance() + 3;
    }

    public static void onTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (store == null || mc.level == null || mc.player == null)
            return;
        MapSyncClient.tick();
        MapPins.tick(mc);
        boolean active = FrontierMapApi.enabled() && mc.level.dimension() == Level.OVERWORLD;
        // Away from the Overworld, in a scene or with the map off, pings are not kept for later.
        if (!active || !FrontierMapApi.hudVisible()) PingRings.clear();
        if (active) {
            if (textures == null) {
                ticks = 0;
                overlaysInvalidated = false;
                textures = new TileTextures(store);
                store.listen(true);
                MapCanvas.collect();
                placeLabel = FrontierMapApi.placeLabel();
            }
            QUEUE.tick(mc.level, mc.player.chunkPosition(), store);
            MapLabels.tick(mc.player.getX(), mc.player.getZ(), mc.level.dimension().location());
            ZoneHint.tick(mc);
            MapPeople.tick(mc, Minimap.visible() || MapScreen.showing(mc.screen));
            // Nothing is drawing: keep the queue short and let unused tile textures go.
            if (!Minimap.visible() && !MapScreen.showing(mc.screen)) textures.update();
            // A pinned place in the view takes its icon and name from the marks, even with no map showing.
            if (overlaysInvalidated || (++ticks % 10 == 0 && (Minimap.visible() || MapScreen.showing(mc.screen)
                    || MapSettings.sightsShown() && !MapPins.shown().isEmpty()))) {
                overlaysInvalidated = false;
                MapCanvas.collect();
                placeLabel = FrontierMapApi.placeLabel();
            }
        } else {
            MapPeople.tick(mc, false);
            if (textures != null) {
                if (MapScreen.showing(mc.screen)) mc.setScreen(null);
                store.listen(false);
                textures.close(); textures = null;
                MapCanvas.clear();
            }
        }
        while (MapKeys.OPEN.consumeClick())
            if (active && mc.screen == null)
                mc.setScreen(new MapScreen(store));
        while (MapKeys.ADD_WAYPOINT.consumeClick())
            if (active && mc.screen == null && MapWaypoints.canAdd())
                mc.setScreen(WaypointScreen.create(null, mc.player.blockPosition().getX(), mc.player.blockPosition().getZ()));
        while (MapKeys.TOGGLE_MINIMAP.consumeClick())
            if (active && mc.screen == null) MapSettings.toggleMinimap();
        while (MapKeys.TOGGLE_SIGHTS.consumeClick())
            if (active && mc.screen == null) MapSettings.toggleSights();
        while (MapKeys.ZOOM_IN.consumeClick())
            if (active && mc.screen == null) MapSettings.zoomMinimap(1);
        while (MapKeys.ZOOM_OUT.consumeClick())
            if (active && mc.screen == null) MapSettings.zoomMinimap(-1);
    }
}
