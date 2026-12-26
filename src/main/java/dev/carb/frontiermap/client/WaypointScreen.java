package dev.carb.frontiermap.client;

import dev.carb.frontiermap.api.FrontierMapApi;
import dev.carb.frontiermap.store.Waypoint;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;

/** The small form that names and colours a waypoint, over the large map or, from the key, over the game. */
final class WaypointScreen extends Screen {
    private static final int PANEL_WIDTH = 176, PANEL_HEIGHT = 112, SHARE_ROW = 22, BORDER = 8, PAPER = 128;
    private static final int SWATCH = 14, SWATCH_GAP = 4, BUTTON_HEIGHT = 18, ICON_BOX = 18, INK = 0xFF4A2C1A;

    private final MapScreen parent;
    private boolean off;
    private final Waypoint editing;
    private final int blockX, blockZ;
    private String name;
    private int colour;
    private String icon;
    private EditBox nameBox;
    private IconBox iconBox;

    private WaypointScreen(MapScreen parent, Waypoint editing, int blockX, int blockZ, String name, int colour, String icon) {
        this(parent, editing, blockX, blockZ, name, colour, icon, editing != null && editing.off());
    }

    private WaypointScreen(MapScreen parent, Waypoint editing, int blockX, int blockZ, String name, int colour, String icon, boolean off) {
        super(text(editing == null ? "new" : "edit"));
        this.parent = parent;
        this.editing = editing;
        this.blockX = blockX;
        this.blockZ = blockZ;
        this.name = name;
        this.colour = colour;
        this.icon = icon;
        this.off = off;
    }

    static WaypointScreen create(MapScreen parent, int blockX, int blockZ) {
        return new WaypointScreen(parent, null, blockX, blockZ, "", MapWaypoints.PALETTE[0], null);
    }

    static WaypointScreen edit(MapScreen parent, Waypoint waypoint) {
        return new WaypointScreen(parent, waypoint, waypoint.x(), waypoint.z(), waypoint.name(), waypoint.colour(), waypoint.icon());
    }

    /** Filled in from a waypoint another player shared: nothing is saved until the player says so. */
    static WaypointScreen shared(WaypointShare.Shared place) {
        return new WaypointScreen(null, null, place.x(), place.z(), place.name(), place.colour(), place.icon());
    }

    private static Component text(String key) {
        return FrontierMapApi.text("screen.frontier_map.waypoint." + key);
    }

    boolean overMap() { return parent != null; }

    /** From the picker; null goes back to the coloured sign. */
    void setIcon(String id) { icon = id; }

    /** The large map under the picker as well; false when this form stands over the game. */
    boolean drawMapBehind(GuiGraphics g, float partialTick) {
        if (parent == null) return false;
        parent.renderBackground(g, -1, -1, partialTick);
        g.flush();       // the map's batched names go down now, or they would be drawn over this panel
        return true;
    }

    void resizeMapBehind(Minecraft minecraft, int width, int height) {
        if (parent != null) parent.resize(minecraft, width, height);
    }

    @Override
    protected void init() {
        int left = (width - PANEL_WIDTH) / 2, top = (height - panelHeight()) / 2;
        int inner = PANEL_WIDTH - 2 * (BORDER + 4), innerLeft = left + BORDER + 4;
        nameBox = new EditBox(font, innerLeft, top + 26, inner - ICON_BOX - 4, 16, text("name"));
        nameBox.setMaxLength(Waypoint.MAX_NAME);
        nameBox.setValue(name);
        nameBox.setHint(text("default"));
        nameBox.setResponder(value -> name = value);
        addRenderableWidget(nameBox);
        iconBox = addRenderableWidget(new IconBox(innerLeft + inner - ICON_BOX, top + 25));

        int row = MapWaypoints.PALETTE.length * (SWATCH + SWATCH_GAP) - SWATCH_GAP;
        for (int i = 0; i < MapWaypoints.PALETTE.length; i++) {
            int value = MapWaypoints.PALETTE[i];
            addRenderableWidget(new Swatch(left + (PANEL_WIDTH - row) / 2 + i * (SWATCH + SWATCH_GAP), top + 48, value));
        }

        int count = editing == null ? 2 : 3, gap = 4, wide = (inner - (count - 1) * gap) / count, y = top + 72, at = 0;
        addRenderableWidget(new PaperButton(innerLeft, y, wide, text("save"), b -> save()));
        if (editing != null)
            addRenderableWidget(new PaperButton(innerLeft + ++at * (wide + gap), y, wide, text("delete"), b -> delete()));
        addRenderableWidget(new PaperButton(innerLeft + ++at * (wide + gap), y, wide, text("cancel"), b -> leave()));
        addRenderableWidget(new PaperButton(innerLeft, y + SHARE_ROW, inner, shownText(), b -> {
            off = !off;                                   // switched off: kept, but not shown in the world or on the minimap
            b.setMessage(shownText());
        }));
        if (canShare())
            addRenderableWidget(new PaperButton(innerLeft, y + 2 * SHARE_ROW, inner, text("share"), b -> share()));
        setInitialFocus(nameBox);
    }

    private boolean canShare() { return editing != null && WaypointShare.canSend(minecraft); }

    private int panelHeight() { return PANEL_HEIGHT + SHARE_ROW + (canShare() ? SHARE_ROW : 0); }

    private Component shownText() { return text(off ? "shown_off" : "shown_on"); }

    /** Shares what the form shows, then closes everything so the line can be seen in the chat. */
    private void share() {
        String clean = name.strip();
        WaypointShare.send(minecraft, clean.isEmpty() ? text("default").getString() : clean, blockX, blockZ, colour, icon);
        minecraft.setScreen(null);
    }

