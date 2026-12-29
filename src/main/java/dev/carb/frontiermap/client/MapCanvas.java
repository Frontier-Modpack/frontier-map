package dev.carb.frontiermap.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.math.Axis;
import dev.carb.frontiermap.api.*;
import dev.carb.frontiermap.store.Waypoint;
import dev.carb.frontiermap.tile.MapTile;
import dev.carb.frontiermap.tile.TileKey;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

import java.util.*;

/** Cached terrain and overlays shared by both map views. No level queries during drawing. */
final class MapCanvas {
    private static final int PAPER_SIZE = 128;
    private static final int BADGE = 4;
    private static final int WAYPOINT = 6;
    /** A waypoint showing an item: the size of a face, like every other sign on the map. */
    private static final int WAYPOINT_ITEM = 6;
    private static final ResourceLocation WAYPOINT_ICON = art("icon/waypoint");
    private static final int FACE = 6;
    /** An animal's sign: 8 px of picture and its 1 px outline, drawn 1:1 (the textures are made for this size). */
    static final int CREATURE = 10;
    private static final int VIEW_CONE = 24;
    /** Compass plates: 10 GUI pixels drawn from a 40-pixel texture with linear filtering (see the .png.mcmeta). */
    private static final int COMPASS_PLATE = 10, COMPASS_TEXTURE = 40;
    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();
    private static boolean layerFailed;
    private static final List<MapMark> marks = new ArrayList<>();
    /** The marks that players can pin, by id. */
    private static final Map<String, MapMark> places = new HashMap<>();
    /** Pixels around a small icon that still count as a click on it. */
    private static final int CLICK_SLACK = 2;
    private static final List<MapArea> areas = new ArrayList<>();
    private static final List<MapPolyline> lines = new ArrayList<>();
    final int left, top, width, height;
    final double centerX, centerZ, scale;

    MapCanvas(int left, int top, int width, int height, double centerX, double centerZ, double scale) {
        this.left = left; this.top = top; this.width = width; this.height = height;
        this.centerX = centerX; this.centerZ = centerZ; this.scale = scale;
    }

    static ResourceLocation art(String name) {
        return ResourceLocation.fromNamespaceAndPath("frontier_map", "textures/gui/" + name + ".png");
    }

    static void collect() {
        Map<String, MapMark> found = collect(FrontierMapApi.markLayers(), marks, Comparator.comparingInt(MapMark::order));
        places.clear();
        found.forEach((id, mark) -> { if (mark.place()) places.put(id, mark); });
        collect(FrontierMapApi.areaLayers(), areas, null);
        collect(FrontierMapApi.lineLayers(), lines, null);
    }

    static Map<String, MapMark> places() { return places; }

    static void clear() { marks.clear(); places.clear(); areas.clear(); lines.clear(); }

    private static <T> Map<String, T> collect(List<MapLayer<T>> layers, List<T> target, Comparator<T> order) {
        Map<String, T> out = new LinkedHashMap<>();
        for (MapLayer<T> layer : layers) {
            try {
                layer.collect(Minecraft.getInstance(), out);
            } catch (RuntimeException e) {     // a broken layer loses its marks, never the game
                if (!layerFailed) LOGGER.warn("Frontier Map: a layer failed", e);
                layerFailed = true;
            }
        }
        List<T> next = new ArrayList<>(out.values());
        if (order != null) next.sort(order);
        if (!target.equals(next)) {
            target.clear();
            target.addAll(next);
        }
        return out;
    }

    int x(double block) { return Mth.floor(left + width / 2.0 + (block - centerX) * scale); }
    int y(double block) { return Mth.floor(top + height / 2.0 + (block - centerZ) * scale); }
    double screenX(double block) { return left + width / 2.0 + (block - centerX) * scale; }
    double screenY(double block) { return top + height / 2.0 + (block - centerZ) * scale; }
    double blockX(double x) { return centerX + (x - left - width / 2.0) / scale; }
    double blockZ(double y) { return centerZ + (y - top - height / 2.0) / scale; }

