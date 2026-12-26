package dev.carb.frontiermap.client;

import dev.carb.frontiermap.api.FrontierMapApi;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Picks the item a waypoint shows. The list and its lower-case search text are prepared once per language; a key press
 * only walks those strings, and only the visible rows are drawn.
 */
final class ItemPickerScreen extends Screen {
    private static final int COLUMNS = 9, CELL = 18, BORDER = 8, MARGIN = 12, BAR = 6, BAR_GAP = 2, PAPER = 128;
    private static final int GRID_TOP = 46, MIN_ROWS = 3, MAX_ROWS = 7, CHROME = 80, BUTTON_HEIGHT = 18;
    private static final int PANEL_WIDTH = COLUMNS * CELL + 2 * MARGIN + BAR + BAR_GAP;
    private static final int INK = 0xFF4A2C1A;

    private record Entry(Item item, ItemStack stack, String id, String search) {}

    private static List<Entry> entries = List.of();
    private static String entriesLanguage;

    private final WaypointScreen form;
    private final String current;
    private int[] shown = new int[0];
    private int shownCount, firstRow, rows, panelHeight, left, top, gridLeft, gridTop;
    private boolean draggingBar;
    private String query = "";
    private EditBox searchBox;

    ItemPickerScreen(WaypointScreen form, String current) {
        super(text("icon_title"));
        this.form = form;
        this.current = current;
    }

    private static Component text(String key) {
        return FrontierMapApi.text("screen.frontier_map.waypoint." + key);
    }

    boolean overMap() { return form.overMap(); }

    /** The server has just forbidden waypoints: out of the form as well. */
    void leaveForm() { form.leave(); }

    private static void prepare(Minecraft mc) {
        String language = mc.getLanguageManager().getSelected();
        if (language.equals(entriesLanguage)) return;
        List<Entry> out = new ArrayList<>(BuiltInRegistries.ITEM.size());
        for (Item item : BuiltInRegistries.ITEM) {
            if (item == Items.AIR) continue;
            String id = BuiltInRegistries.ITEM.getKey(item).toString();
            ItemStack stack = new ItemStack(item);
            String name;
            try {
                name = stack.getHoverName().getString();
            } catch (RuntimeException e) {     // a mod's broken name must not lose the whole list
                name = "";
            }
            out.add(new Entry(item, stack, id, (name + " " + id).toLowerCase(Locale.ROOT)));
        }
        entries = List.copyOf(out);
        entriesLanguage = language;
    }

    @Override
    protected void init() {
        prepare(minecraft);
        if (shown.length != entries.size()) shown = new int[entries.size()];
        rows = Mth.clamp((height - CHROME - 16) / CELL, MIN_ROWS, MAX_ROWS);
        panelHeight = CHROME + rows * CELL;
        left = (width - PANEL_WIDTH) / 2;
        top = (height - panelHeight) / 2;
        gridLeft = left + MARGIN;
        gridTop = top + GRID_TOP;
        int inner = PANEL_WIDTH - 2 * MARGIN;
        searchBox = new EditBox(font, gridLeft, top + 26, inner, 16, text("icon_search"));
        searchBox.setMaxLength(64);
        searchBox.setValue(query);
        searchBox.setHint(text("icon_search"));
        searchBox.setResponder(value -> {
            query = value;
            firstRow = 0;
            filter();
        });
        addRenderableWidget(searchBox);
        int gap = 4, wide = (inner - gap) / 2, y = gridTop + rows * CELL + 4;
        addRenderableWidget(new WaypointScreen.PaperButton(gridLeft, y, wide, text("icon_none"), b -> choose(null)));
        addRenderableWidget(new WaypointScreen.PaperButton(gridLeft + wide + gap, y, wide, text("cancel"), b -> onClose()));
        setInitialFocus(searchBox);
        filter();
    }

