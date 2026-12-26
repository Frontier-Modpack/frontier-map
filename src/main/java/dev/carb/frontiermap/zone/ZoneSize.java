package dev.carb.frontiermap.zone;

import java.util.Locale;

/**
 * How wide a zone is drawn for a hint: the vaguer the hint, the wider the area. The radius of the zone (or of the place
 * name) is multiplied by {@link #factor}, never below {@link #minimum} blocks.
 */
public enum ZoneSize {
    SMALL(0.6, 32),
    MEDIUM(1.0, 64),
    LARGE(2.0, 128);

    public final double factor;
    public final double minimum;

    ZoneSize(double factor, double minimum) {
        this.factor = factor;
        this.minimum = minimum;
    }

    public double apply(double radius) {
        return Math.max(minimum, radius * factor);
    }

    /** {@code small}, {@code medium} or {@code large}; anything else (also null or empty) is {@link #MEDIUM}. */
    public static ZoneSize byName(String name) {
        if (name == null) return MEDIUM;
        return switch (name.strip().toLowerCase(Locale.ROOT)) {
            case "small" -> SMALL;
            case "large" -> LARGE;
            default -> MEDIUM;
        };
    }

    public String id() { return name().toLowerCase(Locale.ROOT); }
}
