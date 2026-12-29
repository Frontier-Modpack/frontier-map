package dev.carb.frontiermap.client;

import dev.carb.frontiermap.api.FrontierMapApi;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

/** The corner minimap and the place name under it, on as many lines as it needs; {@link #bottom()} tells HUD code how much room it takes. */
public final class Minimap {
    /** The view cone here, in GUI pixels: smaller than on the large map. */
    private static final int VIEW_CONE = 14;
    /** Townsfolk and players, a little smaller than on the large map. */
    private static final float PEOPLE_SCALE = 0.85f;

    /** The line under the minimap wrapped to its width, worked out again only when the text, width or language change. */
    private static final class Wrapped {
        private Component text;
        private int width;
        private String language;
        private List<FormattedCharSequence> lines = List.of();

        List<FormattedCharSequence> lines(Component next, int nextWidth) {
            String nextLanguage = Minecraft.getInstance().getLanguageManager().getSelected();
            if (next != text || nextWidth != width || !nextLanguage.equals(language)) {
                language = nextLanguage;
                text = next;
                width = nextWidth;
                lines = Minecraft.getInstance().font.split(next, nextWidth);
            }
            return lines;
        }
    }

    private static final Wrapped PLACE = new Wrapped(), LEARNED = new Wrapped();

    /** Whether the effect icons are now pushed down, so the matching Post pops exactly what its Pre pushed. */
    private static boolean effectsShifted;

    private Minimap() {}

    /** The minimap sits in the top right corner, where the vanilla effect icons are; they move to its left, on the same top line. */
    public static void shiftEffectsDown(RenderGuiLayerEvent.Pre event) {
        // Lowest priority and cancelled events included: Post is not sent when the layer is cancelled, so we
        // never push for those.
        if (event.isCanceled() || !VanillaGuiLayers.EFFECTS.equals(event.getName()) || !visible()) return;
        event.getGuiGraphics().pose().pushPose();
        event.getGuiGraphics().pose().translate(-(size() + 8), 0, 0);   // frame and 3 px margin from the screen edge, plus a gap; same height as the minimap
        effectsShifted = true;
    }

    public static void restoreEffects(RenderGuiLayerEvent.Post event) {
        if (!effectsShifted || !VanillaGuiLayers.EFFECTS.equals(event.getName())) return;
        effectsShifted = false;
        event.getGuiGraphics().pose().popPose();
    }

    static boolean visible() {
        Minecraft mc = Minecraft.getInstance();
        return MapSettings.minimapShown() && FrontierMapApi.hudVisible() && !mc.options.hideGui &&
                (mc.screen == null || mc.screen instanceof net.minecraft.client.gui.screens.ChatScreen) &&
                mc.player != null && mc.level != null && mc.level.dimension() == Level.OVERWORLD;
    }

    private static int size() {
        var window = Minecraft.getInstance().getWindow();
        return (int) Math.ceil(Math.max(128 / window.getGuiScale(), 0.25 * window.getGuiScaledHeight()));
    }

    public static int bottom() {
        if (!visible()) return 0;
        int size = size();
        float textScale = textScale();
        int lines = Math.max(1, Math.max(placeLines(size, textScale).size(), learnedLines(size, textScale).size()));
        return size + 8 + Math.round(lines * Minecraft.getInstance().font.lineHeight * textScale);
    }

    public static void render(RenderGuiEvent.Post event) {
        if (!visible() || MapClient.textures() == null) return;
        Minecraft mc = Minecraft.getInstance();
        var g = event.getGuiGraphics();
        int size = size(), left = mc.getWindow().getGuiScaledWidth() - size - 3, top = 3;
        var player = mc.player.position();
        // North remains up; the span starts at the pack's 256 blocks.
        double scale = size / (double) MapSettings.minimapSpan();
        MapCanvas canvas = new MapCanvas(left, top, size, size, player.x, player.z, scale);
        canvas.peopleScale = PEOPLE_SCALE;
        canvas.edgePlayers = true;
        MapClient.textures().update();
        g.enableScissor(left,top,left+size,top+size);
        canvas.terrain(g,MapClient.textures(),true);
        ZoneHint.draw(g,canvas);
        BuildingPainter.draw(g,canvas,false,Integer.MIN_VALUE,Integer.MIN_VALUE);
        canvas.overlays(g,Integer.MIN_VALUE,Integer.MIN_VALUE,false);
        PinPainter.draw(g,canvas,Integer.MIN_VALUE,Integer.MIN_VALUE,true);
        MapPeople.draw(g,canvas,Integer.MIN_VALUE,Integer.MIN_VALUE);
        canvas.player(g,mc.player,player.x,player.z,mc.player.getYRot(),VIEW_CONE);
        PingRings.draw(g,canvas,Integer.MIN_VALUE,Integer.MIN_VALUE,true);
        g.disableScissor();
        MapCanvas.frame(g,"minimap_frame",left-2,top-2,size+4,size+4,48,8);
        MapCanvas.compass(g,left-2,top-2,size+4,size+4,8);
        canvas.framedFaces(g);
        float textScale = textScale();
        // A name just learned by a player standing in its place fades in over the zone name, stays, and gives it back.
        float learned = LabelCues.announcement() == null ? 0f : LabelCues.announcementAlpha();
        g.pose().pushPose();
        g.pose().translate(left + size / 2, top + size + 4, 0);
        g.pose().scale(textScale, textScale, 1);
        drawLines(g, mc, placeLines(size, textScale), 1f - learned);
        if (learned > 0f) drawLines(g, mc, learnedLines(size, textScale), learned);
        g.pose().popPose();
        com.mojang.blaze3d.systems.RenderSystem.disableBlend();
    }

    private static void drawLines(net.minecraft.client.gui.GuiGraphics g, Minecraft mc, List<FormattedCharSequence> lines, float alpha) {
        int a = (int) (alpha * 255);
        if (a < 8) return;          // a text with a zero alpha is drawn opaque
        int colour = (a << 24) | 0xF0E6D0;
        for (int i = 0; i < lines.size(); i++) {
            FormattedCharSequence line = lines.get(i);
            g.drawString(mc.font, line, -mc.font.width(line) / 2, i * mc.font.lineHeight, colour, true);
        }
    }

    /** One real pixel less than the normal text, so the small letters stay sharp at every GUI scale. */
    private static float textScale() {
        double gui = Minecraft.getInstance().getWindow().getGuiScale();
        return (float) (Math.max(1, Math.round(gui) - 1) / gui);
    }

    private static List<FormattedCharSequence> placeLines(int size, float textScale) {
        return PLACE.lines(MapClient.placeLabel(), (int) (size / textScale));
    }

    /** The name just learned, if there is one to show. */
    private static List<FormattedCharSequence> learnedLines(int size, float textScale) {
        Component name = LabelCues.announcement();
        return name == null ? List.of() : LEARNED.lines(name, (int) (size / textScale));
    }
}
