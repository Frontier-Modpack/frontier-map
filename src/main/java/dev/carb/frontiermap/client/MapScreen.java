package dev.carb.frontiermap.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.carb.frontiermap.api.FrontierMapApi;
import dev.carb.frontiermap.compat.CreateTrains;
import dev.carb.frontiermap.store.MapStore;
import dev.carb.frontiermap.store.Waypoint;
import dev.carb.frontiermap.tile.MapTile;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import org.lwjgl.glfw.GLFW;

import java.util.List;

public final class MapScreen extends Screen {
    private static final double[] ZOOMS = {0.25, 0.5, 1, 2, 4, 8};
    private static final int START_ZOOM = 3;
    private static final double FRAMED_SHARE = 0.8;
    private static final int BUTTON = 20;
    private static final int FRAME = 16;
    private static final int PAN_STEP = 32;
    private static final long DOUBLE_CLICK_MS = 300;
    private static final double DOUBLE_CLICK_SLOP = 4;
    private final MapStore store;
    private final TileTextures textures;
    private final boolean trains = ModList.get().isLoaded("create");
    private double centerX;
    private double centerZ;
    private int zoom = START_ZOOM;
    private boolean follow = true;
    private boolean pressing;
    private boolean pressMoved;
    private double pressX, pressY;
    private long pressTime;
    private boolean clickWaiting;
    private double clickX, clickY;
    private long clickTime;

    private double[] framing;
    private Screen back;

    MapScreen(MapStore store) {
        super(FrontierMapApi.text("screen.frontier_map.title"));
        this.store = store;
        this.textures = MapClient.textures();
    }

    static MapScreen framing(MapStore store, double minX, double minZ, double maxX, double maxZ) {
        MapScreen screen = new MapScreen(store);
        screen.follow = false;
        screen.centerX = (minX + maxX) / 2;
        screen.centerZ = (minZ + maxZ) / 2;
        screen.framing = new double[]{maxX - minX, maxZ - minZ};
        return screen;
    }

    private void frame() {
        double[] span = framing;
        framing = null;
        double roomX = (width - 2 * FRAME - 2 * BUTTON - 16) * FRAMED_SHARE, roomZ = (height - 2 * FRAME) * FRAMED_SHARE;
        zoom = 0;
        for (int z = START_ZOOM; z >= 0; z--) {
            zoom = z;
            if (span[0] * scale() <= roomX && span[1] * scale() <= roomZ) break;
        }
    }

    @Override
    protected void init() {
        if (framing != null) frame();
        int x = width - BUTTON - FRAME - 4, y = FRAME + 4;
        addRenderableWidget(new MapButton("close", "close", x, y, () -> false, b -> onClose()));
        addRenderableWidget(new MapButton("zoom_in", "zoom_in", x, y + 26, () -> false, b -> zoomBy(1, width / 2.0, height / 2.0)));
        addRenderableWidget(new MapButton("zoom_out", "zoom_out", x, y + 48, () -> false, b -> zoomBy(-1, width / 2.0, height / 2.0)));
        addRenderableWidget(new MapButton("follow", "follow", x, y + 74, () -> follow, button -> follow = true));
    }

    private static final class MapButton extends Button {
        private final String art;
        private final java.util.function.BooleanSupplier lit;
        MapButton(String art, String tip, int x, int y, java.util.function.BooleanSupplier lit, OnPress press) {
            super(x, y, BUTTON, BUTTON, FrontierMapApi.text("screen.frontier_map." + tip), press, DEFAULT_NARRATION);
            this.art = art;
            this.lit = lit;
            setTooltip(Tooltip.create(getMessage()));
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            RenderSystem.enableBlend();
            boolean pressed = isHovered() && Minecraft.getInstance().mouseHandler.isLeftPressed();
            int v = pressed ? 40 : lit.getAsBoolean() ? 60 : isHoveredOrFocused() ? 20 : 0;
            graphics.blit(MapCanvas.art("button/" + art), getX(), getY(), 0, v, BUTTON, BUTTON, 20, 80);
        }
    }

    @Override
    public void tick() {
        if (trains)
            CreateTrains.tick();
    }