    void terrain(GuiGraphics g, TileTextures textures, boolean detail) {
        blend();
        // The sheet moves with the land; the caller's scissor trims it.
        int startX = left - Mth.positiveModulo(Mth.floor((centerX * scale) - width / 2.0), PAPER_SIZE);
        int startY = top - Mth.positiveModulo(Mth.floor((centerZ * scale) - height / 2.0), PAPER_SIZE);
        for (int y = startY; y < top + height; y += PAPER_SIZE)
            for (int x = startX; x < left + width; x += PAPER_SIZE)
                g.blit(art("paper"), x, y, 0, 0, PAPER_SIZE, PAPER_SIZE, PAPER_SIZE, PAPER_SIZE);
        int minX = TileTextures.tileOf(blockX(left)), maxX = TileTextures.tileOf(blockX(left + width));
        int minZ = TileTextures.tileOf(blockZ(top)), maxZ = TileTextures.tileOf(blockZ(top + height));
        detail &= (maxX - minX + 1) * (maxZ - minZ + 1) <= TileTextures.MAX_DETAIL;
        var pose = g.pose();
        pose.pushPose();
        pose.translate(left + width / 2.0, top + height / 2.0, 0);
        pose.scale((float) scale, (float) scale, 1);
        pose.translate(-centerX, -centerZ, 0);
        for (int tz = minZ; tz <= maxZ; tz++) for (int tx = minX; tx <= maxX; tx++) {
            long key = TileKey.of(tx, tz);
            ResourceLocation far = textures.get(key, false), near = detail ? textures.get(key, true) : null;
            ResourceLocation id = near != null ? near : far;
            int pixels = near != null ? MapTile.SIZE : MapTile.OVERVIEW_SIZE;
            if (id != null) g.blit(id, tx << TileKey.BLOCK_SHIFT, tz << TileKey.BLOCK_SHIFT,
                    MapTile.SIZE, MapTile.SIZE, 0, 0, pixels, pixels, pixels, pixels);
        }
        pose.popPose();
    }

    /** How big townsfolk and players are drawn: the minimap takes them a little smaller. */
    float peopleScale = 1f;
    /** On the minimap: a player out of the view sits astride its frame, towards where they are ({@link #framedFaces}). */
    boolean edgePlayers;
    /** The faces that touch the frame, kept while the view is drawn and laid over the frame afterwards. */
    private final List<FramedFace> framed = new ArrayList<>();
    private record FramedFace(PlayerSkin skin, double x, double y) {}

    /** The place names, between the terrain and everything else. Large map only: the minimap carries no writing. */
    void labels(GuiGraphics g) { LabelPainter.draw(g, this); }

    /** Adds the screen rectangles of the marks and waypoints, so a name never covers them. */
    void occupy(Boxes boxes) {
        for (MapMark m : marks) {
            MapIcon icon = m.icon();
            int x = x(m.x() + 0.5) - icon.anchorX(), y = y(m.z() + 0.5) - icon.anchorY();
            boxes.add(x, y, x + icon.width(), y + icon.height());
        }
        for (Waypoint w : waypointList()) {
            int size = waypointSize(w), x = x(w.x() + 0.5) - size / 2, y = y(w.z() + 0.5) - size / 2;
            boxes.add(x, y, x + size, y + size);
        }
        PinPainter.occupy(this, boxes);
        // Lines are obstacles too, so a name does not sit on a railway or a trail.
        for (MapPolyline line : lines) {
            int half = Math.max(1, Mth.ceil(line.width() / 2));
            for (int i = 1; i < line.points().size(); i++) {
                var a = line.points().get(i - 1); var b = line.points().get(i);
                occupySegment(boxes, a.x(), a.z(), b.x(), b.z(), half);
            }
        }
        for (int i = 0; i + 3 < tracks.length; i += 4)
            occupySegment(boxes, tracks[i], tracks[i + 1], tracks[i + 2], tracks[i + 3], TRACK_HALF);
    }

    /** Create's tracks in block coordinates, four numbers a segment (set by the large map when Create is there). */
    double[] tracks = new double[0];
    /** Half the thickness kept free around a track, and the longest piece of a line one box stands for, in pixels. */
    private static final int TRACK_HALF = 2, PIECE = 16;

