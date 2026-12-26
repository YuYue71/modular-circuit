package tw.yuyue.modularcircuit.visual;

/**
 * Geometry of the inset frame drawn inside a marked block (explosion preview). Pure math so it can be tested
 * without a renderer. Corner index bits: 1 is the x side, 2 the y side, 4 the z side (0 = low, 1 = high).
 * Depends on: nothing. Used by: Painter.insetMarks.
 */
final class InsetBox {
    private InsetBox() {}

    /** Gap between the block surface and the frame, in blocks: the frame spans 0.68 of the block edge. */
    static final double INSET = .16;

    /** The 12 edges as corner index pairs: each pair differs in exactly one bit. */
    static final int[][] EDGES = edges();

    private static int[][] edges() {
        var out = new int[12][];
        int n = 0;
        for (int bit = 1; bit <= 4; bit <<= 1)
            for (int i = 0; i < 8; i++) if ((i & bit) == 0) out[n++] = new int[] {i, i | bit};
        return out;
    }

    /** {minX, minY, minZ, maxX, maxY, maxZ} of the frame of block (x, y, z), shrunk by inset on every side. */
    static double[] bounds(int x, int y, int z, double inset) {
        return new double[] {x + inset, y + inset, z + inset, x + 1 - inset, y + 1 - inset, z + 1 - inset};
    }

    /** One corner (see the bit layout above) of bounds as {x, y, z}. */
    static double[] corner(double[] bounds, int index) {
        return new double[] {bounds[(index & 1) == 0 ? 0 : 3], bounds[(index & 2) == 0 ? 1 : 4], bounds[(index & 4) == 0 ? 2 : 5]};
    }
}
