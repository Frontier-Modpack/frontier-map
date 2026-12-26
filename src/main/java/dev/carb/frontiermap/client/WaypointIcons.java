package dev.carb.frontiermap.client;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlConst;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.slf4j.Logger;

import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * The items chosen as waypoint icons. Item models cannot fade (cut-out blocks draw without blending), so each one is drawn
 * once into a cell of a small transparent sheet, before the frame starts, and from then on is a single textured quad that
 * takes any alpha. The sheet holds premultiplied colour, which keeps its edges clean when it is scaled down.
 */
public final class WaypointIcons implements ResourceManagerReloadListener {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int CELL = 32, GRID = 16, SHEET = CELL * GRID, BAKED_PER_FRAME = 6, UNDRAWABLE = -1;
    /** The icon's dark outline and the colour pip, as shares of the icon's size. */
    private static final float OUTLINE = 0.09f, PIP = 0.42f, PIP_EDGE = 0.1f;

    private static final Map<String, ItemStack> stacks = new HashMap<>();
    private static final Map<String, Integer> cells = new HashMap<>();
    private static final Set<String> waiting = new LinkedHashSet<>();
    private static TextureTarget sheet;
    private static int nextCell;

    /** The item of a saved id, or empty when the id is unset, malformed or no longer in the game. */
    static ItemStack stack(String id) {
        if (id == null) return ItemStack.EMPTY;
        return stacks.computeIfAbsent(id, WaypointIcons::resolve);
    }

    private static ItemStack resolve(String id) {
        ResourceLocation location = ResourceLocation.tryParse(id);
        if (location == null) return ItemStack.EMPTY;
        return BuiltInRegistries.ITEM.getOptional(location).filter(item -> item != Items.AIR)
                .map(ItemStack::new).orElse(ItemStack.EMPTY);
    }

    static boolean has(String id) { return !stack(id).isEmpty(); }

    /**
     * Draws the icon centred on the point, with a dark outline and a pip of the waypoint's colour. False while it is not
     * ready or cannot be drawn: the caller then draws the coloured sign.
     */
    static boolean draw(GuiGraphics g, String id, float centerX, float centerY, float size, int colour, float alpha) {
        if (!has(id)) return false;
        Integer cell = cells.get(id);
        if (cell == null) {
            waiting.add(id);
            return false;
        }
        if (cell == UNDRAWABLE || sheet == null) return false;
        g.flush();
        g.setColor(1, 1, 1, 1);
        RenderSystem.enableBlend();
        RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        Matrix4f pose = g.pose().last().pose();
        float half = size / 2, edge = Math.max(0.5f, size * OUTLINE);
        float u0 = (cell % GRID) / (float) GRID, u1 = u0 + 1f / GRID;
        float vBottom = (cell / GRID) / (float) GRID, vTop = vBottom + 1f / GRID;     // a framebuffer is stored bottom-up

        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderTexture(0, sheet.getColorTextureId());
        BufferBuilder icon = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        float edgeR = (colour >> 16 & 255) / 255f * alpha, edgeG = (colour >> 8 & 255) / 255f * alpha, edgeB = (colour & 255) / 255f * alpha;
        for (int i = 0; i < 4; i++) {
            float dx = i == 0 ? -edge : i == 1 ? edge : 0, dy = i == 2 ? -edge : i == 3 ? edge : 0;
            textured(icon, pose, centerX + dx - half, centerY + dy - half, size, u0, u1, vTop, vBottom, edgeR, edgeG, edgeB, alpha);
        }
        textured(icon, pose, centerX - half, centerY - half, size, u0, u1, vTop, vBottom, alpha, alpha, alpha, alpha);
        BufferUploader.drawWithShader(icon.buildOrThrow());

        float pip = Math.max(3, size * PIP), rim = Math.max(0.75f, size * PIP_EDGE);
        float right = centerX + half + rim, bottom = centerY + half + rim;
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferBuilder mark = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        flat(mark, pose, right - pip, bottom - pip, right, bottom, edgeR, edgeG, edgeB, alpha);
        BufferUploader.drawWithShader(mark.buildOrThrow());
        RenderSystem.defaultBlendFunc();
        return true;
    }

