package dev.carb.frontiermap.client;

import com.mojang.math.Axis;
import dev.carb.frontiermap.label.LabelIndex;
import dev.carb.frontiermap.label.LabelKind;
import dev.carb.frontiermap.label.LabelShape;
import dev.carb.frontiermap.label.MapLabel;
import dev.carb.frontiermap.label.MapLabels;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The place names on the large map, set like print on a period map: ink of their kind with a paper halo, no plate.
 * Only names the player has found, only at the zoom levels of their kind, most important first, and
 * never over a name, a mark, a waypoint or a line already there. A point name sits beside its point (right and up first),
 * an area name in its area, a river name along the bends of its course: on the water when the river is wide, beside it
 * when narrow. Two names of the same kind keep a little apart, the more important one wins. Nothing is read from the
 * level and nothing is allocated per frame beyond the pose stack; the text is prepared once per language and label load.
 */
final class LabelPainter {
    /** Empty pixels kept around a name, and the least a name along a path may bend (chord over arc length). */
    private static final int PADDING = 2;
    private static final double STRAIGHT = 0.92;
    /** A river name follows the bends, so it accepts a curvier stretch, but not a hairpin. */
    private static final double CURVED = 0.7;
    /** A repeated river name needs this much room, in widths of the text, and never less than this many pixels. */
    private static final double REPEAT_WIDTHS = 4;
    private static final double REPEAT_MIN_PIXELS = 360;
    /** How far past the view a name's anchor may sit, in pixels: half the widest name. */
    private static final double ANCHOR_MARGIN = 160;
    /** Pixels between a point and the name beside it. */
    private static final int BESIDE_GAP = 3;
    /** An area name may be this much wider than its area on the screen and still sit in it. */
    private static final double AREA_OVERHANG = 1.3;
    /** Pixels kept free between two names of the same kind. */
    private static final int SAME_KIND_GAP = 10;
    /** A river name sits on the water when the river is at least this many text heights wide on the screen. */
    private static final double ON_WATER = 1.1;
    /** The names: ink of their kind with a thin paper halo, no plate behind. Marks and waypoints use INK. */
    static final int INK = 0xFF3A2A1A, HALO = 0xFFEFE2C4;

    /** Town and region names, centred on their spot, move this way when it is taken, in half-widths and heights of the name. */
    private static final double[][] NUDGES = {{0, -1}, {0, 1}, {1, 0}, {-1, 0}};
    /**
     * Where a name goes beside its point or small area, in the cartographer's order: right and up, right, left, below,
     * left and up, above. Each pair says which side of the symbol: -1 before it, 0 centred on it, 1 after it.
     */
    private static final int[][] BESIDE = {{1, -1}, {1, 0}, {-1, 0}, {0, 1}, {-1, -1}, {0, -1}};
    private static final Boxes BOXES = new Boxes();
    /** Only the names drawn this frame: the building icons stand aside for them ({@link #coversName}). */
    private static final Boxes NAMES = new Boxes();
    /** The rectangles of the place names drawn this frame («?» too), and in the same order the label of each ({@link #labelAt}). */
    private static final Boxes LABEL_BOXES = new Boxes();
    private static final List<MapLabel> LABEL_OF_BOX = new ArrayList<>();
    /** The names drawn this frame by kind, for the gap between two names of the same kind. */
    private static final Boxes[] BY_KIND = new Boxes[LabelKind.values().length];
    static { for (int i = 0; i < BY_KIND.length; i++) BY_KIND[i] = new Boxes(); }
    /** The names drawn this frame, trimmed and lower case: a waypoint with one of them goes without its name ({@link #drawsName}). */
    private static final java.util.Set<String> DRAWN_NAMES = new java.util.HashSet<>();
    private static final List<MapLabel> CANDIDATES = new ArrayList<>();
    private static final Comparator<MapLabel> BY_ORDER = Comparator.comparingInt(MapLabel::order);
    private static final Map<MapLabel, Prepared> PREPARED = new IdentityHashMap<>();
    private static Language preparedLanguage;
    private static int preparedGeneration = -1;
    /** Screen polyline of the path being laid out, and the point {@link #at} found last. */
    private static double[] sx = new double[64], sy = new double[64], arc = new double[64];
    private static double atX, atY;
    private static int pathSize;
    /** Letter by letter layout of a curved name: centre, angle and box of each letter. */
    private static double[] glyphX = new double[32], glyphY = new double[32], glyphAngle = new double[32];
    private static int[] glyphBox = new int[128];

