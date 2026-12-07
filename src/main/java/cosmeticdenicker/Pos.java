package cosmeticdenicker;

/** A point in the world. */
final class Pos {
    final double x, y, z;

    Pos(double x, double y, double z) {
        this.x = x;
        this.y = y;
        this.z = z;
    }

    /** Distance on the ground (x and z only). */
    double flat(Pos o) {
        double dx = x - o.x, dz = z - o.z;
        return Math.sqrt(dx * dx + dz * dz);
    }

    double dist(Pos o) {
        double dx = x - o.x, dy = y - o.y, dz = z - o.z;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    @Override public String toString() { return String.format(java.util.Locale.ROOT, "%.0f,%.0f,%.0f", x, y, z); }
}
