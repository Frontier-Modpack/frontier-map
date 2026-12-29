package dev.carb.frontiermap.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.carb.frontiermap.api.FrontierMapApi;
import dev.carb.frontiermap.api.MapIcon;
import dev.carb.frontiermap.api.MapSight;
import dev.carb.frontiermap.net.PinBoard;
import dev.carb.frontiermap.store.Waypoint;
import dev.carb.frontiermap.terrain.ChunkColumns;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector4f;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Small signs in the player's view for the hand-made waypoints, the pinned places and the places other mods add through
 * {@link FrontierMapApi#addSights}. Away from the crosshair a sign fades to nothing; the name appears only when the
 * crosshair is almost on it. The frame's own matrices are copied at {@code AFTER_SKY}, so field of view, view bobbing and
 * nausea are the world's. No world scan: one height per waypoint every second, from loaded chunks only.
 */
public final class WorldSights {
    private static final ResourceLocation WAYPOINT_ICON =
            ResourceLocation.fromNamespaceAndPath("frontier_map", "textures/gui/icon/waypoint.png");
    /** Distances from the crosshair, as a share of half the screen's height. */
    private static final float FOCUS = 0.08f, EDGE = 0.6f, NAME_FULL = 0.035f, NAME_GONE = 0.09f;
    /** Blocks: closer than this the place itself is in view. */
    private static final double NEAR_GONE = 12, NEAR_FULL = 24;
    private static final float MAX_ALPHA = 0.75f, MIN_SIZE = 3.5f, MAX_SIZE = 7f;
    /** The icons are whole textures, drawn through a scaled pose so the size need not be a whole number. */
    private static final int ART = 16;
    /** An item needs more room than the plain sign to be recognised. */
    private static final float ITEM_SCALE = 1.6f;
    private static final int HEIGHT_EVERY = 20, COVER_EVERY = 10;
    /** Blocks of ground over the eyes, in the dark of the sky, that count as being underground. */
    private static final int COVER_DEPTH = 8;
    private static final float PRESENCE_STEP = 0.1f;
    private static final double ABOVE_GROUND = 1.2;
    /** Beyond LIFT_FROM blocks a sign is at least this slope (rise per block, about 3.5 degrees) over the eye line, in full from LIFT_FULL. */
    private static final double HORIZON_LIFT = 0.06;
    private static final float LIFT_FROM = 40, LIFT_FULL = 120;
    /** Font treats an alpha under 4 as opaque. */
    private static final int MIN_TEXT_ALPHA = 8;

    private static final Matrix4f VIEW = new Matrix4f(), PROJECTION = new Matrix4f();
    private static final Vector4f POINT = new Vector4f();
    private static double cameraX, cameraY, cameraZ;
    private static boolean captured;

    private static float screenX, screenY, fromCrosshair;
    private static String nearestName;
    private static float nearestX, nearestY, nearestDistance;

    /**
     * Per waypoint id: [0] the ground height last known (NaN if never seen), [1] the height drawn now (NaN
     * before the first frame).
     * A waypoint has no saved height, so the ground is remembered the first time its chunk is loaded or scanned for the map.
     */
    private static final Map<String, double[]> HEIGHTS = new HashMap<>();
    /** Share of the way to the target covered each frame when the ground becomes known: a short glide, not a jump. */
    private static final double GLIDE = 0.12;
    private static boolean underground;
    private static float presence = 1;
    private static int ticks;

    private WorldSights() {}

    private static boolean wanted(Minecraft mc) {
        return MapSettings.sightsShown() && FrontierMapApi.hudVisible() && !mc.options.hideGui && mc.screen == null
                && mc.player != null && mc.level != null && mc.level.dimension() == Level.OVERWORLD;
    }

    public static void onRenderStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_SKY) return;
        captured = wanted(Minecraft.getInstance());
        if (!captured) return;
        VIEW.set(event.getModelViewMatrix());
        PROJECTION.set(event.getProjectionMatrix());
        var camera = event.getCamera().getPosition();
        cameraX = camera.x;
        cameraY = camera.y;
        cameraZ = camera.z;
    }

    public static void onTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (!wanted(mc)) return;
        ticks++;
        if (ticks % COVER_EVERY == 0) underground = isUnderground(mc);
        presence = Mth.clamp(presence + (underground ? -PRESENCE_STEP : PRESENCE_STEP), 0, 1);
        if (ticks % HEIGHT_EVERY == 0) refreshHeights(mc);
    }

    /** Mines and cellars: no sky light at the eyes and a good depth of ground above them. */
    private static boolean isUnderground(Minecraft mc) {
        BlockPos eyes = BlockPos.containing(mc.player.getEyePosition());
        return mc.level.getBrightness(LightLayer.SKY, eyes) == 0
                && eyes.getY() < mc.level.getHeight(Heightmap.Types.WORLD_SURFACE, eyes.getX(), eyes.getZ()) - COVER_DEPTH;
    }

    private static double[] state(String id) {
        return HEIGHTS.computeIfAbsent(id, k -> new double[] {Double.NaN, Double.NaN});
    }

    /** Called when the map scans a chunk (game thread): remembers the ground under the waypoints in it, even far from the eyes. */
    public static void noteChunk(ChunkColumns chunk) {
        List<Waypoint> shown = MapWaypoints.shown();
        for (int i = 0; i < shown.size(); i++) {
            Waypoint w = shown.get(i);
            noteGround(chunk, w.id(), w.x(), w.z());
        }
        for (PinBoard.Pin pin : MapPins.shown()) noteGround(chunk, groundKey(pin), pin.x(), pin.z());
    }

    private static void noteGround(ChunkColumns chunk, String id, int x, int z) {
        if ((x >> 4) == chunk.chunkX() && (z >> 4) == chunk.chunkZ())
            state(id)[0] = chunk.heights()[(z & 15) * 16 + (x & 15)] + 1 + ABOVE_GROUND;
    }

    /** By the spot, not the player: a new pin starts from its own ground. */
    private static String groundKey(PinBoard.Pin pin) { return "pin/" + pin.x() + "/" + pin.z(); }

    /** Once a second: the ground of the waypoints whose chunk is loaded; the others keep the last known height. */
    private static void refreshHeights(Minecraft mc) {
        List<Waypoint> shown = MapWaypoints.shown();
        for (int i = 0; i < shown.size(); i++) {
            Waypoint w = shown.get(i);
            refreshHeight(mc, w.id(), w.x(), w.z());
        }
        for (PinBoard.Pin pin : MapPins.shown()) refreshHeight(mc, groundKey(pin), pin.x(), pin.z());
    }

    private static void refreshHeight(Minecraft mc, String id, int x, int z) {
        if (mc.level.hasChunk(x >> 4, z >> 4))
            state(id)[0] = mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) + ABOVE_GROUND;
    }

    /** Before the ground is known the sign keeps the height where it first appeared (eye line, never re-read each frame); when it becomes known the sign glides there. */
    private static double heightOf(String id) {
        double[] h = state(id);
        if (Double.isNaN(h[1])) h[1] = Double.isNaN(h[0]) ? cameraY : h[0];
        else if (!Double.isNaN(h[0])) {
            h[1] += (h[0] - h[1]) * GLIDE;
            if (Math.abs(h[0] - h[1]) < 0.05) h[1] = h[0];
        }
        return h[1];
    }

    /** Where the sign of this spot goes. The roof or the canopy is not the spot: close by, a sign far above the eyes comes down to the eye line. */
    private static double signHeight(String id, int x, int z) {
        double y = heightOf(id);
        return y - cameraY > ROOF_RISE && Math.hypot(x + 0.5 - cameraX, z + 0.5 - cameraZ) < ROOF_RANGE ? cameraY : y;
    }

    public static void render(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        boolean ready = captured && wanted(mc) && presence > 0;
        captured = false;
        if (!ready) return;
        GuiGraphics g = event.getGuiGraphics();
        float width = mc.getWindow().getGuiScaledWidth(), height = mc.getWindow().getGuiScaledHeight();
        nearestName = null;
        nearestDistance = Float.MAX_VALUE;
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        List<Waypoint> waypoints = MapWaypoints.shown();
        for (int i = 0; i < waypoints.size(); i++) {
            Waypoint w = waypoints.get(i);
            sign(g, w.x() + 0.5, signHeight(w.id(), w.x(), w.z()), w.z() + 0.5, w.name(), WAYPOINT_ICON, w.icon(), w.colour(), 0, width, height);
        }
        for (PinBoard.Pin pin : MapPins.shown()) pin(g, mc, pin, width, height);
        List<Supplier<List<MapSight>>> sources = FrontierMapApi.sightSources();
        for (int s = 0; s < sources.size(); s++) {
            List<MapSight> sights = sightsOf(sources.get(s));
            for (int i = 0; i < sights.size(); i++) {
                MapSight sight = sights.get(i);
                if (sight == null) continue;
                sign(g, sight.x(), sight.y(), sight.z(), sight.name(), sight.icon().texture(), null, 0xFFFFFF,
                        sight.maxDistance(), width, height);
            }
        }
        g.setColor(1, 1, 1, 1);
        name(g, mc);
        RenderSystem.disableBlend();
    }

    /** A pinned place: its icon in the ring it has on the map, and its name only if this player knows it. */
    private static void pin(GuiGraphics g, Minecraft mc, PinBoard.Pin pin, float width, float height) {
        MapIcon icon = MapPlace.iconOf(pin.place());
        Component name = MapPlace.nameOf(pin.place());
        float fade = MapPins.alpha(pin);
        float size = sign(g, pin.x() + 0.5, signHeight(groundKey(pin), pin.x(), pin.z()), pin.z() + 0.5,
                name == null ? "" : name.getString(), icon == null ? null : icon.texture(), null, 0xFFFFFF, 0, width, height, fade);
        if (size <= 0) return;
        g.setColor(1, 1, 1, 1);
        PinPainter.ring(g.bufferSource().getBuffer(RenderType.gui()), g.pose().last().pose(), screenX, screenY,
                size * PIN_RING, icon == null, PingRings.colourOf(mc, pin.from()), drawnAlpha);
        g.flush();
        MapCanvas.blend();
    }

    /** Radius of a pin's ring, in sizes of the icon inside it. */
    private static final float PIN_RING = 1f;
    /** The opacity of the last {@link #sign} drawn. */
    private static float drawnAlpha;

    /** Close to a waypoint, ground this far above the eyes is a roof or a canopy over it. */
    private static final double ROOF_RANGE = 32, ROOF_RISE = 4;
    private static boolean sourceFailed;

    /** A source of another mod that fails or gives nothing is skipped (and logged once), never a crash on every frame. */
    private static List<MapSight> sightsOf(Supplier<List<MapSight>> source) {
        try {
            List<MapSight> sights = source.get();
            return sights == null ? List.of() : sights;
        } catch (RuntimeException e) {
            if (!sourceFailed) {
                sourceFailed = true;
                com.mojang.logging.LogUtils.getLogger().error("A map sight source failed; it is skipped", e);
            }
            return List.of();
        }
    }

    private static void sign(GuiGraphics g, double x, double y, double z, String name, ResourceLocation icon, String item, int colour,
                             double maxDistance, float width, float height) {
        sign(g, x, y, z, name, icon, item, colour, maxDistance, width, height, 1);
    }

    /** Draws a sign, or only makes room for it without an {@code icon}, and says how large it is; 0 when it is not in sight. */
    private static float sign(GuiGraphics g, double x, double y, double z, String name, ResourceLocation icon, String item, int colour,
                              double maxDistance, float width, float height, float fade) {
        double dx = x - cameraX, dz = z - cameraZ, flat = Math.sqrt(dx * dx + dz * dz);
        // Far away the ground sits under the horizon line when the eyes are higher: the sign is lifted so it
        // never goes under it.
        y = Math.max(y, cameraY + flat * HORIZON_LIFT * smooth((float) flat, LIFT_FROM, LIFT_FULL));
        float distance = (float) (Mth.clamp((flat - NEAR_GONE) / (NEAR_FULL - NEAR_GONE), 0, 1));
        if (distance <= 0 || !project(dx, y - cameraY, dz, width, height) || fromCrosshair >= EDGE) return 0;
        if (maxDistance > 0) {
            if (flat >= maxDistance) return 0;
            distance *= 1 - smooth((float) (flat / maxDistance), 0.8f, 1f);
        }
        float gaze = 1 - smooth(fromCrosshair, FOCUS, EDGE);
        float alpha = MAX_ALPHA * gaze * gaze * distance * presence * fade;
        if (alpha < 0.02f) return 0;
        drawnAlpha = alpha;
        float size = Mth.lerp(gaze, MIN_SIZE, MAX_SIZE);
        float itemSize = size * ITEM_SCALE;
        if (item != null && WaypointIcons.draw(g, item, screenX, screenY, itemSize, colour, alpha)) size = itemSize;
        else if (icon != null) {
            g.setColor((colour >> 16 & 255) / 255f, (colour >> 8 & 255) / 255f, (colour & 255) / 255f, alpha);
            g.pose().pushPose();
            g.pose().translate(screenX, screenY, 0);
            g.pose().scale(size / ART, size / ART, 1);
            g.blit(icon, -ART / 2, -ART / 2, ART, ART, 0, 0, ART, ART, ART, ART);
            g.pose().popPose();
        }
        if (fromCrosshair < NAME_GONE && fromCrosshair < nearestDistance && !name.isEmpty()) {
            nearestDistance = fromCrosshair;
            nearestName = name;
            nearestX = screenX;
            nearestY = screenY + size / 2 + 2;
        }
        return size;
    }

    /** The one name, under the sign nearest the crosshair. */
    private static void name(GuiGraphics g, Minecraft mc) {
        if (nearestName == null) return;
        float fade = (1 - smooth(nearestDistance, NAME_FULL, NAME_GONE)) * presence;
        int alpha = Math.round(fade * 255);
        if (alpha < MIN_TEXT_ALPHA) return;
        g.pose().pushPose();
        g.pose().translate(nearestX, nearestY, 0);
        g.drawString(mc.font, nearestName, -mc.font.width(nearestName) / 2, 0, alpha << 24 | 0xF0E6D0, true);
        g.pose().popPose();
    }

    /** Camera-relative point to GUI coordinates; false when it is behind the camera or off the screen. */
    private static boolean project(double x, double y, double z, float width, float height) {
        POINT.set((float) x, (float) y, (float) z, 1);
        VIEW.transform(POINT);
        PROJECTION.transform(POINT);
        if (POINT.w <= 0) return false;
        float ndcX = POINT.x / POINT.w, ndcY = POINT.y / POINT.w;
        if (ndcX < -1 || ndcX > 1 || ndcY < -1 || ndcY > 1) return false;
        screenX = (ndcX + 1) / 2 * width;
        screenY = (1 - ndcY) / 2 * height;
        float offX = screenX - width / 2, offY = screenY - height / 2;
        fromCrosshair = Mth.sqrt(offX * offX + offY * offY) / (height / 2);
        return true;
    }

    private static float smooth(float value, float from, float to) {
        float t = Mth.clamp((value - from) / (to - from), 0, 1);
        return t * t * (3 - 2 * t);
    }
}