    private LabelPainter() {}

    /**
     * A name ready to draw: one styled sequence for a level name, and the letters one by one for spaced capitals and
     * for a name that follows the bends of a river.
     */
    private record Prepared(FormattedCharSequence line, FormattedCharSequence[] glyphs, int[] advances, int tracking, int width) {}

    static void draw(GuiGraphics g, MapCanvas canvas) {
        NAMES.clear();
        DRAWN_NAMES.clear();
        LABEL_BOXES.clear();
        LABEL_OF_BOX.clear();
        BOXES.clear();
        for (Boxes b : BY_KIND) b.clear();
        canvas.occupy(BOXES);           // also when no name is drawn: the names beside the marks claim their room here
        LabelIndex index = MapLabels.index();
        if (!MapSettings.labelsShown() || index.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        refreshCache();
        double zoom = canvas.scale * mc.getWindow().getGuiScale();     // real pixels per block
        double margin = ANCHOR_MARGIN / canvas.scale;
        CANDIDATES.clear();
        index.collect(canvas.blockX(canvas.left) - margin, canvas.blockZ(canvas.top) - margin,
                canvas.blockX(canvas.left + canvas.width) + margin, canvas.blockZ(canvas.top + canvas.height) + margin, CANDIDATES);
        CANDIDATES.removeIf(label -> !label.showsAt(zoom) || !MapLabels.standing(label) || !MapLabels.seen(label)
                || !label.dimension().equals(mc.level.dimension().location()));
        if (CANDIDATES.isEmpty()) return;
        CANDIDATES.sort(BY_ORDER);
        MapCanvas.blend();
        for (MapLabel label : CANDIDATES) {
            if (!MapLabels.named(label)) {          // found, name not learned yet: a «?» where it is
                if (unknown == null) unknown = prepareUnknown(mc.font);
                unknownAt(g, canvas, label, unknown);
                continue;
            }
            Prepared text = PREPARED.get(label);
            if (text == null) PREPARED.put(label, text = prepare(mc.font, label));
            if (label.shape() instanceof LabelShape.Trail trail) drawAlong(g, canvas, label, trail, text);
            else drawAt(g, canvas, label, text);
        }
        g.flush();
    }

    private static void refreshCache() {
        Language language = Language.getInstance();
        if (language != preparedLanguage || MapLabels.generation() != preparedGeneration) {
            PREPARED.clear();
            unknown = null;
            preparedLanguage = language;
            preparedGeneration = MapLabels.generation();
        }
    }

    /** The «?» of a place found whose name the player has not learned, in the ink of its kind. */
    private static Prepared unknown;

    private static Prepared prepareUnknown(Font font) {
        FormattedCharSequence line = Component.literal("?").getVisualOrderText();
        return new Prepared(line, null, null, 0, font.width(line));
    }

    /**
     * The «?» on the place itself: on its point or in its area, nudged like a name when that is taken; on a line (a
     * river) at its middle point. It is never counted as a drawn name, so a waypoint called like the place keeps its own.
     */
    private static void unknownAt(GuiGraphics g, MapCanvas canvas, MapLabel label, Prepared mark) {
        LabelShape shape = label.shape();
        double x = shape.anchorX(), z = shape.anchorZ();
        if (shape instanceof LabelShape.Trail trail) {
            x = trail.xs()[trail.size() / 2];
            z = trail.zs()[trail.size() / 2];
        }
        int cx = canvas.x(x), cy = canvas.y(z);
        if (place(g, canvas, label, mark, cx, cy, 0, false)) return;
        double step = Minecraft.getInstance().font.lineHeight * label.kind().scale + PADDING;
        for (double[] nudge : NUDGES)
            if (place(g, canvas, label, mark, cx + (int) Math.round(nudge[0] * step), cy + (int) Math.round(nudge[1] * step), 0, false))
                return;
    }

    private static Prepared prepare(Font font, MapLabel label) {
        LabelKind kind = label.kind();
        Component text = label.text();
        FormattedCharSequence line = kind.capitals ? null : text.getVisualOrderText();
        boolean byLetter = kind.capitals || label.shape() instanceof LabelShape.Trail && kind == LabelKind.WATER;
        if (!byLetter) return new Prepared(line, null, null, 0, font.width(line));
        String shown = kind.capitals ? text.getString().toUpperCase(Locale.ROOT) : text.getString();
        int[] cps = shown.codePoints().toArray();
        FormattedCharSequence[] glyphs = new FormattedCharSequence[cps.length];
        int[] advances = new int[cps.length];
        int width = Math.max(0, cps.length - 1) * kind.tracking;
        for (int i = 0; i < cps.length; i++) {
            glyphs[i] = FormattedCharSequence.forward(new String(Character.toChars(cps[i])), Style.EMPTY);
            advances[i] = font.width(glyphs[i]);
            width += advances[i];
        }
        return new Prepared(line, glyphs, advances, kind.tracking, width);
    }

    /** A name on a point or a rectangle, level. */
    private static void drawAt(GuiGraphics g, MapCanvas canvas, MapLabel label, Prepared text) {
        LabelShape shape = label.shape();
        LabelKind kind = label.kind();
        int cx = canvas.x(shape.anchorX()), cy = canvas.y(shape.anchorZ());
        double halfW = text.width() * kind.scale / 2, halfH = Minecraft.getInstance().font.lineHeight * kind.scale / 2;
        boolean pinned = PinPainter.covers(canvas, cx, cy);
        if (!pinned && (kind == LabelKind.TOWN || kind == LabelKind.REGION)) {
            // Big names are centred on their place and only nudged a little when that is taken.
            if (place(g, canvas, label, text, cx, cy, 0)) return;
            for (double[] step : NUDGES)
                if (place(g, canvas, label, text, cx + (int) Math.round(step[0] * (halfW + PADDING)),
                        cy + (int) Math.round(step[1] * (2 * halfH + PADDING)), 0)) return;
            return;
        }
        int x0 = cx, y0 = cy, x1 = cx, y1 = cy;            // the symbol the name goes beside: a point, or a small area
        if (pinned) {                                      // whatever its kind, the name goes beside the pin
            x0 -= PinPainter.RADIUS; y0 -= PinPainter.RADIUS;
            x1 += PinPainter.RADIUS; y1 += PinPainter.RADIUS;
        } else if (shape instanceof LabelShape.Zone zone) {
            x0 = canvas.x(zone.west()); y0 = canvas.y(zone.north());
            x1 = canvas.x(zone.east()); y1 = canvas.y(zone.south());
            if (2 * halfW <= (x1 - x0) * AREA_OVERHANG) {  // fits its area: centred in it, or nowhere
                place(g, canvas, label, text, cx, cy, 0);
                return;
            }
        }
        for (int[] side : BESIDE) {
            int px = side[0] < 0 ? x0 - BESIDE_GAP - (int) Math.ceil(halfW) : side[0] > 0 ? x1 + BESIDE_GAP + (int) Math.ceil(halfW) : (x0 + x1) / 2;
            int py = side[1] < 0 ? y0 - (side[0] == 0 ? BESIDE_GAP : 0) - (int) Math.ceil(halfH)
                    : side[1] > 0 ? y1 + BESIDE_GAP + (int) Math.ceil(halfH) : (y0 + y1) / 2;
            if (place(g, canvas, label, text, px, py, 0)) return;
        }
    }

    /** A name along a path, repeated down its length when the map is wide enough, never upside down. */
    private static void drawAlong(GuiGraphics g, MapCanvas canvas, MapLabel label, LabelShape.Trail trail, Prepared text) {
        int n = trail.size();
        pathSize = n;
        if (sx.length < n) { sx = new double[n]; sy = new double[n]; arc = new double[n]; }
        for (int i = 0; i < n; i++) {
            sx[i] = canvas.left + canvas.width / 2.0 + (trail.xs()[i] - canvas.centerX) * canvas.scale;
            sy[i] = canvas.top + canvas.height / 2.0 + (trail.zs()[i] - canvas.centerZ) * canvas.scale;
            arc[i] = i == 0 ? 0 : arc[i - 1] + Math.hypot(sx[i] - sx[i - 1], sy[i] - sy[i - 1]);
        }
        boolean curved = text.glyphs() != null && label.kind() == LabelKind.WATER;
        double total = arc[n - 1];
        double width = text.width() * label.kind().scale;
        if (total < width / 1.3) return;                      // the line is shorter than its own name
        double gap = Math.max(width * REPEAT_WIDTHS, REPEAT_MIN_PIXELS);
        int copies = total <= width ? 1 : (int) ((total - width) / gap) + 1;
        double step = Math.max(width / 4, 6);
        double textHeight = Minecraft.getInstance().font.lineHeight * label.kind().scale;
        for (int k = 0; k < copies; k++) {
            double centre = total / 2 + (k - (copies - 1) / 2.0) * gap;
            if (!roughlyInView(canvas, centre, total)) continue;
            double bestScore = -1, bestStart = 0;
            for (double o = -gap / 3; o <= gap / 3 + 1e-6; o += step) {
                double start = Math.max(0, Math.min(Math.max(0, total - width), centre + o - width / 2));
                double length = Math.min(width, total);
                at(start);
                double x0 = atX, y0 = atY;
                at(start + length);
                double score = Math.hypot(atX - x0, atY - y0) / length;
                if (score > bestScore) { bestScore = score; bestStart = start; }
                if (copies == 1 && total <= width) break;
            }
            if (curved) {
                if (bestScore < CURVED) continue;
                // On the water when the river is wide enough on the screen, otherwise just above its bank.
                double across = trail.width() * canvas.scale;
                double lift = across >= textHeight * ON_WATER ? 0 : across / 2 + textHeight / 2 + 1;
                placeCurved(g, canvas, label, text, bestStart, Math.min(width, total), lift);
                continue;
            }
            if (bestScore < STRAIGHT && !(label.kind() == LabelKind.STREET && bestScore >= 0.8)) continue;
            double length = Math.min(width, total);
            at(bestStart);
            double x0 = atX, y0 = atY;
            at(bestStart + length);
            double mx = (x0 + atX) / 2, my = (y0 + atY) / 2;
            double angle = Math.atan2(atY - y0, atX - x0);
            if (angle > Math.PI / 2 || angle < -Math.PI / 2) angle += angle > 0 ? -Math.PI : Math.PI;   // never upside down
            if (mx < canvas.left || mx > canvas.left + canvas.width || my < canvas.top || my > canvas.top + canvas.height) continue;
            double lift = label.kind().lift * textHeight;
            place(g, canvas, label, text, (int) Math.round(mx + Math.sin(angle) * lift),
                    (int) Math.round(my - Math.cos(angle) * lift), (float) angle);
        }
    }

    /**
     * Lays the name letter by letter along the path from {@code start} for {@code length} pixels, each letter turned
     * to the line under it, {@code lift} pixels above the line; read left to right, never upside down. Draws it only
     * if no letter touches anything already on the map.
     */
    private static void placeCurved(GuiGraphics g, MapCanvas canvas, MapLabel label, Prepared text, double start, double length, double lift) {
        LabelKind kind = label.kind();
        Font font = Minecraft.getInstance().font;
        float scale = kind.scale;
        at(start);
        double firstX = atX;
        at(start + length);
        boolean backwards = atX < firstX;                    // the path runs right to left here: lay the letters from its far end
        int count = text.glyphs().length;
        if (glyphX.length < count) {
            glyphX = new double[count]; glyphY = new double[count]; glyphAngle = new double[count]; glyphBox = new int[count * 4];
        }
        double halfH = font.lineHeight * scale / 2;
        double cursor = 0;
        for (int i = 0; i < count; i++) {
            double advance = text.advances()[i] * scale;
            double along = cursor + advance / 2;
            double position = backwards ? start + length - along : start + along;
            at(Math.max(0, position - 1));
            double ax = atX, ay = atY;
            at(position + 1);
            double angle = Math.atan2(atY - ay, atX - ax);
            if (backwards) angle += Math.PI;
            at(position);
            double gx = atX + Math.sin(angle) * lift, gy = atY - Math.cos(angle) * lift;
            int reach = (int) Math.ceil(Math.max(advance / 2, halfH)) + 1;
            int bx0 = (int) gx - reach, by0 = (int) gy - reach, bx1 = (int) gx + reach, by1 = (int) gy + reach;
            if (bx1 < canvas.left || by1 < canvas.top || bx0 > canvas.left + canvas.width || by0 > canvas.top + canvas.height
                    || BOXES.hits(bx0, by0, bx1, by1)) return;
            glyphX[i] = gx; glyphY[i] = gy; glyphAngle[i] = angle;
            glyphBox[i * 4] = bx0; glyphBox[i * 4 + 1] = by0; glyphBox[i * 4 + 2] = bx1; glyphBox[i * 4 + 3] = by1;
            cursor += advance + text.tracking() * scale;
        }
        for (int i = 0; i < count; i++) {
            BOXES.add(glyphBox[i * 4], glyphBox[i * 4 + 1], glyphBox[i * 4 + 2], glyphBox[i * 4 + 3]);
            NAMES.add(glyphBox[i * 4], glyphBox[i * 4 + 1], glyphBox[i * 4 + 2], glyphBox[i * 4 + 3]);
            LABEL_BOXES.add(glyphBox[i * 4], glyphBox[i * 4 + 1], glyphBox[i * 4 + 2], glyphBox[i * 4 + 3]);
            LABEL_OF_BOX.add(label);
        }
        DRAWN_NAMES.add(label.text().getString().strip().toLowerCase(Locale.ROOT));
        var pose = g.pose();
        float progress = LabelCues.inkProgress(label);
        for (int i = 0; i < count; i++) {
            pose.pushPose();
            pose.translate(glyphX[i], glyphY[i], 0);
            pose.mulPose(Axis.ZP.rotation((float) glyphAngle[i]));
            pose.scale(scale, scale, 1);
            pose.translate(-text.advances()[i] / 2f, -font.lineHeight / 2f, 0);
            ink(g, font, text.glyphs()[i], 0, kind.colour, LabelCues.letterAlpha(progress, i, count));
            pose.popPose();
        }
    }

    /** Whether the stretch of the path around this arc position is anywhere near the view. */
    private static boolean roughlyInView(MapCanvas canvas, double position, double total) {
        at(Math.max(0, Math.min(total, position)));
        return atX > canvas.left - ANCHOR_MARGIN && atX < canvas.left + canvas.width + ANCHOR_MARGIN
                && atY > canvas.top - ANCHOR_MARGIN && atY < canvas.top + canvas.height + ANCHOR_MARGIN;
    }

    /** The point at this distance along the screen polyline, left in {@link #atX}, {@link #atY}. */
    private static void at(double distance) {
        int last = pathSize - 1;
        int lo = 0, hi = last;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (arc[mid] <= distance) lo = mid; else hi = mid;
        }
        double span = arc[hi] - arc[lo];
        double t = span <= 0 ? 0 : Math.max(0, Math.min(1, (distance - arc[lo]) / span));
        atX = sx[lo] + (sx[hi] - sx[lo]) * t;
        atY = sy[lo] + (sy[hi] - sy[lo]) * t;
    }

