package dev.carb.frontiermap.client;

import net.minecraft.util.Mth;
import net.neoforged.neoforge.common.ModConfigSpec;

/** Client choices made with the map keys, kept between sessions. Defaults match the pack's minimap. */
public final class MapSettings {
    private static final int[] MINIMAP_SPANS = {128, 256, 512, 1024};
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();
    private static final ModConfigSpec.BooleanValue MINIMAP_SHOWN =
            BUILDER.comment("Show the minimap.").define("minimapShown", true);
    private static final ModConfigSpec.IntValue MINIMAP_SPAN =
            BUILDER.comment("Blocks across the minimap: 128, 256, 512 or 1024.").defineInRange("minimapSpan", 256, 128, 1024);
    private static final ModConfigSpec.BooleanValue LABELS_SHOWN =
            BUILDER.comment("Write the names of the places found on the large map.").define("labelsShown", true);
    private static final ModConfigSpec.BooleanValue SIGHTS_SHOWN =
            BUILDER.comment("Show small signs in view for waypoints and wayposts.").define("sightsShown", true);
    public static final ModConfigSpec SPEC = BUILDER.build();

    private MapSettings() {}

    static boolean sightsShown() { return SIGHTS_SHOWN.get(); }

    static void toggleSights() {
        SIGHTS_SHOWN.set(!SIGHTS_SHOWN.get());
        SPEC.save();
    }

    static boolean minimapShown() { return MINIMAP_SHOWN.get(); }

    static boolean labelsShown() { return LABELS_SHOWN.get(); }

    static void toggleLabels() {
        LABELS_SHOWN.set(!LABELS_SHOWN.get());
        SPEC.save();
    }

    static void toggleMinimap() {
        MINIMAP_SHOWN.set(!MINIMAP_SHOWN.get());
        SPEC.save();
    }

    static int minimapSpan() { return MINIMAP_SPANS[spanIndex()]; }

    /** A positive step moves closer, so fewer blocks fit. */
    static void zoomMinimap(int step) {
        int next = Mth.clamp(spanIndex() - step, 0, MINIMAP_SPANS.length - 1);
        if (MINIMAP_SPANS[next] == MINIMAP_SPAN.get()) return;
        MINIMAP_SPAN.set(MINIMAP_SPANS[next]);
        SPEC.save();
    }

    /** The nearest allowed span, so a hand-edited value still works. */
    private static int spanIndex() {
        int span = MINIMAP_SPAN.get();
        for (int i = 0; i < MINIMAP_SPANS.length; i++)
            if (span <= MINIMAP_SPANS[i]) return i;
        return MINIMAP_SPANS.length - 1;
    }
}