    /** A line segment as a few small boxes along it, only the part in view: a diagonal does not block its whole rectangle. */
    private void occupySegment(Boxes boxes, double ax, double az, double bx, double bz, int half) {
        double sx = x(ax), sy = y(az), ex = x(bx), ey = y(bz);
        if (Math.max(sx, ex) < left || Math.min(sx, ex) > left + width || Math.max(sy, ey) < top || Math.min(sy, ey) > top + height)
            return;
        int pieces = Math.max(1, (int) Math.ceil(Math.hypot(ex - sx, ey - sy) / PIECE));
        for (int k = 0; k < pieces; k++) {
            double x0 = sx + (ex - sx) * k / pieces, y0 = sy + (ey - sy) * k / pieces;
            double x1 = sx + (ex - sx) * (k + 1) / pieces, y1 = sy + (ey - sy) * (k + 1) / pieces;
            if (Math.max(x0, x1) < left || Math.min(x0, x1) > left + width || Math.max(y0, y1) < top || Math.min(y0, y1) > top + height)
                continue;
            boxes.add((int) Math.min(x0, x1) - half, (int) Math.min(y0, y1) - half,
                    (int) Math.ceil(Math.max(x0, x1)) + half, (int) Math.ceil(Math.max(y0, y1)) + half);
        }
    }

    static void blend() {
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
    }

    /** One throb a second: from {@link #PULSE_LOW} to full and back, never gone. */
    private static final float PULSE_LOW = 0.35f;
    private static final long PULSE_MS = 1000;

    private static float pulse() {
        double phase = (System.currentTimeMillis() % PULSE_MS) / (double) PULSE_MS;
        return PULSE_LOW + (1 - PULSE_LOW) * (float) (0.5 + 0.5 * Math.cos(phase * Math.PI * 2));
    }

    private static int fade(int argb, float factor) {
        int alpha = Math.round((argb >>> 24) * Mth.clamp(factor, 0, 1));
        return alpha << 24 | (argb & 0xFFFFFF);
    }

    /**
     * The ellipse inside the screen rectangle, one row of pixels at a time, with a pixel of outline at both ends of
     * each row and on the top and bottom rows; rows outside the view are skipped. True if the pointer is inside.
     */
    private boolean ellipse(GuiGraphics g, int x, int y, int r, int b, int fill, int stroke, int mouseX, int mouseY) {
        double cx = (x + r) / 2.0, cy = (y + b) / 2.0, rx = (r - x) / 2.0, ry = (b - y) / 2.0;
        if (rx < 1 || ry < 1) { g.fill(x, y, Math.max(r, x + 1), Math.max(b, y + 1), stroke); return false; }
        boolean inside = false;
        int previous = -1;
        for (int row = Math.max(y, top); row < Math.min(b, top + height); row++) {
            double dy = (row + 0.5 - cy) / ry;
            int half = (int) Math.round(rx * Math.sqrt(Math.max(0, 1 - dy * dy)));
            int from = (int) Math.round(cx) - half, to = (int) Math.round(cx) + half;
            if (to <= from) continue;
            g.fill(from, row, to, row + 1, fill);
            // the outline: the row's ends, widened where the curve runs flat so it stays closed
            int step = previous < 0 ? 1 : Math.max(1, Math.abs(half - previous));
            if (row == y || row == b - 1) g.fill(from, row, to, row + 1, stroke);
            else {
                g.fill(from, row, Math.min(to, from + step), row + 1, stroke);
                g.fill(Math.max(from, to - step), row, to, row + 1, stroke);
            }
            previous = half;
            if (mouseY == row && mouseX >= from && mouseX < to) inside = true;
        }
        return inside;
    }