    private double scale() {
        Minecraft mc = Minecraft.getInstance();
        return ZOOMS[zoom] * mc.getWindow().getGuiScaledWidth() / mc.getWindow().getScreenWidth();
    }

    private double blockX(double guiX) {
        return centerX + (guiX - width / 2.0) / scale();
    }

    private double blockZ(double guiY) {
        return centerZ + (guiY - height / 2.0) / scale();
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || textures == null)
            return;
        Vec3 player = mc.player.getPosition(partialTick);
        if (follow) {
            centerX = player.x;
            centerZ = player.z;
        }
        textures.update();
        MapCanvas canvas = new MapCanvas(0, 0, width, height, centerX, centerZ, scale());
        canvas.showOff = true;
        graphics.enableScissor(0, 0, width, height);
        canvas.terrain(graphics, textures, ZOOMS[zoom] >= 0.5);
        ZoneHint.draw(graphics, canvas);
        if (trains) canvas.tracks = CreateTrains.tracks(mc.level.dimension());
        canvas.labels(graphics);
        Component buildingTip = BuildingPainter.draw(graphics, canvas, true, mouseX, mouseY);
        double scale = scale();
        PoseStack pose = graphics.pose();
        pose.pushPose();
        pose.translate(width / 2.0, height / 2.0, 0);
        pose.scale((float) scale, (float) scale, 1);
        pose.translate(-centerX, -centerZ, 0);
        List<FormattedText> trainTip = trains ? CreateTrains.draw(graphics, Mth.floor(blockX(mouseX)), Mth.floor(blockZ(mouseY)),
                visibleBlocks(scale)) : null;
        pose.popPose();
        Component tip = canvas.overlays(graphics, mouseX, mouseY, true);
        if (tip == null) tip = buildingTip;
        Component peopleTip = MapPeople.draw(graphics, canvas, mouseX, mouseY);
        if (peopleTip != null) tip = peopleTip;
        canvas.player(graphics, mc.player, player.x, player.z, mc.player.getViewYRot(partialTick));
        Component pingTip = PingRings.draw(graphics, canvas, mouseX, mouseY, false);
        if (pingTip != null) tip = pingTip;
        graphics.flush();
        graphics.disableScissor();
        RenderSystem.clear(org.lwjgl.opengl.GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        MapCanvas.frame(graphics, "frame", 0, 0, width, height, 64, FRAME);
        MapCanvas.compass(graphics, 0, 0, width, height, FRAME);

        if (tip != null)
            graphics.renderComponentTooltip(font, java.util.Arrays.stream(tip.getString().split("\n"))
                    .<Component>map(Component::literal).toList(), mouseX, mouseY);
        else if (trainTip != null && !trainTip.isEmpty())
            graphics.renderTooltip(font, Language.getInstance().getVisualOrder(trainTip), mouseX, mouseY);
        RenderSystem.disableBlend();
    }

    private Rect2i visibleBlocks(double scale) {
        return new Rect2i(Mth.floor(blockX(0)), Mth.floor(blockZ(0)), Mth.ceil(width / scale), Mth.ceil(height / scale));
    }

    private void zoomBy(int step, double guiX, double guiY) {
        int next = Mth.clamp(zoom + step, 0, ZOOMS.length - 1);
        if (next == zoom)
            return;
        double blockX = blockX(guiX);
        double blockZ = blockZ(guiY);
        zoom = next;
        if (!follow) {
            centerX = blockX - (guiX - width / 2.0) / scale();
            centerZ = blockZ - (guiY - height / 2.0) / scale();
            clampCenter();
        }
    }

