package dev.carb.frontiermap.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.carb.frontiermap.api.FrontierMapApi;
import dev.carb.frontiermap.net.MapPings;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Pings from any player: three thin rings that widen and fade where someone double clicked the large map, each player in
 * a colour of their own. A ping out of sight sits, smaller, on the edge of the map towards its spot. They are drawn in
 * screen pixels, so they keep their size at every zoom, and need no texture. Client thread only.
 */
public final class PingRings {
    private static final int MAX = 16;
    private static final long LIFE = 3000;
    private static final long RING_LIFE = 2200;
    private static final long RING_GAP = 400;
    private static final int RINGS = 3;
    /** Several pings at once ring only once. */
    private static final long SOUND_GAP = 600;
    /** A little more than the server's pace, so a ping never travels just to be dropped. */
    private static final long SEND_GAP = MapPings.COOLDOWN_MS + 100;
    /** One colour per player online, readable on the survey paper; the first is the view cone's red. */
    private static final int[] COLOURS = {0xB5301E, 0x2466B8, 0x2E8B3D, 0x7B3FA0, 0xD9791A, 0x14898C, 0xC23B86, 0x5A6B1E};
    private static final int DARK = 0x2B1A10;     // the face's outline
    private static final float THICK = 1.5f, EDGE = 0.75f, DOT = 1.75f;
    private static final float LARGE_RADIUS = 22, MINIMAP_RADIUS = 12, EDGE_RADIUS = 7;
    /** Space kept between a ring on the map's edge and the frame. */
    private static final float EDGE_INSET = EDGE_RADIUS + 2;
    private static final float HOVER = 8;
    private static final int SEGMENTS = 40;
    private static final float[] COS = new float[SEGMENTS + 1], SIN = new float[SEGMENTS + 1];
    static {
        for (int i = 0; i <= SEGMENTS; i++) {
            double a = Math.PI * 2 * i / SEGMENTS;
            COS[i] = (float) Math.cos(a);
            SIN[i] = (float) Math.sin(a);
        }
    }

    private record Ping(int x, int z, String name, int rgb, long born) {}

    private static final List<Ping> active = new ArrayList<>();
    private static long lastSound = Long.MIN_VALUE / 2;
    private static long lastSent = Long.MIN_VALUE / 2;

    private PingRings() {}

