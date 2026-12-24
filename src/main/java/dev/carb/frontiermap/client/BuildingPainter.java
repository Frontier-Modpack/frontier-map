package dev.carb.frontiermap.client;

import dev.carb.frontiermap.building.MapBuilding;
import dev.carb.frontiermap.building.MapBuildings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

import java.util.List;

final class BuildingPainter {
    private static final double LARGE_FROM = 1, MINIMAP_FROM = 0.5;
    private static final double DOUBLE_AT = 4;
    private static final int FINE_SCREEN = 3;
    private static final Boxes DRAWN = new Boxes();

    private BuildingPainter() {}

    static Component draw(GuiGraphics g, MapCanvas canvas, boolean large, int mouseX, int mouseY) {
        List<MapBuilding> all = MapBuildings.all();
        Minecraft mc = Minecraft.getInstance();
        if (all.isEmpty() || mc.level == null) return null;
        double guiScale = mc.getWindow().getGuiScale();
        double zoom = canvas.scale * guiScale;
        if (zoom < (large ? LARGE_FROM : MINIMAP_FROM) - 1e-3) return null;
        int texel = Math.max(1, (int) Math.floor(guiScale / FINE_SCREEN));
        if (large && zoom >= DOUBLE_AT - 1e-3) texel *= 2;
        int real = MapBuilding.ICON_SIZE * texel;
        float inverse = (float) (1 / guiScale);
        ResourceLocation dimension = mc.level.dimension().location();
        DRAWN.clear();
        Component tip = null;
        for (MapBuilding b : all) {
            if (!b.dimension().equals(dimension) || !MapBuildings.shown(b)) continue;
            double cx = canvas.left + canvas.width / 2.0 + (b.x() + 0.5 - canvas.centerX) * canvas.scale;
            double cy = canvas.top + canvas.height / 2.0 + (b.z() + 0.5 - canvas.centerZ) * canvas.scale;
            double fx = cx * guiScale - real / 2.0, fy = cy * guiScale - real / 2.0;
            int rx = (int) Math.round(fx), ry = (int) Math.round(fy);
            int x0 = Mth.floor(rx * inverse), y0 = Mth.floor(ry * inverse);
            int x1 = Mth.ceil((rx + real) * inverse), y1 = Mth.ceil((ry + real) * inverse);
            if (x1 < canvas.left || y1 < canvas.top || x0 > canvas.left + canvas.width || y0 > canvas.top + canvas.height)
                continue;
            if (DRAWN.hits(x0, y0, x1, y1) || large && LabelPainter.coversName(x0, y0, x1, y1)) continue;
            DRAWN.add(x0, y0, x1, y1);
            MapCanvas.blend();
            var pose = g.pose();
            pose.pushPose();
            pose.scale(inverse, inverse, 1);
            if (!large) pose.translate((float) (fx - rx), (float) (fy - ry), 0);
            g.blit(b.icon(), rx, ry, real, real, 0, 0, MapBuilding.ICON_SIZE, MapBuilding.ICON_SIZE,
                    MapBuilding.ICON_SIZE, MapBuilding.ICON_SIZE);
            pose.popPose();
            if (mouseX >= x0 && mouseX < x1 && mouseY >= y0 && mouseY < y1) tip = b.title();
        }
        return tip;
    }
}