    private void save() {
        String clean = name.strip();   // may stay empty: a waypoint with its icon only
        String id = editing != null ? editing.id() : MapWaypoints.newId();
        MapWaypoints.put(new Waypoint(id, clean, blockX, blockZ, colour, icon, off));
        leave();
    }

    private void delete() {
        MapWaypoints.remove(editing.id());
        leave();
    }

    /** Back to the map it came from, or to the game. */
    void leave() { minecraft.setScreen(parent); }

    @Override
    public void onClose() { leave(); }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (getFocused() == nameBox && (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER)) {
            save();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        if (parent != null) {
            parent.renderBackground(g, -1, -1, partialTick);
            g.flush();   // as in drawMapBehind
        }
        else super.renderBackground(g, mouseX, mouseY, partialTick);
        int left = (width - PANEL_WIDTH) / 2, top = (height - panelHeight()) / 2;
        g.blit(MapCanvas.art("paper"), left + 2, top + 2, 0, 0, PANEL_WIDTH - 4, panelHeight() - 4, PAPER, PAPER);
        MapCanvas.frame(g, "minimap_frame", left, top, PANEL_WIDTH, panelHeight(), 48, BORDER);
        g.drawString(font, title, left + (PANEL_WIDTH - font.width(title)) / 2, top + 13, INK, false);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        if (iconBox.isHovered()) {
            ItemStack stack = WaypointIcons.stack(icon);
            g.renderTooltip(font, stack.isEmpty() ? text("icon") : stack.getHoverName(), mouseX, mouseY);
        }
    }

    @Override
    public void tick() {
        if (parent != null) parent.tick();     // keeps Create's train data coming under the form
    }

    @Override
    public void removed() { releaseMapIfLeft(); }

    /**
     * The map under the form (and the icon picker over it) is let go only when the whole stack is left: going from form
     * to picker and back replaces the screen, but the map is still drawn, and Create's train data must keep coming.
     */
    void releaseMapIfLeft() {
        if (parent == null) return;
        Minecraft mc = Minecraft.getInstance();
        mc.tell(() -> {
            if (mc.screen != parent && !(mc.screen instanceof WaypointScreen) && !(mc.screen instanceof ItemPickerScreen))
                parent.removed();
        });
    }

    @Override
    public void resize(Minecraft minecraft, int width, int height) {
        if (parent != null) parent.resize(minecraft, width, height);
        super.resize(minecraft, width, height);
    }

    @Override
    public boolean isPauseScreen() { return false; }

    private final class Swatch extends Button {
        private final int value;

        Swatch(int x, int y, int value) {
            super(x, y, SWATCH, SWATCH, text("colour"), b -> colour = value, DEFAULT_NARRATION);
            this.value = value;
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            int x = getX(), y = getY();
            boolean chosen = colour == value;
            g.fill(x, y, x + SWATCH, y + SWATCH, chosen ? 0xFFFFF0B4 : isHoveredOrFocused() ? 0xFFB08838 : 0xFF24160E);
            g.fill(x + 1, y + 1, x + SWATCH - 1, y + SWATCH - 1, 0xFF24160E);
            g.fill(x + 2, y + 2, x + SWATCH - 2, y + SWATCH - 2, 0xFF000000 | value);
        }
    }

    /** Shows what the waypoint will look like; a click opens the picker. */
    private final class IconBox extends Button {
        IconBox(int x, int y) {
            super(x, y, ICON_BOX, ICON_BOX, text("icon"), b -> minecraft.setScreen(new ItemPickerScreen(WaypointScreen.this, icon)),
                    DEFAULT_NARRATION);
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            int x = getX(), y = getY(), r = x + ICON_BOX, b = y + ICON_BOX;
            g.fill(x, y, r, b, isHoveredOrFocused() ? 0xFFD2AC4E : 0xFF24160E);
            g.fill(x + 1, y + 1, r - 1, b - 1, 0xFFB9A27A);
            ItemStack stack = WaypointIcons.stack(icon);
            if (!stack.isEmpty()) {
                g.renderItem(stack, x + 1, y + 1);
                g.pose().pushPose();
                g.pose().translate(0, 0, 200);     // over the item
                g.fill(r - 6, b - 6, r - 1, b - 1, 0xFF000000 | colour);
                g.pose().popPose();
                return;
            }
            MapCanvas.blend();
            g.setColor((colour >> 16 & 255) / 255f, (colour >> 8 & 255) / 255f, (colour & 255) / 255f, 1);
            g.blit(MapCanvas.art("icon/waypoint"), x + 6, y + 6, 6, 6, 0, 0, 6, 6, 6, 6);
            g.setColor(1, 1, 1, 1);
        }
    }

    static final class PaperButton extends Button {
        PaperButton(int x, int y, int width, Component label, OnPress press) {
            super(x, y, width, BUTTON_HEIGHT, label, press, DEFAULT_NARRATION);
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            int x = getX(), y = getY(), r = x + getWidth(), b = y + getHeight();
            g.fill(x, y, r, b, 0xFF17141A);
            g.fill(x + 1, y + 1, r - 1, b - 1, isHoveredOrFocused() ? 0xFFD2AC4E : 0xFF86622A);
            g.fill(x + 2, y + 2, r - 2, b - 2, isHoveredOrFocused() ? 0xFF664326 : 0xFF4E3218);
            var font = Minecraft.getInstance().font;
            g.drawString(font, getMessage(), x + (getWidth() - font.width(getMessage())) / 2, y + 5, 0xFFF0E6D0, false);
        }
    }
}