    private void clampCenter() {
        MapStore.Bounds bounds = store.bounds();
        if (bounds == null)
            return;
        centerX = Mth.clamp(centerX, (bounds.minX() - 1) * (double) MapTile.SIZE, (bounds.maxX() + 2) * (double) MapTile.SIZE);
        centerZ = Mth.clamp(centerZ, (bounds.minZ() - 1) * (double) MapTile.SIZE, (bounds.maxZ() + 2) * (double) MapTile.SIZE);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT && MapWaypoints.allowed() && onSheet(mouseX, mouseY)) {
            Waypoint hit = waypointAtPointer(mouseX, mouseY);
            if (hit != null) minecraft.setScreen(WaypointScreen.edit(this, hit));
            else if (MapWaypoints.canAdd())
                minecraft.setScreen(WaypointScreen.create(this, Mth.floor(blockX(mouseX)), Mth.floor(blockZ(mouseY))));
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            pressing = onSheet(mouseX, mouseY) && waypointAtPointer(mouseX, mouseY) == null;
            pressMoved = false;
            pressX = mouseX;
            pressY = mouseY;
            pressTime = Util.getMillis();
            if (!pressing) clickWaiting = false;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && pressing) {
            pressing = false;
            if (pressMoved) clickWaiting = false;
            else if (clickWaiting && pressTime - clickTime <= DOUBLE_CLICK_MS
                    && Math.hypot(pressX - clickX, pressY - clickY) <= DOUBLE_CLICK_SLOP) {
                clickWaiting = false;
                if (FrontierMapApi.hudVisible()) PingRings.send(Mth.floor(blockX(pressX)), Mth.floor(blockZ(pressY)));
            } else {
                clickWaiting = true;
                clickX = pressX;
                clickY = pressY;
                clickTime = pressTime;
            }
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    private Waypoint waypointAtPointer(double mouseX, double mouseY) {
        MapCanvas canvas = new MapCanvas(0, 0, width, height, centerX, centerZ, scale());
        canvas.showOff = true;
        return canvas.waypointAt(mouseX, mouseY);
    }

    private boolean onSheet(double mouseX, double mouseY) {
        if (mouseX < FRAME || mouseY < FRAME || mouseX >= width - FRAME || mouseY >= height - FRAME) return false;
        return children().stream().noneMatch(child -> child.isMouseOver(mouseX, mouseY));
    }

    public static boolean showing(Screen screen) {
        return screen instanceof MapScreen || (screen instanceof WaypointScreen form && form.overMap())
                || (screen instanceof ItemPickerScreen picker && picker.overMap());
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (scrollY != 0)
            zoomBy(scrollY > 0 ? 1 : -1, mouseX, mouseY);
        return true;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && pressing && !pressMoved
                && Math.hypot(mouseX - pressX, mouseY - pressY) > DOUBLE_CLICK_SLOP)
            pressMoved = true;
        if (super.mouseDragged(mouseX, mouseY, button, dragX, dragY))
            return true;
        follow = false;
        centerX -= dragX / scale();
        centerZ -= dragY / scale();
        clampCenter();
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (MapKeys.OPEN.matches(keyCode, scanCode)) {
            onClose();
            return true;
        }
        if (MapKeys.ZOOM_IN.matches(keyCode, scanCode)) zoomBy(1, width / 2.0, height / 2.0);
        else if (MapKeys.ZOOM_OUT.matches(keyCode, scanCode)) zoomBy(-1, width / 2.0, height / 2.0);
        else if (MapKeys.FOLLOW.matches(keyCode, scanCode)) follow = true;
        else if (MapKeys.TOGGLE_LABELS.matches(keyCode, scanCode)) MapSettings.toggleLabels();
        else if (MapKeys.NORTH.matches(keyCode, scanCode)) pan(0, -1);
        else if (MapKeys.SOUTH.matches(keyCode, scanCode)) pan(0, 1);
        else if (MapKeys.WEST.matches(keyCode, scanCode)) pan(-1, 0);
        else if (MapKeys.EAST.matches(keyCode, scanCode)) pan(1, 0);
        else return super.keyPressed(keyCode, scanCode, modifiers);
        return true;
    }

    private void pan(int stepX, int stepZ) {
        follow = false;
        centerX += stepX * PAN_STEP / scale();
        centerZ += stepZ * PAN_STEP / scale();
        clampCenter();
    }

    void returnTo(Screen screen) {
        back = screen;
    }

    @Override
    public void onClose() {
        minecraft.setScreen(back);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void removed() {
        if (trains)
            CreateTrains.stop();
    }
}