    Component overlays(GuiGraphics g, int mouseX, int mouseY, boolean labels) {
        Component tip = null;
        float pulse = pulse();
        for (MapArea a : areas) {
            int x = x(a.minX()), y = y(a.minZ()), r = x(a.maxX() + 1.0), b = y(a.maxZ() + 1.0);
            if (r < left || b < top || x > left + width || y > top + height) continue;
            int fill = a.pulse() ? fade(a.fillArgb(), pulse) : a.fillArgb();
            int stroke = a.pulse() ? fade(a.strokeArgb(), 0.5f + pulse / 2) : a.strokeArgb();
            boolean inside;
            if (a.round()) inside = ellipse(g, x, y, r, b, fill, stroke, mouseX, mouseY);
            else {
                g.fill(x, y, r, b, fill);
                g.renderOutline(x, y, Math.max(1, r-x), Math.max(1, b-y), stroke);
                inside = mouseX >= x && mouseX < r && mouseY >= y && mouseY < b;
            }
            if (inside && a.title() != null) tip = a.title();
        }
        for (MapPolyline line : lines) {
            for (int i = 1; i < line.points().size(); i++) {
                var a = line.points().get(i-1); var b = line.points().get(i);
                double ax = x(a.x()), ay = y(a.z()), bx = x(b.x()), by = y(b.z());
                double dx = bx-ax, dy = by-ay, length = Math.hypot(dx, dy);
                if (length == 0 || Math.max(ax,bx) < left || Math.min(ax,bx) > left+width ||
                        Math.max(ay,by) < top || Math.min(ay,by) > top+height) continue;
                var pose = g.pose(); pose.pushPose(); pose.translate(ax, ay, 0);
                pose.mulPose(Axis.ZP.rotation((float) Math.atan2(dy,dx)));
                int half = Math.max(1, Mth.ceil(line.width()/2));
                g.fill(0, -half, Mth.ceil(length), half, line.argb()); pose.popPose();
                double t = Mth.clamp(((mouseX-ax)*dx+(mouseY-ay)*dy)/(length*length),0,1);
                if (Math.hypot(mouseX-ax-t*dx,mouseY-ay-t*dy) <= Math.max(3,half) && line.title()!=null) tip=line.title();
            }
        }
        for (MapMark m : marks) {
            MapIcon icon = m.icon(); int x = x(m.x()+0.5)-icon.anchorX(), y = y(m.z()+0.5)-icon.anchorY();
            if (x+icon.width()<left || y+icon.height()<top || x>left+width || y>top+height) continue;
            blend();    // text and fills switch it off again
            g.setColor(1,1,1,icon.opacity());
            boolean person = m.person();
            if (person) shrink(g, x + icon.width()/2f, y + icon.height()/2f);
            g.blit(icon.texture(), x,y,icon.width(),icon.height(),0,0,icon.width(),icon.height(),icon.width(),icon.height());
            if (person) g.pose().popPose();
            g.setColor(1,1,1,1);
            if (m.badge()!=null)
                g.blit(m.badge().texture(), x+(icon.width()-BADGE)/2, y-BADGE+1, BADGE, BADGE, 0, 0,
                        m.badge().width(), m.badge().height(), m.badge().width(), m.badge().height());
            if (labels && m.label()!=null && !LabelPainter.drawsName(m.label().getString())) nameBeside(g, m.label(), x+icon.width()+3, y, 0);
            if (mouseX>=x && mouseX<x+icon.width() && mouseY>=y && mouseY<y+icon.height() && m.title()!=null) tip=m.title();
        }
        Component waypointTip = waypoints(g, mouseX, mouseY, labels);
        return waypointTip != null ? waypointTip : tip;
    }

    /** The large map keeps the switched-off waypoints on the sheet, faded; the minimap shows only those that are on. */
    boolean showOff;
    private static final float OFF_ALPHA = 0.35f;

    private List<Waypoint> waypointList() { return showOff ? MapWaypoints.listed() : MapWaypoints.shown(); }

