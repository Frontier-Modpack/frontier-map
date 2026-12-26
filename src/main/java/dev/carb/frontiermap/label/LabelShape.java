package dev.carb.frontiermap.label;

/**
 * Where a name sits and where a player has to pass to learn it. Coordinates are block coordinates. The bounds include
 * the discovery reach, so the spatial index finds every label a position can unlock.
 */
public sealed interface LabelShape {
    double anchorX();
    double anchorZ();
    double minX();
    double minZ();
    double maxX();
    double maxZ();
    boolean reaches(double x, double z);

    /** A point with a discovery radius: peaks, places, mines and big zones kept as a centre and a range. */
    record Spot(double x, double z, double radius) implements LabelShape {
        public double anchorX() { return x; }
        public double anchorZ() { return z; }
        public double minX() { return x - radius; }
        public double minZ() { return z - radius; }
        public double maxX() { return x + radius; }
        public double maxZ() { return z + radius; }
        public boolean reaches(double px, double pz) {
            double dx = px - x, dz = pz - z;
            return dx * dx + dz * dz <= radius * radius;
        }
    }

    /** A rectangle: found when the player stands inside it (or within {@code margin} blocks of it). */
    record Zone(double west, double north, double east, double south, double anchorX, double anchorZ, double margin)
            implements LabelShape {
        public double minX() { return west - margin; }
        public double minZ() { return north - margin; }
        public double maxX() { return east + margin; }
        public double maxZ() { return south + margin; }
        public boolean reaches(double px, double pz) {
            return px >= minX() && px <= maxX() && pz >= minZ() && pz <= maxZ();
        }
    }

    /**
     * A line, for rivers and streets: found when the player comes within {@code reach} blocks of it. {@code width} is
     * how wide it is on the ground, in blocks: a name sits on a wide river and beside a narrow one.
     */
    record Trail(double[] xs, double[] zs, double reach, double width, double minX, double minZ, double maxX, double maxZ)
            implements LabelShape {
        static Trail of(double[] xs, double[] zs, double reach, double width) {
            double minX = Double.MAX_VALUE, minZ = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
            for (int i = 0; i < xs.length; i++) {
                minX = Math.min(minX, xs[i]); maxX = Math.max(maxX, xs[i]);
                minZ = Math.min(minZ, zs[i]); maxZ = Math.max(maxZ, zs[i]);
            }
            return new Trail(xs, zs, reach, width, minX - reach, minZ - reach, maxX + reach, maxZ + reach);
        }

        public int size() { return xs.length; }
        public double anchorX() { return (minX + maxX) / 2; }
        public double anchorZ() { return (minZ + maxZ) / 2; }

        public boolean reaches(double px, double pz) {
            if (px < minX || px > maxX || pz < minZ || pz > maxZ) return false;
            for (int i = 0; i < xs.length; i++) {
                double ax = xs[i], az = zs[i];
                double bx = i + 1 < xs.length ? xs[i + 1] : ax, bz = i + 1 < xs.length ? zs[i + 1] : az;
                double dx = bx - ax, dz = bz - az, len2 = dx * dx + dz * dz;
                double t = len2 == 0 ? 0 : Math.max(0, Math.min(1, ((px - ax) * dx + (pz - az) * dz) / len2));
                double ex = px - (ax + t * dx), ez = pz - (az + t * dz);
                if (ex * ex + ez * ez <= reach * reach) return true;
            }
            return false;
        }
    }
}
