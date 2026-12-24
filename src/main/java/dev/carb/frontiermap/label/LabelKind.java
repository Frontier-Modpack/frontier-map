package dev.carb.frontiermap.label;

import java.util.Locale;

public enum LabelKind {
    TOWN    (0, 0.25, 0.5, 1.2,  1, true,  false, 0.0, 80,  0xFF3A2A1A),
    REGION  (1, 0.25, 1.0, 1.25, 2, true,  false, 0.0, 120, 0xB0705A40),
    WATER   (2, 0.5,  8.0, 0.95, 0, false, false, 0.0, 24,  0xFF2E4A66),
    PEAK    (3, 0.5,  4.0, 0.9,  0, false, false, 0.0, 40,  0xFF5A4028),
    PLACE   (4, 1.0,  8.0, 0.85, 0, false, false, 0.0, 32,  0xFF3A2A1A),
    MINE    (5, 1.0,  8.0, 0.85, 0, false, false, 0.0, 32,  0xFF3A2A1A),
    DEPOSIT (6, 2.0,  8.0, 0.75, 0, false, false, 0.0, 24,  0xFF6A5640),
    RUIN    (7, 2.0,  8.0, 0.75, 0, false, false, 0.0, 24,  0xFF6A5640),
    STREET  (8, 4.0,  8.0, 0.75, 0, false, false, 0.6, 16,  0xFF5A5048);

    public final int rank;
    public final double minZoom, maxZoom;
    public final float scale;
    public final int tracking;
    public final boolean capitals, italic;
    public final float lift;
    public final double reach;
    public final int colour;

    LabelKind(int rank, double minZoom, double maxZoom, double scale, int tracking, boolean capitals, boolean italic,
              double lift, double reach, int colour) {
        this.rank = rank; this.minZoom = minZoom; this.maxZoom = maxZoom; this.scale = (float) scale;
        this.tracking = tracking; this.capitals = capitals; this.italic = italic;
        this.lift = (float) lift; this.reach = reach; this.colour = colour;
    }

    public static LabelKind byName(String name) {
        try {
            return valueOf(name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