    /** Hand-made waypoints, above the other marks. The list is empty while the server forbids them. */
    private Component waypoints(GuiGraphics g, int mouseX, int mouseY, boolean labels) {
        Component tip = null;
        for (Waypoint w : waypointList()) {
            float alpha = w.off() ? OFF_ALPHA : 1f;
            int size = waypointSize(w), x = x(w.x()+0.5)-size/2, y = y(w.z()+0.5)-size/2;
            if (x+size<left || y+size<top || x>left+width || y>top+height) continue;
            blend();
            if (!WaypointIcons.draw(g, w.icon(), x+size/2f, y+size/2f, size, w.colour(), alpha)) {
                int sign = (size-WAYPOINT)/2;
                g.setColor((w.colour()>>16 & 255)/255f, (w.colour()>>8 & 255)/255f, (w.colour() & 255)/255f, alpha);
                g.blit(WAYPOINT_ICON, x+sign, y+sign, WAYPOINT, WAYPOINT, 0, 0, WAYPOINT, WAYPOINT, WAYPOINT, WAYPOINT);
                g.setColor(1,1,1,1);
            }
            if (w.name().isEmpty()) continue;   // icon only
            if (labels && !w.off() && !LabelPainter.drawsName(w.name())) nameBeside(g, Component.literal(w.name()), x+size+5, y, w.colour());
            if (mouseX>=x && mouseX<x+size && mouseY>=y && mouseY<y+size) tip = Component.literal(w.name());
        }
        return tip;
    }

    private static int waypointSize(Waypoint w) {
        return WaypointIcons.has(w.icon()) ? WAYPOINT_ITEM : WAYPOINT;
    }

    /**
     * A name beside its mark or waypoint, in the same ink and paper halo as the place names, only where it touches no
     * other name, mark or line: otherwise the icon stands alone and the name stays in its tooltip.
     * A waypoint's name is underlined in the colour the player chose ({@code colour} 0 for none).
     */
    private static void nameBeside(GuiGraphics g, Component name, int x, int y, int colour) {
        var font = Minecraft.getInstance().font;
        int w = font.width(name);
        if (!LabelPainter.claim(x - 1, y - 1, x + w + 1, y + font.lineHeight + 1)) return;
        font.drawInBatch8xOutline(name.getVisualOrderText(), x, y, LabelPainter.INK, LabelPainter.HALO,
                g.pose().last().pose(), g.bufferSource(), net.minecraft.client.renderer.LightTexture.FULL_BRIGHT);
        g.flush();
        if (colour != 0) g.fill(x, y + font.lineHeight, x + w, y + font.lineHeight + 1, 0xFF000000 | colour);
    }

    /** The place whose icon is under the pointer, the topmost if they overlap, or null. */
    MapPlace placeMarkAt(double mouseX, double mouseY) {
        Map.Entry<String, MapMark> hit = null;
        for (Map.Entry<String, MapMark> place : places.entrySet()) {
            MapMark m = place.getValue();
            MapIcon icon = m.icon();
            int x = x(m.x() + 0.5) - icon.anchorX(), y = y(m.z() + 0.5) - icon.anchorY();
            if (mouseX >= x - CLICK_SLACK && mouseX < x + icon.width() + CLICK_SLACK && mouseY >= y - CLICK_SLACK
                    && mouseY < y + icon.height() + CLICK_SLACK && (hit == null || m.order() >= hit.getValue().order())) hit = place;
        }
        return hit == null ? null : MapPlace.of(hit.getKey(), hit.getValue());
    }

    /** The waypoint under the pointer, the topmost if they overlap. */
    Waypoint waypointAt(double mouseX, double mouseY) {
        List<Waypoint> shown = waypointList();
        for (int i = shown.size() - 1; i >= 0; i--) {
            Waypoint w = shown.get(i);
            int size = waypointSize(w), x = x(w.x()+0.5)-size/2, y = y(w.z()+0.5)-size/2;
            if (mouseX>=x && mouseX<x+size && mouseY>=y && mouseY<y+size) return w;
        }
        return null;
    }

    static void frame(GuiGraphics g, String name, int x, int y, int width, int height, int texture, int border) {
        blend();
        ResourceLocation id = art(name);
        int inner = texture - 2 * border, far = texture - border;
        int innerW = Math.max(0, width - 2 * border), innerH = Math.max(0, height - 2 * border);
        int right = x + width - border, bottom = y + height - border;
        g.blit(id, x, y, 0, 0, border, border, texture, texture);
        g.blit(id, right, y, far, 0, border, border, texture, texture);
        g.blit(id, x, bottom, 0, far, border, border, texture, texture);
        g.blit(id, right, bottom, far, far, border, border, texture, texture);
        // Edges repeat rather than stretch, so the border's grain keeps its size at any window width.
        for (int i = 0; i < innerW; i += inner) {
            int w = Math.min(inner, innerW - i);
            g.blit(id, x + border + i, y, border, 0, w, border, texture, texture);
            g.blit(id, x + border + i, bottom, border, far, w, border, texture, texture);
        }
        for (int i = 0; i < innerH; i += inner) {
            int h = Math.min(inner, innerH - i);
            g.blit(id, x, y + border + i, 0, border, border, h, texture, texture);
            g.blit(id, right, y + border + i, far, border, border, h, texture, texture);
        }
    }

