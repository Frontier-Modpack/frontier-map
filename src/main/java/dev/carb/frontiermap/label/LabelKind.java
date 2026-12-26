package dev.carb.frontiermap.label;

import java.util.Locale;

/**
 * The sort of place a name belongs to. Each kind carries its default look and the zoom levels (real screen pixels per
 * block; the map offers 0.25, 0.5, 1, 2, 4 and 8) where its names show. A label file can override the zoom range.
 */
public enum LabelKind {
    // Ink of a period map: dark sepia on a paper halo, no plate; size, spacing and colour set the hierarchy.
    // The town name goes before the building icons show (zoom 1), the places inside a named area only from zoom 2.
    //            rank  min   max  size  track  upper  italic lift  reach colour
    TOWN    (0, 0.25, 0.5, 1.2,  1, true,  false, 0.0, 80,  0xFF3A2A1A),
    REGION  (1, 0.25, 1.0, 1.25, 2, true,  false, 0.0, 120, 0xB0705A40),
    WATER   (2, 0.5,  8.0, 0.95, 0, false, false, 0.0, 24,  0xFF2E4A66),
    PEAK    (3, 0.5,  4.0, 0.9,  0, false, false, 0.0, 40,  0xFF5A4028),
    PLACE   (4, 1.0,  8.0, 0.85, 0, false, false, 0.0, 32,  0xFF3A2A1A),
    MINE    (5, 1.0,  8.0, 0.85, 0, false, false, 0.0, 32,  0xFF3A2A1A),
    DEPOSIT (6, 2.0,  8.0, 0.75, 0, false, false, 0.0, 24,  0xFF6A5640),
    RUIN    (7, 2.0,  8.0, 0.75, 0, false, false, 0.0, 24,  0xFF6A5640),
    STREET  (8, 4.0,  8.0, 0.75, 0, false, false, 0.6, 16,  0xFF5A5048);

    /** Draw order: a smaller rank is drawn first and wins an overlap. */
    public final int rank;
    public final double minZoom, maxZoom;
    /** Text scale on the map, and the extra pixels between letters (in font pixels) when the name is set in spaced capitals. */
    public final float scale;
    public final int tracking;
    public final boolean capitals, italic;
    /** How far a name along a path sits above the line, in text heights. */
    public final float lift;
    /** Blocks of discovery reach when a file gives no {@code radius}. */
    public final double reach;
    /** ARGB ink of the letters; the halo around them is always paper ({@code LabelPainter.HALO}). */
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