    /**
     * Draws the name centred on the pixel unless it leaves the view, touches something already drawn or comes too close
     * to a name of the same kind (names along a line keep their own spacing); says whether it did.
     */
    private static boolean place(GuiGraphics g, MapCanvas canvas, MapLabel label, Prepared text, int cx, int cy, float angle) {
        return place(g, canvas, label, text, cx, cy, angle, true);
    }

    /** {@code named}: false for the «?» of a place whose name is not known, which is not a drawn name. */
    private static boolean place(GuiGraphics g, MapCanvas canvas, MapLabel label, Prepared text, int cx, int cy, float angle,
                                 boolean named) {
        LabelKind kind = label.kind();
        Font font = Minecraft.getInstance().font;
        float scale = kind.scale;
        double halfW = text.width() * scale / 2, halfH = font.lineHeight * scale / 2;
        double cos = Math.abs(Math.cos(angle)), sin = Math.abs(Math.sin(angle));
        int ex = (int) Math.ceil(cos * halfW + sin * halfH) + PADDING, ey = (int) Math.ceil(sin * halfW + cos * halfH) + PADDING;
        int x0 = cx - ex, y0 = cy - ey, x1 = cx + ex, y1 = cy + ey;
        if (x1 < canvas.left || y1 < canvas.top || x0 > canvas.left + canvas.width || y0 > canvas.top + canvas.height) return false;
        if (BOXES.hits(x0, y0, x1, y1)) return false;
        Boxes sameKind = BY_KIND[kind.ordinal()];
        boolean spaced = !(label.shape() instanceof LabelShape.Trail);
        if (spaced && sameKind.hits(x0 - SAME_KIND_GAP, y0 - SAME_KIND_GAP, x1 + SAME_KIND_GAP, y1 + SAME_KIND_GAP)) return false;
        BOXES.add(x0, y0, x1, y1);
        NAMES.add(x0, y0, x1, y1);
        LABEL_BOXES.add(x0, y0, x1, y1);
        LABEL_OF_BOX.add(label);
        if (spaced) sameKind.add(x0, y0, x1, y1);
        if (named) DRAWN_NAMES.add(label.text().getString().strip().toLowerCase(Locale.ROOT));
        var pose = g.pose();
        pose.pushPose();
        pose.translate(cx, cy, 0);
        if (angle != 0) pose.mulPose(Axis.ZP.rotation(angle));
        pose.scale(scale, scale, 1);
        pose.translate(-text.width() / 2f, -font.lineHeight / 2f, 0);
        float progress = named ? LabelCues.inkProgress(label) : 1f;
        if (progress < 1f) writing(g, font, label, text, progress);
        else if (text.line() != null) ink(g, font, text.line(), 0, kind.colour);
        else {
            int x = 0;
            for (int i = 0; i < text.glyphs().length; i++) {
                ink(g, font, text.glyphs()[i], x, kind.colour);
                x += text.advances()[i] + text.tracking();
            }
        }
        pose.popPose();
        return true;
    }