    /** The player's face, always upright, with a view cone turning behind it. */
    void player(GuiGraphics g, AbstractClientPlayer player, double px, double pz, float yaw) {
        player(g, player, px, pz, yaw, VIEW_CONE);
    }

    /** The same, with the view cone this many GUI pixels long and wide (the whole picture, scaled). */
    void player(GuiGraphics g, AbstractClientPlayer player, double px, double pz, float yaw, int cone) {
        int cx = x(px), cy = y(pz);
        var pose = g.pose(); pose.pushPose(); pose.translate(cx, cy, 0);
        pose.mulPose(Axis.ZP.rotationDegrees(yaw + 180)); blend();
        g.blit(art("view_cone"), -cone/2, -cone, cone, cone, 0, 0, VIEW_CONE, VIEW_CONE, VIEW_CONE, VIEW_CONE);
        pose.popPose();
        faceAt(g, player.getSkin(), cx, cy);
    }

    /**
     * Another player's face, like the own one but without the view cone. Out of the view it is skipped, or kept for
     * the frame when {@link #edgePlayers} is on. True when the pointer is on it.
     */
    boolean face(GuiGraphics g, PlayerSkin skin, double px, double pz, double mouseX, double mouseY) {
        int cx = x(px), cy = y(pz), half = FACE/2 + 1;
        if (edgePlayers && frameFace(skin, cx, cy)) return false;
        if (cx + half <= left || cy + half <= top || cx - half >= left + width || cy - half >= top + height) return false;
        faceAt(g, skin, cx, cy);
        return mouseX >= cx-half && mouseX < cx+half && mouseY >= cy-half && mouseY < cy+half;
    }

    /**
     * Keeps a face that touches the minimap's frame or lies beyond it. It is held on the middle of the frame, along the
     * line from the middle of the view (the own player) to where the other one is. False for a face clear of the frame.
     */
    private boolean frameFace(PlayerSkin skin, int cx, int cy) {
        double halfW = width / 2.0, halfH = height / 2.0, dx = cx - (left + halfW), dy = cy - (top + halfH);
        double clear = FRAME_INNER + (FACE / 2.0 + 1) * peopleScale;
        if (Math.abs(dx) <= halfW - clear && Math.abs(dy) <= halfH - clear) return false;
        double t = Math.min(1, Math.min((halfW - FRAME_MIDDLE) / Math.max(Math.abs(dx), 1e-6),
                (halfH - FRAME_MIDDLE) / Math.max(Math.abs(dy), 1e-6)));
        framed.add(new FramedFace(skin, left + halfW + dx * t, top + halfH + dy * t));
        return true;
    }

    /** Draws the kept faces over the frame, at full size so they stand out of it on both sides. Call without a scissor. */
    void framedFaces(GuiGraphics g) {
        double gui = Minecraft.getInstance().getWindow().getGuiScale();
        float saved = peopleScale;
        peopleScale = 1;
        for (FramedFace face : framed) {
            g.pose().pushPose();
            // On whole screen pixels, so the face stays sharp at every GUI scale.
            g.pose().translate(Math.round(face.x() * gui) / gui, Math.round(face.y() * gui) / gui, 0);
            faceAt(g, face.skin(), 0, 0);
            g.pose().popPose();
        }
        peopleScale = saved;
        framed.clear();
    }

    /** The minimap's frame, 7 px of wood drawn from 2 px outside the view: its middle and its inner side, from the view's edge. */
    private static final double FRAME_MIDDLE = 1.5;
    private static final int FRAME_INNER = 5;

