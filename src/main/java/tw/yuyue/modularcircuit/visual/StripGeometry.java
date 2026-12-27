package tw.yuyue.modularcircuit.visual;

/**
 * Geometry of Painter's camera-facing line strips and glow halos, on plain numbers (2.2). Painter drew every line
 * through immutable Vec3d math, about twenty short-lived vectors a line, which made line-heavy overlays (light
 * levels, spawn proofing, update ranges) allocate several hundred KB a frame. These functions do the same arithmetic
 * in the same order, so the vertices are bit for bit those of the Vec3d version, and write them into a caller's
 * buffer instead of new objects.
 *
 * All points are camera-relative (world minus eye). A buffer holds x, y, z per vertex.
 * Depends on nothing; used by Painter on the render thread. Pure, so the private unit tests compare it with the
 * former Vec3d code.
 */
final class StripGeometry {
    private StripGeometry() {}

    /** Vertices strip() writes. */
    static final int STRIP = 4;

    /**
     * Which halo vertices carry the full tint (true) or its transparent version (false), in the order halo() writes
     * them: the 8 side vertices, then the 16 of the two end caps when capped.
     */
    static final boolean[] HALO_SOLID = {
            false, false, true, true, true, true, false, false,
            false, false, false, true, true, false, false, false,
            false, false, true, false, false, true, false, false};

    /**
     * The strip's side direction: the unit normal of the plane through the eye, a and b (a x b normalized), into
     * out[0..2]. Returns false when a, b and the eye are in line (|a x b|^2 below 1e-16), where nothing is drawn.
     * Like Vec3d.normalize, a normal shorter than 1e-4 becomes zero: such a strip still emits its vertices, all on
     * the line (invisible), exactly as before.
     */
    static boolean normal(double ax, double ay, double az, double bx, double by, double bz, double[] out) {
        double nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx;
        if (nx * nx + ny * ny + nz * nz < 1e-16) return false;
        double d = Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (d < 1.0E-4) { out[0] = 0; out[1] = 0; out[2] = 0; }
        else { out[0] = nx / d; out[1] = ny / d; out[2] = nz / d; }
        return true;
    }

    /** Half the strip width at p (camera-relative), in world units: about 0.0016 rad of view each side per width unit. */
    static double half(double px, double py, double pz, double width) {
        return Math.max(.0001, Math.sqrt(px * px + py * py + pz * pz) * .0016 * width);
    }

    /**
     * How far a cap reaches along the line at p so that on screen it is half the strip width: more for a line seen
     * at a slant, at most twice that for one pointing nearly at the eye. along is a unit vector.
     */
    static double cap(double px, double py, double pz, double ux, double uy, double uz, double width) {
        double len = Math.sqrt(px * px + py * py + pz * pz);
        double sin;
        if (len < 1e-9) sin = 1;
        else {
            double k = 1 / len, qx = px * k, qy = py * k, qz = pz * k;
            double cx = uy * qz - uz * qy, cy = uz * qx - ux * qz, cz = ux * qy - uy * qx;
            sin = Math.sqrt(cx * cx + cy * cy + cz * cz);
        }
        return half(px, py, pz, width) / Math.max(.5, sin);
    }