    /** A name still being written in ink: its letters appear from left to right, each fading in (the pose is at its top left). */
    private static void writing(GuiGraphics g, Font font, MapLabel label, Prepared text, float progress) {
        LabelKind kind = label.kind();
        String shown = kind.capitals ? label.text().getString().toUpperCase(Locale.ROOT) : label.text().getString();
        int[] cps = shown.codePoints().toArray();
        int x = 0;
        for (int i = 0; i < cps.length; i++) {
            FormattedCharSequence glyph = FormattedCharSequence.forward(new String(Character.toChars(cps[i])), Style.EMPTY);
            ink(g, font, glyph, x, kind.colour, LabelCues.letterAlpha(progress, i, cps.length));
            x += font.width(glyph) + text.tracking();
        }
    }

    /**
     * Takes this screen rectangle for a name beside a mark or waypoint, drawn after the place names, if nothing is there
     * yet; says whether it is free.
     */
    static boolean claim(int x0, int y0, int x1, int y1) {
        if (BOXES.hits(x0, y0, x1, y1)) return false;
        BOXES.add(x0, y0, x1, y1);
        NAMES.add(x0, y0, x1, y1);
        return true;
    }

    /** The place name, or the «?» of a place, the last {@link #draw} put under this point, or null. */
    static MapLabel labelAt(double x, double y) {
        int box = LABEL_BOXES.at(x, y);
        return box < 0 ? null : LABEL_OF_BOX.get(box);
    }