    /**
     * An animal's own picture with a 1 px outline hugging its shape, a little larger than a face so it reads: brass
     * for the player's own animals, silver for the others', grey for the remembered ones (the outline is in the
     * texture, {@code tools/gen_map_creature_icons.py}). {@code count} above one: a herd, with its number in the corner.
     * Skipped when out of the view. True when the pointer is on it.
     */
    boolean creature(GuiGraphics g, ResourceLocation icon, double px, double pz, float alpha,
                     int count, double mouseX, double mouseY) {
        int cx = x(px), cy = y(pz), half = CREATURE/2;
        if (cx + half <= left || cy + half <= top || cx - half >= left + width || cy - half >= top + height) return false;
        shrink(g, cx, cy);
        blend();
        g.setColor(1, 1, 1, alpha);
        g.blit(icon, cx-CREATURE/2, cy-CREATURE/2, CREATURE, CREATURE, 0, 0, CREATURE, CREATURE, CREATURE, CREATURE);
        g.setColor(1, 1, 1, 1);
        if (count > 1) herdCount(g, count, cx + half, cy + half);
        g.pose().popPose();
        return mouseX >= cx-half && mouseX < cx+half && mouseY >= cy-half && mouseY < cy+half;
    }

    /**
     * How many animals a herd sign stands for: small figures at half size in the ink and paper halo of the names, on
     * the sign's bottom right corner, so the sign itself stays readable.
     */
    private static void herdCount(GuiGraphics g, int count, int right, int bottom) {
        var font = Minecraft.getInstance().font;
        String text = count > 99 ? "99+" : Integer.toString(count);
        var pose = g.pose();
        pose.pushPose();
        pose.translate(right + 1, bottom + 1, 0);
        pose.scale(0.5f, 0.5f, 1);
        font.drawInBatch8xOutline(Component.literal(text).getVisualOrderText(), -font.width(text), -font.lineHeight + 1,
                LabelPainter.INK, LabelPainter.HALO, pose.last().pose(), g.bufferSource(),
                net.minecraft.client.renderer.LightTexture.FULL_BRIGHT);
        g.flush();
        pose.popPose();
    }

    private void faceAt(GuiGraphics g, PlayerSkin skin, int cx, int cy) {
        shrink(g, cx, cy);
        g.fill(cx-FACE/2-1, cy-FACE/2-1, cx+FACE/2+1, cy+FACE/2+1, 0xFF2B1A10);
        blend();
        PlayerFaceRenderer.draw(g, skin, cx-FACE/2, cy-FACE/2, FACE);
        g.pose().popPose();
    }

    /** Pushes a pose that draws a person at {@link #peopleScale} around this point; the caller pops it. */
    private void shrink(GuiGraphics g, float cx, float cy) {
        var pose = g.pose();
        pose.pushPose();
        pose.translate(cx, cy, 0);
        pose.scale(peopleScale, peopleScale, 1);
        pose.translate(-cx, -cy, 0);
    }

    /** Brass letter plates set into the middle of each side of a frame; north stays up on both views. */
    static void compass(GuiGraphics g, int x, int y, int width, int height, int border) {
        int inset = (border - COMPASS_PLATE) / 2;
        int midX = x + (width - COMPASS_PLATE) / 2, midY = y + (height - COMPASS_PLATE) / 2;
        plate(g, "north", midX, y + inset);
        plate(g, "south", midX, y + height - COMPASS_PLATE - inset);
        plate(g, "west", x + inset, midY);
        plate(g, "east", x + width - COMPASS_PLATE - inset, midY);
    }

    /** The letter comes from the language file, so west is W or O. */
    private static void plate(GuiGraphics g, String side, int x, int y) {
        String letter = FrontierMapApi.text("screen.frontier_map." + side).getString().toLowerCase(Locale.ROOT);
        blend();
        g.blit(art("compass/" + letter), x, y, COMPASS_PLATE, COMPASS_PLATE, 0, 0,
                COMPASS_TEXTURE, COMPASS_TEXTURE, COMPASS_TEXTURE, COMPASS_TEXTURE);
    }
}
