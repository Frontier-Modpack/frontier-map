package dev.carb.frontiermap.label;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/** One name on the large map. Immutable apart from the index's dedupe stamp. */
public final class MapLabel {
    private final ResourceLocation id;
    private final LabelKind kind;
    private final Component text;
    private final ResourceLocation dimension;
    private final LabelShape shape;
    private final double minZoom, maxZoom;
    private final boolean byApi, needsSource;
    private final java.util.List<String> requires;
    /** Draw order, set by the index: kind rank first, then the id. */
    private int order;
    /** Scratch for {@link LabelIndex#collect}: the last query that listed this label. */
    int stamp;

    MapLabel(ResourceLocation id, LabelKind kind, Component text, ResourceLocation dimension, LabelShape shape,
             double minZoom, double maxZoom, boolean byApi, boolean needsSource,
             java.util.List<String> requires) {
        this.requires = java.util.List.copyOf(requires);
        this.id = id; this.kind = kind; this.text = text; this.dimension = dimension; this.shape = shape;
        this.minZoom = minZoom; this.maxZoom = maxZoom; this.byApi = byApi; this.needsSource = needsSource;
    }

    /** True when walking through the place does not find the name: only {@code FrontierMapApi#revealLabel} does. */
    public boolean revealedByApi() { return byApi; }

    /**
     * True for {@code "learn": "source"}: walking there shows only a «?»; the name itself comes from what the player
     * hears or reads ({@code FrontierMapApi#learnLabels}).
     */
    public boolean needsSource() { return needsSource; }

    /** Flags that must all be set ({@code FrontierMapApi#setBuiltFlags}) before the label exists on the map; empty: always. */
    public java.util.List<String> requires() { return requires; }

    public ResourceLocation id() { return id; }
    public LabelKind kind() { return kind; }
    public Component text() { return text; }
    public ResourceLocation dimension() { return dimension; }
    public LabelShape shape() { return shape; }
    public int order() { return order; }
    void setOrder(int order) { this.order = order; }

    /** Whether the name shows at this many real pixels per block. */
    public boolean showsAt(double pixelsPerBlock) {
        return pixelsPerBlock >= minZoom - 1e-3 && pixelsPerBlock <= maxZoom + 1e-3;
    }
}