    /** Whether a place name with this text (case and edge spaces aside) was drawn by the last {@link #draw}. */
    static boolean drawsName(String name) {
        return DRAWN_NAMES.contains(name.strip().toLowerCase(Locale.ROOT));
    }

    /** Whether this screen rectangle touches a name drawn by the last {@link #draw} (the large map's, this frame). */
    static boolean coversName(int x0, int y0, int x1, int y1) {
        return NAMES.hits(x0, y0, x1, y1);
    }

    /** Ink with a paper halo, so a name reads over forest, roofs and water alike like print on a map. */
    private static void ink(GuiGraphics g, Font font, FormattedCharSequence text, int x, int colour) {
        font.drawInBatch8xOutline(text, x, 0, colour, HALO, g.pose().last().pose(), g.bufferSource(),
                LightTexture.FULL_BRIGHT);
    }

    /** The same, at this opacity (the ink animation); too faint to see is not drawn, as a zero alpha would read as opaque. */
    private static void ink(GuiGraphics g, Font font, FormattedCharSequence text, int x, int colour, float alpha) {
        if (alpha >= 1f) {
            ink(g, font, text, x, colour);
            return;
        }
        int a = (int) (alpha * 255);
        if (a < 8) return;
        font.drawInBatch8xOutline(text, x, 0, (a << 24) | (colour & 0xFFFFFF), (a << 24) | (HALO & 0xFFFFFF),
                g.pose().last().pose(), g.bufferSource(), LightTexture.FULL_BRIGHT);
    }
}
