package dev.carb.frontiermap.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;

/** Flat rings drawn as plain colour, for pings and pinned places: no texture, the same thickness at every zoom. */
final class Rings {
    /** The dark edge of rings, as around the faces. */
    static final int DARK = 0x2B1A10;
    private static final int SEGMENTS = 40;
    private static final float[] COS = new float[SEGMENTS + 1], SIN = new float[SEGMENTS + 1];
    static {
        for (int i = 0; i <= SEGMENTS; i++) {
            double a = Math.PI * 2 * i / SEGMENTS;
            COS[i] = (float) Math.cos(a);
            SIN[i] = (float) Math.sin(a);
        }
    }

    private Rings() {}

    /** A flat ring between two radii, as quads wound like {@link GuiGraphics#fill}. */
    static void band(VertexConsumer buffer, Matrix4f pose, float x, float y, float inner, float outer, int rgb, float alpha) {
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
