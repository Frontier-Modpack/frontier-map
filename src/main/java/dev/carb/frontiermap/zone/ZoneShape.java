package dev.carb.frontiermap.zone;

/**
 * The ground a zone covers: every block within {@code radius} of its core. The core is a point, a line (a river, a
 * street, a trail) or a rectangle. Block coordinates; immutable.
 */
public final class ZoneShape {
    private final double[] xs, zs;
    private final boolean rectangle;
    private final double radius;
    private final double minX, minZ, maxX, maxZ;

    private ZoneShape(double[] xs, double[] zs, boolean rectangle, double radius) {
        this.xs = xs;
        this.zs = zs;
        this.rectangle = rectangle;
        this.radius = Math.max(0, radius);
        double x0 = Double.MAX_VALUE, z0 = Double.MAX_VALUE, x1 = -Double.MAX_VALUE, z1 = -Double.MAX_VALUE;
        for (int i = 0; i < xs.length; i++) {
            x0 = Math.min(x0, xs[i]); x1 = Math.max(x1, xs[i]);
            z0 = Math.min(z0, zs[i]); z1 = Math.max(z1, zs[i]);
        }
        minX = x0 - this.radius; minZ = z0 - this.radius; maxX = x1 + this.radius; maxZ = z1 + this.radius;
    }

    public static ZoneShape circle(double x, double z, double radius) {
        return new ZoneShape(new double[]{x}, new double[]{z}, false, radius);
    }

    /** A line through these points (two at least), widened by {@code radius}. */
    public static ZoneShape line(double[] xs, double[] zs, double radius) {
        if (xs.length < 2 || xs.length != zs.length) throw new IllegalArgumentException("a path needs two points");
        return new ZoneShape(xs.clone(), zs.clone(), false, radius);
    }

    /** A rectangle (any two opposite corners), widened by {@code radius}. */
    public static ZoneShape rectangle(double x0, double z0, double x1, double z1, double radius) {
        return new ZoneShape(new double[]{Math.min(x0, x1), Math.max(x0, x1)},
                new double[]{Math.min(z0, z1), Math.max(z0, z1)}, true, radius);
    }

    /** The same core with another radius. */
    public ZoneShape withRadius(double next) {
        return new ZoneShape(xs, zs, rectangle, next);
    }

    public double radius() { return radius; }
    public double minX() { return minX; }
    public double minZ() { return minZ; }
    public double maxX() { return maxX; }
    public double maxZ() { return maxZ; }
    public double centerX() { return (minX + maxX) / 2; }
    public double centerZ() { return (minZ + maxZ) / 2; }

    /** Blocks from the core (0 on it or inside the rectangle); the zone is where this is at most {@link #radius}. */
    public double distanceToCore(double x, double z) {
        if (rectangle) {
            double dx = Math.max(0, Math.max(xs[0] - x, x - xs[1]));
            double dz = Math.max(0, Math.max(zs[0] - z, z - zs[1]));
            return Math.hypot(dx, dz);
        }
        if (xs.length == 1) return Math.hypot(x - xs[0], z - zs[0]);
        double best = Double.MAX_VALUE;
        for (int i = 1; i < xs.length; i++) {
            double ax = xs[i - 1], az = zs[i - 1], dx = xs[i] - ax, dz = zs[i] - az, len2 = dx * dx + dz * dz;
            double t = len2 == 0 ? 0 : Math.max(0, Math.min(1, ((x - ax) * dx + (z - az) * dz) / len2));
            best = Math.min(best, Math.hypot(x - ax - t * dx, z - az - t * dz));
        }
        return best;
    }

    public boolean contains(double x, double z) {
        return x >= minX && x <= maxX && z >= minZ && z <= maxZ && distanceToCore(x, z) <= radius;
    }
}