    /**
     * The four corners of the strip from a to b with side direction n (from normal()), into out[0..11]: +side at a,
     * +side at b, -side at b, -side at a. Capped strips first reach half their width past both ends along the line.
     */
    static void strip(double ax, double ay, double az, double bx, double by, double bz, double[] n, double width,
                      boolean capped, double[] out) {
        if (capped) {
            double dx = bx - ax, dy = by - ay, dz = bz - az;
            double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (len > 1e-9) {
                double k = 1 / len, ux = dx * k, uy = dy * k, uz = dz * k;
                // b's reach is measured at the original b, as the Vec3d version did.
                double ca = cap(ax, ay, az, ux, uy, uz, width), cb = cap(bx, by, bz, ux, uy, uz, width);
                ax = ax - ux * ca; ay = ay - uy * ca; az = az - uz * ca;
                bx = bx + ux * cb; by = by + uy * cb; bz = bz + uz * cb;
            }
        }
        double ha = half(ax, ay, az, width), hb = half(bx, by, bz, width);
        double sx = n[0] * ha, sy = n[1] * ha, sz = n[2] * ha;
        double ex = n[0] * hb, ey = n[1] * hb, ez = n[2] * hb;
        put(out, 0, ax + sx, ay + sy, az + sz);
        put(out, 1, bx + ex, by + ey, bz + ez);
        put(out, 2, bx - ex, by - ey, bz - ez);
        put(out, 3, ax - sx, ay - sy, az - sz);
    }

    /**
     * A halo around the line from a to b: full tint along the line, fading to transparent at its sides and, when
     * capped, past its ends. Writes 8 vertices, or 24 when capped (and the line is longer than 1e-9), into out and
     * returns how many; HALO_SOLID tells which take the full tint. Quads keep strip()'s vertex order.
     */
    static int halo(double ax, double ay, double az, double bx, double by, double bz, double[] n, double width,
                    boolean capped, double[] out) {
        double ha = half(ax, ay, az, width), hb = half(bx, by, bz, width);
        double sax = n[0] * ha, say = n[1] * ha, saz = n[2] * ha;
        double sbx = n[0] * hb, sby = n[1] * hb, sbz = n[2] * hb;
        put(out, 0, ax + sax, ay + say, az + saz); put(out, 1, bx + sbx, by + sby, bz + sbz);
        put(out, 2, bx, by, bz); put(out, 3, ax, ay, az);
        put(out, 4, ax, ay, az); put(out, 5, bx, by, bz);
        put(out, 6, bx - sbx, by - sby, bz - sbz); put(out, 7, ax - sax, ay - say, az - saz);
        if (!capped) return 8;
        double dx = bx - ax, dy = by - ay, dz = bz - az;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-9) return 8;
        double k = 1 / len, ux = dx * k, uy = dy * k, uz = dz * k;
        double ca = -cap(ax, ay, az, ux, uy, uz, width), cb = cap(bx, by, bz, ux, uy, uz, width);
        double eax = ux * ca, eay = uy * ca, eaz = uz * ca;
        double ebx = ux * cb, eby = uy * cb, ebz = uz * cb;
        // b+sb and friends are summed in the Vec3d version's order: (b + sb) + eb.
        double bpx = bx + sbx, bpy = by + sby, bpz = bz + sbz, bmx = bx - sbx, bmy = by - sby, bmz = bz - sbz;
        double apx = ax + sax, apy = ay + say, apz = az + saz, amx = ax - sax, amy = ay - say, amz = az - saz;
        put(out, 8, bpx, bpy, bpz); put(out, 9, bpx + ebx, bpy + eby, bpz + ebz);
        put(out, 10, bx + ebx, by + eby, bz + ebz); put(out, 11, bx, by, bz);
        put(out, 12, bx, by, bz); put(out, 13, bx + ebx, by + eby, bz + ebz);
        put(out, 14, bmx + ebx, bmy + eby, bmz + ebz); put(out, 15, bmx, bmy, bmz);
        put(out, 16, apx + eax, apy + eay, apz + eaz); put(out, 17, apx, apy, apz);
        put(out, 18, ax, ay, az); put(out, 19, ax + eax, ay + eay, az + eaz);
        put(out, 20, ax + eax, ay + eay, az + eaz); put(out, 21, ax, ay, az);
        put(out, 22, amx, amy, amz); put(out, 23, amx + eax, amy + eay, amz + eaz);
        return 24;
    }

    private static void put(double[] out, int i, double x, double y, double z) {
        out[3 * i] = x; out[3 * i + 1] = y; out[3 * i + 2] = z;
    }
}