    /** From the server: a ping to show. Dropped while the map is off or hidden, or away from the Overworld. */
    public static void receive(MapPings.Shown shown) {
        Minecraft mc = Minecraft.getInstance();
        if (!FrontierMapApi.hudVisible() || mc.level == null || mc.level.dimension() != Level.OVERWORLD) return;
        long now = Util.getMillis();
        prune(now);
        if (active.size() >= MAX) active.remove(0);
        active.add(new Ping(shown.x(), shown.z(), shown.name(), colourOf(mc, shown.from()), now));
        if (now - lastSound >= SOUND_GAP) {
            lastSound = now;
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_BELL.value(), 1.6f, 0.3f));
        }
    }

    /**
     * The sender's place among the players online, in the same order on every client: different players get different
     * colours (a hash of the id could give two players the same one), and all see the same colour for each.
     */
    private static int colourOf(Minecraft mc, UUID from) {
        ClientPacketListener connection = mc.getConnection();
        if (connection == null) return COLOURS[0];
        int place = 0;
        for (var player : connection.getOnlinePlayers())
            if (player.getProfile().getId().compareTo(from) < 0) place++;
        return COLOURS[place % COLOURS.length];
    }

    /**
     * Asks the server to ping this block. Without the mod on the server nothing happens: rings shown only here would
     * make the player believe the others see them.
     */
    static void send(int x, int z) {
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        long now = Util.getMillis();
        if (connection == null || !connection.hasChannel(MapPings.Ping.TYPE) || now - lastSent < SEND_GAP) return;
        lastSent = now;
        PacketDistributor.sendToServer(new MapPings.Ping(x, z));
    }

    static void clear() {
        if (!active.isEmpty()) active.clear();
    }

    private static void prune(long now) {
        active.removeIf(ping -> now - ping.born() >= LIFE);
    }

    /**
     * Draws the live pings on a canvas, inside the caller's scissor. On both maps a ping out of sight sits, smaller,
     * on the inner edge towards its spot. Returns the name of the player whose ping is under the pointer, or null.
     */
    static Component draw(GuiGraphics g, MapCanvas canvas, double mouseX, double mouseY, boolean minimap) {
        if (active.isEmpty()) return null;
        long now = Util.getMillis();
        prune(now);
        if (active.isEmpty() || !FrontierMapApi.hudVisible()) return null;
        VertexConsumer buffer = g.bufferSource().getBuffer(RenderType.gui());
        Matrix4f pose = g.pose().last().pose();
        float midX = canvas.left + canvas.width / 2f, midY = canvas.top + canvas.height / 2f;
        Component tip = null;
        for (Ping ping : active) {
            float x = (float) (midX + (ping.x() + 0.5 - canvas.centerX) * canvas.scale);
            float y = (float) (midY + (ping.z() + 0.5 - canvas.centerZ) * canvas.scale);
            float radius = minimap ? MINIMAP_RADIUS : LARGE_RADIUS;
            float dx = x - midX, dy = y - midY;
            float halfW = canvas.width / 2f - EDGE_INSET, halfH = canvas.height / 2f - EDGE_INSET;
            if (Math.abs(dx) > halfW || Math.abs(dy) > halfH) {
                float k = Math.min(dx == 0 ? Float.MAX_VALUE : halfW / Math.abs(dx),
                        dy == 0 ? Float.MAX_VALUE : halfH / Math.abs(dy));
                x = midX + dx * k;
                y = midY + dy * k;
                radius = EDGE_RADIUS;
            }
            rings(buffer, pose, x, y, radius, ping.rgb(), now - ping.born());
            if (!minimap && Math.hypot(mouseX - x, mouseY - y) <= HOVER) tip = Component.literal(ping.name());
        }
        g.flush();
        return tip;
    }

    /** Three staggered rings that grow fast, then slow, and fade; a dot marks the spot for the whole ping. */
    private static void rings(VertexConsumer buffer, Matrix4f pose, float x, float y, float radius, int rgb, long age) {
        for (int i = 0; i < RINGS; i++) {
            long t = age - i * RING_GAP;
            if (t < 0 || t >= RING_LIFE) continue;
            float f = t / (float) RING_LIFE;
            float grow = 1 - (1 - f) * (1 - f) * (1 - f);
            float r = 2 + (radius - 2) * grow;
            float alpha = 1 - f;
            band(buffer, pose, x, y, r - EDGE, r + THICK + EDGE, DARK, alpha * 0.55f);
            band(buffer, pose, x, y, r, r + THICK, rgb, alpha);
        }
        float dot = 1 - age / (float) LIFE;
        band(buffer, pose, x, y, 0, DOT + EDGE, DARK, dot * 0.55f);
        band(buffer, pose, x, y, 0, DOT, rgb, dot);
    }

    /** A flat ring between two radii, as quads wound like {@link GuiGraphics#fill}. */
    private static void band(VertexConsumer buffer, Matrix4f pose, float x, float y, float inner, float outer,
                             int rgb, float alpha) {
        int a = Mth.clamp(Math.round(alpha * 255), 0, 255);
        if (a == 0) return;
        int argb = a << 24 | rgb;
        inner = Math.max(0, inner);
        for (int i = 0; i < SEGMENTS; i++) {
            buffer.addVertex(pose, x + COS[i] * inner, y + SIN[i] * inner, 0).setColor(argb);
            buffer.addVertex(pose, x + COS[i + 1] * inner, y + SIN[i + 1] * inner, 0).setColor(argb);
            buffer.addVertex(pose, x + COS[i + 1] * outer, y + SIN[i + 1] * outer, 0).setColor(argb);
            buffer.addVertex(pose, x + COS[i] * outer, y + SIN[i] * outer, 0).setColor(argb);
        }
    }
}
