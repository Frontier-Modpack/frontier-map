package dev.carb.frontiermap.label;

public sealed interface LabelShape {
    double anchorX();
    double anchorZ();
    double minX();
    double minZ();
    double maxX();
    double maxZ();
    boolean reaches(double x, double z);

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
