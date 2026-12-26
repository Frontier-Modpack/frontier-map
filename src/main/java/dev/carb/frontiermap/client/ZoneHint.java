package dev.carb.frontiermap.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.carb.frontiermap.FrontierMap;
import dev.carb.frontiermap.zone.MapZone;
import dev.carb.frontiermap.zone.MapZones;
import dev.carb.frontiermap.zone.ZoneShape;
import dev.carb.frontiermap.zone.ZoneSize;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.commands.Commands;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;

/**
 * The area a hint points to: a wash of ink with a soft edge, never a
 * point, a centre mark or a name. Opening it brings up the large map framed on it; after the map is closed it stays on
 * both maps until the player walks into it or another one is opened. Memory only: nothing saved, nothing sent.
 * <p>
 * The wash is one small texture worked out once per zone (the alpha of each texel from its distance to the zone), drawn
 * stretched over the zone with linear filtering; nothing is computed while drawing.
 */
public final class ZoneHint {
    public static final String COMMAND = "frontier_map_zone";
    /** Texels along the longer side of the wash. */
    private static final int TEXELS = 128;
    /** Vermilion, a surveyor's red pencil: warm and strong on the pale desert and still lit on the dark ground. */
    private static final int INK_R = 0xD2, INK_G = 0x3C, INK_B = 0x1E;
    private static final float PEAK_ALPHA = 0.58f;
    /** The edge of the area: a soft but clear band, so the limit reads on any ground; its half width is a share of the radius. */
    private static final float RIM_ALPHA = 0.92f;
    private static final double RIM_HALF = 0.07;
    /** On opening the wash swells in and settles with one small pulse, over this many milliseconds. */
    private static final long PULSE_MS = 1400;
    /** The fade starts this share of the radius inside the edge and ends a third of it outside. */
    private static final double FADE = 0.45;
    private static final int CHECK_TICKS = 20;

    private static ZoneShape shape;
    private static ResourceLocation dimension;
    private static DynamicTexture texture;
    private static ResourceLocation textureId;
    private static int nextTexture;
    private static double washMinX, washMinZ, washMaxX, washMaxZ;
    private static boolean wasInside;
    private static int ticks;
    private static long shownAt;

    private ZoneHint() {}

    /** The command a click in a text runs: the id of a zone or a place name, then small, medium or large. */
    public static String command(String id, String size) {
        return "/" + COMMAND + " " + id + " " + ZoneSize.byName(size).id();
    }

