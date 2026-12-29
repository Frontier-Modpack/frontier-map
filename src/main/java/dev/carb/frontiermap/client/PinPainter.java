package dev.carb.frontiermap.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.carb.frontiermap.api.MapIcon;
import dev.carb.frontiermap.net.PinBoard;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.network.chat.Component;
import org.joml.Matrix4f;

/**
 * Pinned places: the place's icon on paper inside a ring of the colour that player's pings have, from which another ring
 * leaves now and then, as from a ping that has not died out. Without an icon on this player's map, a dot like a ping's.
 */
final class PinPainter {
    /** Screen pixels from the middle of a pin to the outside of its ring, a little less on the minimap. */
    static final int RADIUS = 6;
    private static final int MINIMAP_RADIUS = 5;
    private static final float THICK = 1.25f, EDGE = 0.5f, DOT = 1.75f;
    private static final float RIPPLE = 6, MINIMAP_RIPPLE = 3;
    private static final long RIPPLE_MS = 2400;
    private static final int PAPER = LabelPainter.HALO & 0xFFFFFF;

    private PinPainter() {}

    /** Draws the pins on a canvas, inside the caller's scissor; the tooltip of the one under the pointer, or null. */
    static Component draw(GuiGraphics g, MapCanvas canvas, double mouseX, double mouseY, boolean minimap) {
        Component tip = null;
        int radius = minimap ? MINIMAP_RADIUS : RADIUS;
        float ripple = minimap ? MINIMAP_RIPPLE : RIPPLE;
        for (PinBoard.Pin pin : MapPins.shown()) {
            int x = canvas.x(pin.x() + 0.5), y = canvas.y(pin.z() + 0.5);
            float reach = radius + ripple, alpha = MapPins.alpha(pin);
            if (alpha <= 0 || x + reach < canvas.left || y + reach < canvas.top || x - reach > canvas.left + canvas.width
                    || y - reach > canvas.top + canvas.height) continue;
            int colour = PingRings.colourOf(Minecraft.getInstance(), pin.from());
            VertexConsumer buffer = g.bufferSource().getBuffer(RenderType.gui());
            Matrix4f pose = g.pose().last().pose();
            float f = Util.getMillis() % RIPPLE_MS / (float) RIPPLE_MS, r = radius + ripple * f;
            Rings.band(buffer, pose, x, y, r - THICK, r, colour, alpha * (1 - f) * 0.8f);
            Rings.band(buffer, pose, x, y, 0, radius - THICK, PAPER, alpha);
            MapIcon icon = MapPlace.iconOf(pin.place());
            ring(buffer, pose, x, y, radius, icon == null, colour, alpha);
            g.flush();
            if (icon != null) {
                MapCanvas.blend();
                g.setColor(1, 1, 1, alpha * icon.opacity());
                g.blit(icon.texture(), x - icon.anchorX(), y - icon.anchorY(), icon.width(), icon.height(), 0, 0,
                        icon.width(), icon.height(), icon.width(), icon.height());
                g.setColor(1, 1, 1, 1);
            }
            if (hits(canvas, pin, mouseX, mouseY)) tip = tooltip(pin);
        }
        return tip;
    }

    /** The ring itself, {@code radius} to its outside, with a dot in the middle when there is no icon to put there. */
    static void ring(VertexConsumer buffer, Matrix4f pose, float x, float y, float radius, boolean dot, int colour, float alpha) {
        Rings.band(buffer, pose, x, y, radius - THICK - EDGE, radius + EDGE, Rings.DARK, alpha);
        Rings.band(buffer, pose, x, y, radius - THICK, radius, colour, alpha);
        if (!dot) return;
        Rings.band(buffer, pose, x, y, 0, DOT + EDGE, Rings.DARK, alpha);
        Rings.band(buffer, pose, x, y, 0, DOT, colour, alpha);
    }

    /** The place's name, if this player knows it, and who pinned it. */
    private static Component tooltip(PinBoard.Pin pin) {
        Component name = MapPlace.nameOf(pin.place()), by = Component.translatable("screen.frontier_map.pinned_by", pin.name());
        return name == null ? by : Component.empty().append(name).append("\n").append(by);
    }

    static boolean hits(MapCanvas canvas, PinBoard.Pin pin, double mouseX, double mouseY) {
        return Math.hypot(mouseX - canvas.x(pin.x() + 0.5), mouseY - canvas.y(pin.z() + 0.5)) <= RADIUS;
    }

    /** Whether a pin stands on this pixel of the canvas: the name of a place centred there moves beside it. */
    static boolean covers(MapCanvas canvas, int x, int y) {
        for (PinBoard.Pin pin : MapPins.shown())
            if (hits(canvas, pin, x, y)) return true;
        return false;
    }

    /** Keeps the place names off the pins. */
    static void occupy(MapCanvas canvas, Boxes boxes) {
        for (PinBoard.Pin pin : MapPins.shown()) {
            int x = canvas.x(pin.x() + 0.5), y = canvas.y(pin.z() + 0.5);
            boxes.add(x - RADIUS, y - RADIUS, x + RADIUS, y + RADIUS);
        }
    }
}