    private void filter() {
        String[] words = query.toLowerCase(Locale.ROOT).trim().split("\\s+");
        FeatureFlagSet features = minecraft.level != null ? minecraft.level.enabledFeatures() : null;
        shownCount = 0;
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            if (features != null && !entry.item.isEnabled(features)) continue;
            if (matches(entry.search, words)) shown[shownCount++] = i;
        }
        firstRow = Mth.clamp(firstRow, 0, maxRow());
    }

    private static boolean matches(String search, String[] words) {
        for (String word : words)
            if (!word.isEmpty() && !search.contains(word)) return false;
        return true;
    }

    private int maxRow() { return Math.max(0, (shownCount + COLUMNS - 1) / COLUMNS - rows); }

    private void choose(String id) {
        form.setIcon(id);
        minecraft.setScreen(form);
    }

    private Entry entryAt(double mouseX, double mouseY) {
        if (mouseX < gridLeft || mouseY < gridTop || mouseX >= gridLeft + COLUMNS * CELL || mouseY >= gridTop + rows * CELL)
            return null;
        int column = (int) (mouseX - gridLeft) / CELL, row = (int) (mouseY - gridTop) / CELL;
        int at = (firstRow + row) * COLUMNS + column;
        return at < shownCount ? entries.get(shown[at]) : null;
    }

    private int barLeft() { return gridLeft + COLUMNS * CELL + BAR_GAP; }

    private boolean overBar(double mouseX, double mouseY) {
        return maxRow() > 0 && mouseX >= barLeft() && mouseX < barLeft() + BAR
                && mouseY >= gridTop && mouseY < gridTop + rows * CELL;
    }

    private void dragBar(double mouseY) {
        double share = (mouseY - gridTop) / (rows * CELL);
        firstRow = Mth.clamp((int) Math.round(share * maxRow()), 0, maxRow());
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            if (overBar(mouseX, mouseY)) {
                draggingBar = true;
                dragBar(mouseY);
                return true;
            }
            Entry entry = entryAt(mouseX, mouseY);
            if (entry != null) {
                choose(entry.id);
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (draggingBar) {
            dragBar(mouseY);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        draggingBar = false;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        firstRow = Mth.clamp(firstRow - (int) Math.signum(scrollY), 0, maxRow());
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (getFocused() == searchBox && shownCount > 0 && !query.isBlank()
                && (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER)) {
            choose(entries.get(shown[firstRow * COLUMNS]).id);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        if (!form.drawMapBehind(g, partialTick)) super.renderBackground(g, mouseX, mouseY, partialTick);
        MapCanvas.blend();
        g.blit(MapCanvas.art("paper"), left + 2, top + 2, 0, 0, PANEL_WIDTH - 4, panelHeight - 4, PAPER, PAPER);
        MapCanvas.frame(g, "minimap_frame", left, top, PANEL_WIDTH, panelHeight, 48, BORDER);
        g.drawString(font, title, left + (PANEL_WIDTH - font.width(title)) / 2, top + 13, INK, false);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        g.fill(gridLeft - 1, gridTop - 1, gridLeft + COLUMNS * CELL + 1, gridTop + rows * CELL + 1, 0x40241608);
        Entry hovered = entryAt(mouseX, mouseY);
        int at = firstRow * COLUMNS, end = Math.min(shownCount, at + rows * COLUMNS);
        for (int i = at; i < end; i++) {
            Entry entry = entries.get(shown[i]);
            int x = gridLeft + (i - at) % COLUMNS * CELL, y = gridTop + (i - at) / COLUMNS * CELL;
            if (entry.id.equals(current)) g.fill(x, y, x + CELL, y + CELL, 0xA0D2AC4E);
            if (entry == hovered) g.fill(x, y, x + CELL, y + CELL, 0x70FFF0B4);
            g.renderItem(entry.stack, x + 1, y + 1);
        }
        if (shownCount == 0) {
            Component empty = text("icon_empty");
            g.drawString(font, empty, gridLeft + (COLUMNS * CELL - font.width(empty)) / 2,
                    gridTop + (rows * CELL - font.lineHeight) / 2, INK, false);
        }
        bar(g);
        if (hovered != null) g.renderTooltip(font, hovered.stack.getHoverName(), mouseX, mouseY);
    }

    private void bar(GuiGraphics g) {
        int max = maxRow();
        if (max == 0) return;
        int x = barLeft(), height = rows * CELL;
        g.fill(x, gridTop, x + BAR, gridTop + height, 0xFF24160E);
        int thumb = Math.max(10, height * rows / (max + rows));
        int y = gridTop + (height - thumb) * firstRow / max;
        g.fill(x + 1, y, x + BAR - 1, y + thumb, 0xFFB08838);
    }

    @Override
    public void onClose() { minecraft.setScreen(form); }

    @Override
    public void tick() { form.tick(); }

    @Override
    public void removed() { form.releaseMapIfLeft(); }

    @Override
    public void resize(Minecraft minecraft, int width, int height) {
        form.resizeMapBehind(minecraft, width, height);
        super.resize(minecraft, width, height);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