    private static void textured(BufferBuilder out, Matrix4f pose, float x, float y, float size, float u0, float u1,
                                 float v0, float v1, float r, float g, float b, float a) {
        out.addVertex(pose, x, y + size, 0).setUv(u0, v1).setColor(r, g, b, a);
        out.addVertex(pose, x + size, y + size, 0).setUv(u1, v1).setColor(r, g, b, a);
        out.addVertex(pose, x + size, y, 0).setUv(u1, v0).setColor(r, g, b, a);
        out.addVertex(pose, x, y, 0).setUv(u0, v0).setColor(r, g, b, a);
    }

    private static void flat(BufferBuilder out, Matrix4f pose, float x0, float y0, float x1, float y1,
                             float r, float g, float b, float a) {
        out.addVertex(pose, x0, y1, 0).setColor(r, g, b, a);
        out.addVertex(pose, x1, y1, 0).setColor(r, g, b, a);
        out.addVertex(pose, x1, y0, 0).setColor(r, g, b, a);
        out.addVertex(pose, x0, y0, 0).setColor(r, g, b, a);
    }

    /** Before the frame, with nothing else drawing: the few icons asked for since the last one. */
    public static void onFrame(RenderFrameEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        if (waiting.isEmpty() || mc.getOverlay() != null) return;
        if (sheet == null) {
            sheet = new TextureTarget(SHEET, SHEET, true, Minecraft.ON_OSX);
            sheet.setFilterMode(GlConst.GL_LINEAR);
            sheet.setClearColor(0, 0, 0, 0);
            sheet.clear(Minecraft.ON_OSX);
        }
        RenderSystem.backupProjectionMatrix();
        RenderSystem.setProjectionMatrix(new Matrix4f().setOrtho(0, 16, 16, 0, 1000, 21000), VertexSorting.ORTHOGRAPHIC_Z);
        Matrix4fStack view = RenderSystem.getModelViewStack();
        view.pushMatrix();
        view.translation(0, 0, -11000);
        RenderSystem.applyModelViewMatrix();
        FogRenderer.setupNoFog();
        Lighting.setupFor3DItems();
        RenderSystem.enableDepthTest();
        RenderSystem.setShaderColor(1, 1, 1, 1);
        sheet.bindWrite(false);
        try {
            GuiGraphics g = new GuiGraphics(mc, mc.renderBuffers().bufferSource());
            Iterator<String> next = waiting.iterator();
            for (int done = 0; done < BAKED_PER_FRAME && next.hasNext(); done++) {
                String id = next.next();
                next.remove();
                bake(g, id);
            }
        } finally {
            view.popMatrix();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.restoreProjectionMatrix();
            mc.getMainRenderTarget().bindWrite(true);
        }
    }

    private static void bake(GuiGraphics g, String id) {
        if (nextCell == GRID * GRID) {     // only old, replaced icons can fill it: start again, the ones in use come back
            sheet.clear(Minecraft.ON_OSX);
            sheet.bindWrite(false);
            cells.clear();
            nextCell = 0;
        }
        int cell = nextCell;
        RenderSystem.viewport(cell % GRID * CELL, cell / GRID * CELL, CELL, CELL);
        try {
            g.renderItem(stack(id), 0, 0);
            g.flush();
            cells.put(id, cell);
            nextCell++;
        } catch (RuntimeException e) {     // a broken item model loses its icon, never the game
            LOGGER.warn("Frontier Map: could not draw the icon {}", id, e);
            cells.put(id, UNDRAWABLE);
        }
    }

    /** Leaving the world: the sheet is rebuilt on demand. */
    static void clear() {
        stacks.clear();
        cells.clear();
        waiting.clear();
        nextCell = 0;
        if (sheet != null) sheet.destroyBuffers();
        sheet = null;
    }

    /** New resource packs can change every model. */
    @Override
    public void onResourceManagerReload(ResourceManager manager) { clear(); }
}
