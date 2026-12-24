package dev.carb.frontiermap.terrain;

import net.minecraft.world.level.material.MapColor;

public final class PaperPalette {
    public static final int PAPER_RGB = 0xEEE4CE;
    private static final double OWN_COLOUR = 0.62;
    private static final int[] ABGR = build();

    private PaperPalette() {}

    public static int abgr(byte packed) {
        return ABGR[packed & 0xFF];
    }

    static int onPaper(int abgr) {
        int r = abgr & 0xFF;
        int g = abgr >> 8 & 0xFF;
        int b = abgr >> 16 & 0xFF;
        double light = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0;
        return 0xFF000000
                | mix(b, (PAPER_RGB & 0xFF) * light) << 16
                | mix(g, (PAPER_RGB >> 8 & 0xFF) * light) << 8
                | mix(r, (PAPER_RGB >> 16 & 0xFF) * light);
    }

    private static int mix(int own, double paper) {
        return (int) Math.round(own * OWN_COLOUR + paper * (1 - OWN_COLOUR));
    }

    private static int paperAbgr() {
        return 0xFF000000 | (PAPER_RGB & 0xFF) << 16 | PAPER_RGB & 0xFF00 | PAPER_RGB >> 16 & 0xFF;
    }

    private static int[] build() {
        int[] table = new int[256];
        int paper = paperAbgr();
        for (int packed = 0; packed < table.length; packed++)
            table[packed] = packed >> 2 == 0 ? paper : onPaper(MapColor.getColorFromPackedId(packed));
        return table;
    }
}