    /** Client only, from chat clicks and our screens; nothing reaches the server. */
    public static void registerCommand(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal(COMMAND)
                .then(Commands.argument("zone", StringArgumentType.greedyString()).executes(context -> {
                    String[] words = StringArgumentType.getString(context, "zone").strip().split("\\s+");
                    String size = words.length > 1 ? words[1] : null;
                    Minecraft mc = Minecraft.getInstance();
                    // the screen the zone was clicked in, to go back to when the map closes; the chat closes instead
                    Screen from = mc.screen instanceof ChatScreen ? null : mc.screen;
                    mc.tell(() -> showZone(words[0], size, from));     // after the screen has finished handling the click
                    return 1;
                })));
    }

    /** Opens the large map on the zone with this id, widened by the size. False if there is no such zone or no map. */
    public static boolean showZone(String id, String size) {
        return showZone(id, size, null);
    }

    /** As {@link #showZone(String, String)}; closing the map then goes back to {@code back} (null: the game). */
    public static boolean showZone(String id, String size, Screen back) {
        MapZone zone = MapZones.find(id);
        if (zone == null) return false;
        ZoneShape sized = zone.shape().withRadius(ZoneSize.byName(size).apply(zone.shape().radius()));
        return show(zone.dimension(), sized, back);
    }

    /** Opens the large map on this area (no widening). False when the map is off or the player is elsewhere. */
    public static boolean show(ResourceLocation inDimension, ZoneShape area) {
        return show(inDimension, area, null);
    }

    private static boolean show(ResourceLocation inDimension, ZoneShape area, Screen back) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || !mc.level.dimension().location().equals(inDimension)) return false;
        MapScreen screen = MapClient.screenFraming(area.minX(), area.minZ(), area.maxX(), area.maxZ());
        if (screen == null) return false;
        remember(inDimension, area, mc);
        screen.returnTo(back);
        mc.setScreen(screen);
        return true;
    }

    private static void remember(ResourceLocation inDimension, ZoneShape area, Minecraft mc) {
        clear();
        shape = area;
        dimension = inDimension;
        wasInside = area.contains(mc.player.getX(), mc.player.getZ());
        ticks = 0;
        shownAt = System.currentTimeMillis();
        double reach = area.radius() * FADE / 3;
        washMinX = area.minX() - reach;
        washMinZ = area.minZ() - reach;
        washMaxX = area.maxX() + reach;
        washMaxZ = area.maxZ() + reach;
        double spanX = washMaxX - washMinX, spanZ = washMaxZ - washMinZ;
        int width = spanX >= spanZ ? TEXELS : Math.max(8, (int) Math.ceil(TEXELS * spanX / spanZ));
        int height = spanZ >= spanX ? TEXELS : Math.max(8, (int) Math.ceil(TEXELS * spanZ / spanX));
        texture = new DynamicTexture(width, height, false);
        NativeImage pixels = texture.getPixels();
        double inner = area.radius() * (1 - FADE), outer = area.radius() * (1 + FADE / 3);
        for (int ty = 0; ty < height; ty++)
            for (int tx = 0; tx < width; tx++) {
                double x = washMinX + (tx + 0.5) * spanX / width, z = washMinZ + (ty + 0.5) * spanZ / height;
                double t = Mth.clamp((area.distanceToCore(x, z) - inner) / (outer - inner), 0, 1);
                double fade = 1 - t * t * (3 - 2 * t);      // smoothstep: no line where the edge begins
                double fromEdge = Math.abs(area.distanceToCore(x, z) - area.radius()) / (area.radius() * RIM_HALF);
                double rim = fromEdge >= 1 ? 0 : 1 - fromEdge * fromEdge * (3 - 2 * fromEdge);
                double alpha = Math.max(PEAK_ALPHA * fade, RIM_ALPHA * rim);
                pixels.setPixelRGBA(tx, ty, abgr((int) Math.round(255 * alpha)));
            }
        textureId = ResourceLocation.fromNamespaceAndPath(FrontierMap.MODID, "zone_hint/" + nextTexture++);
        mc.getTextureManager().register(textureId, texture);
        texture.upload();
        texture.setFilter(true, false);              // the wash is stretched: blur it rather than show its texels
    }

    /** NativeImage keeps pixels as ABGR; the colour stays the same everywhere, so filtering never darkens the edge. */
    private static int abgr(int alpha) {
        return alpha << 24 | INK_B << 16 | INK_G << 8 | INK_R;
    }

    /** Forgets the area and frees its texture. Client thread only. */
    public static void clear() {
        if (textureId != null) Minecraft.getInstance().getTextureManager().release(textureId);
        texture = null;
        textureId = null;
        shape = null;
        dimension = null;
    }

    /** Once a second: walking into the area clears it (being in it already when it was opened does not count). */
    static void tick(Minecraft mc) {
        if (shape == null || ++ticks < CHECK_TICKS) return;
        ticks = 0;
        if (MapScreen.showing(mc.screen) || !mc.level.dimension().location().equals(dimension)) return;
        boolean inside = shape.contains(mc.player.getX(), mc.player.getZ());
        if (inside && !wasInside) clear();
        else wasInside = inside;
    }

    /** The wash under everything else on the sheet; skipped when out of view. */
    static void draw(GuiGraphics g, MapCanvas canvas) {
        Minecraft mc = Minecraft.getInstance();
        if (textureId == null || mc.level == null || !mc.level.dimension().location().equals(dimension)) return;
        int x = canvas.x(washMinX), y = canvas.y(washMinZ), r = canvas.x(washMaxX), b = canvas.y(washMaxZ);
        if (r <= canvas.left || b <= canvas.top || x >= canvas.left + canvas.width || y >= canvas.top + canvas.height
                || r <= x || b <= y) return;
        MapCanvas.blend();
        float age = Math.min(1f, (System.currentTimeMillis() - shownAt) / (float) PULSE_MS);
        float pulse = age >= 1f ? 1f : Math.min(1f, 0.35f + age * 2.6f) + 0.18f * Mth.sin(age * Mth.PI) ;
        g.setColor(1f, 1f, 1f, Math.min(1f, pulse));
        int w = texture.getPixels().getWidth(), h = texture.getPixels().getHeight();
        g.blit(textureId, x, y, r - x, b - y, 0, 0, w, h, w, h);
        g.setColor(1f, 1f, 1f, 1f);
    }
}
