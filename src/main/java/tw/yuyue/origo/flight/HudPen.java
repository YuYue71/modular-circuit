package tw.yuyue.origo.flight;

import java.util.Arrays;

/**
 * Draws the flight HUD's lines and letters as smooth vector strokes into plain vertex arrays (user request
 * 2026-12-31: a more immersive HUD). The game's font is a bitmap, which breaks up once it is tilted or scaled by a
 * fraction; strokes stay clean at any angle, so the HUD can sway, roll with the horizon and stand on tilted panels.
 *
 * Every stroke goes to three layers, drawn in order over all strokes: a dark halo, so it reads on a bright sky, a
 * soft glow in its color, and the line itself with edges one physical pixel soft (the HUD has no multisampling).
 * Coordinates are the game's scaled GUI pixels, y down, after the current transform. Four vertices make a quad.
 * Knows nothing of the game, so a layout can be drawn and checked outside it. Reused every frame; one thread only.
 * Used by: HudLayout (draws), FlightHud (uploads the layers).
 */
final class HudPen {
    /** One layer's vertices: x, y pairs and packed ARGB colors. */
    static final class Layer {
        float[] xy = new float[8192];
        int[] argb = new int[4096];
        int count;

        private void add(float x, float y, int color) {
            if (count == argb.length) {
                argb = Arrays.copyOf(argb, count * 2);
                xy = Arrays.copyOf(xy, count * 4);
            }
            xy[count * 2] = x;
            xy[count * 2 + 1] = y;
            argb[count++] = color;
        }
    }

    final Layer halo = new Layer(), glow = new Layer(), core = new Layer();
    /** The layers in drawing order. */
    final Layer[] layers = {halo, glow, core};

    static final int LEFT = 0, CENTER = 1, RIGHT = 2;
    /** Halo: how far it reaches past the line in GUI pixels at size 1, and its opacity. Glow likewise. */
    private static final float HALO_REACH = 1.9f, HALO_ALPHA = 0.62f, GLOW_REACH = 3.4f, GLOW_ALPHA = 0.22f;
    /** Longest a sharp corner may reach, in half line widths. */
    private static final float MITER = 1.5f;
    /** Letters under this height get no glow: it would only blur them, and it costs as many vertices again. */
    private static final float GLOW_TEXT = 6.2f;

    /** One physical pixel in GUI pixels. */
    private float px = 0.5f;
    /** Opacity of everything drawn, and the color split (GUI pixels) of a glitching display, 0 for none. */
    float alpha = 1.0f, split;
    /** Share of each text already decoded, 0 to 1, and a number that changes the runes of the rest. */
    float reveal = 1.0f;
    int scramble;

    // The transform: x' = a x + c y + tx, y' = b x + d y + ty.
    private float a, b, c, d, tx, ty;
    // On a tilted panel (tilt): what comes out above is then divided by 1 + kx x' + ky y' and put through this one.
    private boolean tilted;
    private float kx, ky, oa, ob, oc, od, ox, oy;
    private final float[][] saved = new float[8][15];
    /** The point last put through both, and how much its place on a panel is enlarged. */
    private float atX, atY, near = 1.0f;
    private int depth;
    /** Reach of the halo and glow of the stroke being drawn, 1 for lines and less for small letters; 0 for no glow. */
    private float haloSize = 1.0f, glowSize = 1.0f;

    private float[] sx = new float[256], sy = new float[256], nx = new float[256], ny = new float[256];
    /** The miter of each point, which the soft layers cut back: a halo stretched at a sharp corner looks like a spike. */
    private float[] miter = new float[256];
    private final float[] pts = new float[64];

    /** Starts a frame. pixel is one physical pixel in GUI pixels. */
    void begin(float pixel) {
        halo.count = glow.count = core.count = 0;
        px = pixel;
        alpha = reveal = 1.0f;
        split = 0.0f;
        depth = 0;
        a = d = 1.0f;
        b = c = tx = ty = 0.0f;
        tilted = false;
    }

    void save() {
        float[] s = saved[depth++];
        s[0] = a; s[1] = b; s[2] = c; s[3] = d; s[4] = tx; s[5] = ty;
        s[6] = tilted ? 1.0f : 0.0f;
        s[7] = kx; s[8] = ky; s[9] = oa; s[10] = ob; s[11] = oc; s[12] = od; s[13] = ox; s[14] = oy;
    }

    void restore() {
        float[] s = saved[--depth];
        a = s[0]; b = s[1]; c = s[2]; d = s[3]; tx = s[4]; ty = s[5];
        tilted = s[6] != 0.0f;
        kx = s[7]; ky = s[8]; oa = s[9]; ob = s[10]; oc = s[11]; od = s[12]; ox = s[13]; oy = s[14];
    }

    /**
     * From here on, until restore, draws on a panel standing in depth round the current origin: it recedes by kx for
     * each unit of x and by ky for each of y. Moves and turns after it happen on the panel. One panel at a time.
     */
    void tilt(float kx, float ky) {
        this.kx = kx;
        this.ky = ky;
        oa = a; ob = b; oc = c; od = d; ox = tx; oy = ty;
        a = d = 1.0f;
        b = c = tx = ty = 0.0f;
        tilted = true;
    }

    /** Puts a point through the transform into atX, atY and near. */
    private void put(float x, float y) {
        atX = a * x + c * y + tx;
        atY = b * x + d * y + ty;
        near = 1.0f;
        if (!tilted) return;
        near = 1.0f / Math.max(0.2f, 1.0f + kx * atX + ky * atY);
        float px = atX * near, py = atY * near;
        atX = oa * px + oc * py + ox;
        atY = ob * px + od * py + oy;
    }

    /** Stretches the x axis, for a panel unfolding. */
    void widen(float s) {
        a *= s; b *= s;
    }

    void move(float x, float y) {
        tx += a * x + c * y;
        ty += b * x + d * y;
    }

    void scale(float s) {
        a *= s; b *= s; c *= s; d *= s;
    }

    /** Turns clockwise on the screen, in radians. */
    void turn(float angle) {
        float co = (float) Math.cos(angle), si = (float) Math.sin(angle);
        float na = a * co + c * si, nb = b * co + d * si;
        c = c * co - a * si;
        d = d * co - b * si;
        a = na;
        b = nb;
    }

    /** Size of one unit after the transform. */
    private float unit() {
        return (float) Math.sqrt(Math.abs((a * d - b * c) * (tilted ? oa * od - ob * oc : 1.0f)));
    }

    void line(float x0, float y0, float x1, float y1, float width, int rgb, float alpha) {
        pts[0] = x0; pts[1] = y0; pts[2] = x1; pts[3] = y1;
        stroke(pts, 2, width, rgb, alpha, null, false);
    }

    private float[] scratch = new float[512];

    /** A scratch array for n points, good until the next call. */
    float[] big(int n) {
        if (scratch.length < n * 2) scratch = new float[n * 2];
        return scratch;
    }

    /**
     * A joined line through n points (x, y pairs) with mitered corners. fade, when given, is each point's own opacity;
     * closed joins the ends, whose last point must then repeat the first.
     */
    void stroke(float[] p, int n, float width, int rgb, float opacity, float[] fade, boolean closed) {
        opacity *= alpha;
        // Written so a NaN opacity draws nothing.
        if (n < 2 || !(opacity > 0.004f)) return;
        if (sx.length < n) {
            sx = new float[n]; sy = new float[n]; nx = new float[n]; ny = new float[n];
            miter = new float[n];
        }
        float scale = 1.0f;
        for (int i = 0; i < n; i++) {
            put(p[i * 2], p[i * 2 + 1]);
            if (i == 0) scale = near;
            sx[i] = atX;
            sy[i] = atY;
            // A point that left the numbers (a projection gone wrong) would smear across the screen.
            if (!(Math.abs(sx[i]) < 1e5f) || !(Math.abs(sy[i]) < 1e5f)) return;
        }
        for (int i = 0; i < n; i++) {
            int before = i > 0 ? i - 1 : closed ? n - 2 : 0, after = i < n - 1 ? i + 1 : closed ? 1 : n - 1;
            float ux = sx[i] - sx[before], uy = sy[i] - sy[before], vx = sx[after] - sx[i], vy = sy[after] - sy[i];
            float ul = (float) Math.hypot(ux, uy), vl = (float) Math.hypot(vx, vy);
            if (ul < 1e-5f) { ux = vx; uy = vy; ul = vl; }
            if (vl < 1e-5f) { vx = ux; vy = uy; vl = ul; }
            if (ul < 1e-5f) { nx[i] = 0; ny[i] = 0; miter[i] = 1.0f; continue; }
            ux /= ul; uy /= ul; vx /= vl; vy /= vl;
            float mx = -(uy + vy), my = ux + vx, ml = (float) Math.hypot(mx, my);
            if (ml < 1e-4f) { mx = -vy; my = vx; ml = 1.0f; }
            mx /= ml; my /= ml;
            float stretch = Math.min(MITER, 1.0f / Math.max(0.2f, mx * -vy + my * vx));
            miter[i] = stretch;
            nx[i] = mx * stretch;
            ny[i] = my * stretch;
        }
        float unit = unit() * scale, w = width * unit;
        // Thinner than a pixel: a pixel wide and fainter instead, so it does not break up.
        float thin = Math.min(1.0f, w / px);
        float half = Math.max(w, px) * 0.5f;
        band(halo, n, 0.0f, half + HALO_REACH * unit * haloSize, 0x04101C, opacity * thin * HALO_ALPHA, fade, 0.0f);
        if (glowSize > 0.0f)
            band(glow, n, 0.0f, half + GLOW_REACH * unit * glowSize, rgb, opacity * thin * GLOW_ALPHA, fade, 0.0f);
        if (!closed) {
            cap(halo, 0, 1, half + HALO_REACH * unit * haloSize, 0x04101C, opacity * thin * HALO_ALPHA, fade);
            cap(halo, n - 1, n - 2, half + HALO_REACH * unit * haloSize, 0x04101C, opacity * thin * HALO_ALPHA, fade);
            if (glowSize > 0.0f) {
                cap(glow, 0, 1, half + GLOW_REACH * unit * glowSize, rgb, opacity * thin * GLOW_ALPHA, fade);
                cap(glow, n - 1, n - 2, half + GLOW_REACH * unit * glowSize, rgb, opacity * thin * GLOW_ALPHA, fade);
            }
        }
        if (split > 0.02f) {
            band(glow, n, 0.0f, half + px * 0.5f, 0xFF3355, opacity * thin * 0.7f, fade, -split);
            band(glow, n, 0.0f, half + px * 0.5f, 0x22E5FF, opacity * thin * 0.7f, fade, split);
        }
        band(core, n, Math.max(0.0f, half - px * 0.5f), half + px * 0.5f, rgb, opacity * thin, fade, 0.0f);
    }

    /**
     * The band of a stroke in one layer: full from -in to in across the line, fading to nothing at out. With in 0 it
     * peaks at the middle and takes two quads instead of three.
     */
    private void band(Layer l, int n, float in, float out, int rgb, float opacity, float[] fade, float shift) {
        for (int i = 0; i + 1 < n; i++) {
            int c0 = color(rgb, opacity * (fade == null ? 1.0f : fade[i]));
            int c1 = color(rgb, opacity * (fade == null ? 1.0f : fade[i + 1]));
            if ((c0 | c1) >>> 24 == 0) continue;
            side(l, i, shift, -out, 0, -in, 0xFF, c0, c1);
            if (in > 0.0f) side(l, i, shift, -in, 0xFF, in, 0xFF, c0, c1);
            side(l, i, shift, in, 0xFF, out, 0, c0, c1);
        }
    }

    /** Rounds a halo or glow off past an open end i, away from its neighbor point: fading from the end outward, one quad. */
    private void cap(Layer l, int i, int neighbor, float out, int rgb, float opacity, float[] fade) {
        int on = color(rgb, opacity * (fade == null ? 1.0f : fade[i])), off = on & 0xFFFFFF;
        float dx = sx[i] - sx[neighbor], dy = sy[i] - sy[neighbor], len = (float) Math.hypot(dx, dy);
        if (on >>> 24 == 0 || len < 1e-5f) return;
        l.add(sx[i], sy[i], on);
        l.add(sx[i] + nx[i] * out, sy[i] + ny[i] * out, off);
        l.add(sx[i] + dx / len * out, sy[i] + dy / len * out, off);
        l.add(sx[i] - nx[i] * out, sy[i] - ny[i] * out, off);
    }

    /** One quad of a band between points i and i + 1; f0 and f1 are 0xFF for full opacity or 0 for none. */
    private void side(Layer l, int i, float shift, float o0, int f0, float o1, int f1, int c0, int c1) {
        int j = i + 1;
        float a0 = o0, a1 = o1, b0 = o0, b1 = o1;
        if (l != core) {
            float ki = Math.min(1.0f, 1.15f / miter[i]), kj = Math.min(1.0f, 1.15f / miter[j]);
            a0 *= ki; a1 *= ki; b0 *= kj; b1 *= kj;
        }
        l.add(sx[i] + nx[i] * a0 + shift, sy[i] + ny[i] * a0, f0 == 0 ? c0 & 0xFFFFFF : c0);
        l.add(sx[i] + nx[i] * a1 + shift, sy[i] + ny[i] * a1, f1 == 0 ? c0 & 0xFFFFFF : c0);
        l.add(sx[j] + nx[j] * b1 + shift, sy[j] + ny[j] * b1, f1 == 0 ? c1 & 0xFFFFFF : c1);
        l.add(sx[j] + nx[j] * b0 + shift, sy[j] + ny[j] * b0, f0 == 0 ? c1 & 0xFFFFFF : c1);
    }

    /**
     * Fills a four cornered shape, its corners in order round it, with one opacity at the first two and another at the
     * last two. dark puts it under everything, else it glows in its color over the halos.
     */
    void fill(float x0, float y0, float x1, float y1, float x2, float y2, float x3, float y3, int rgb, float from, float to,
            boolean dark) {
        Layer l = dark ? halo : glow;
        int first = color(rgb, from * alpha), last = color(rgb, to * alpha);
        if ((first | last) >>> 24 == 0) return;
        put(x0, y0); l.add(atX, atY, first);
        put(x1, y1); l.add(atX, atY, first);
        put(x2, y2); l.add(atX, atY, last);
        put(x3, y3); l.add(atX, atY, last);
    }

    private static int color(int rgb, float opacity) {
        int o = Math.round(Math.max(0.0f, Math.min(1.0f, opacity)) * 255.0f);
        return o << 24 | rgb & 0xFFFFFF;
    }

    // ---------------------------------------------------------------- letters

    /**
     * The letters as strokes on a grid 4 wide and 6 high: two digits a point (x, y), a space between strokes. Capitals,
     * digits and the signs the HUD uses; anything else is left blank.
     */
    private static final String[][] GLYPHS = new String[128][];
    private static void glyph(char ch, String strokes) { GLYPHS[ch] = strokes.split(" "); }
    static {
        glyph('0', "011030414536160501");
        glyph('1', "112026");
        glyph('2', "0110304142050646");
        glyph('3', "01103041423313 334445361605");
        glyph('4', "300444 3236");
        glyph('5', "4000033344453606");
        glyph('6', "30100105163645443303");
        glyph('7', "00404116");
        glyph('8', "13020110304142331304051636454433");
        glyph('9', "16364541301001021343");
        glyph('A', "0602204246 0444");
        glyph('B', "0333424130000636454433");
        glyph('C', "4130100105163645");
        glyph('D', "00304145360600");
        glyph('E', "40000646 0333");
        glyph('F', "400006 0333");
        glyph('G', "41301001051636454323");
        glyph('H', "0006 4046 0343");
        glyph('I', "2026");
        glyph('J', "4045361605");
        glyph('K', "0006 400346");
        glyph('L', "000646");
        glyph('M', "0600234046");
        glyph('N', "06004640");
        glyph('O', "011030414536160501");
        glyph('P', "06003041423303");
        glyph('Q', "011030414536160501 3446");
        glyph('R', "06003041423303 2346");
        glyph('S', "413010010213334445361605");
        glyph('T', "0040 2026");
        glyph('U', "000516364540");
        glyph('V', "002640");
        glyph('W', "0016233640");
        glyph('X', "0046 4006");
        glyph('Y', "002340 2326");
        glyph('Z', "00400646");
        glyph('-', "0343");
        glyph('+', "0343 2125");
        glyph('.', "2526");
        glyph(',', "252617");
        glyph('/', "4006");
        glyph('%', "4006 0010110100 3545463635");
    }
    /** Runes of the HUD's own made-up script, on the same grid: 'a' to 'j' are its digits 0 to 9, 'k' to 'p' more signs. */
    static final int RUNES = 16;
    static {
        glyph('a', "2042240220 2426");
        glyph('b', "0003264340 2023");
        glyph('c', "40020446 2343");
        glyph('d', "00424406 0323");
        glyph('e', "2026 012341");
        glyph('f', "2026 052345");
        glyph('g', "0040 062346 2023");
        glyph('h', "032043 052645");
        glyph('i', "1016 3036 0343");
        glyph('j', "200323 234326");
        glyph('k', "0006264640 2224");
        glyph('l', "0343 2002 2646");
        glyph('m', "012041 2024 0646");
        glyph('n', "0046 4124 0225");
        glyph('o', "2042240220 0646");
        glyph('p', "400313 330643");
    }

    /** The rune for any number, for signs that only decorate. */
    static char rune(int n) { return (char) ('a' + Math.floorMod(n, RUNES)); }

    /** A number's digits in the script, without its sign. */
    static String runes(long n) {
        char[] s = Long.toString(Math.abs(n)).toCharArray();
        for (int i = 0; i < s.length; i++) if (s[i] >= '0' && s[i] <= '9') s[i] += 'a' - '0';
        return new String(s);
    }

    /** Width of a letter and the gap after it, in grid units. */
    private static final float WIDE = 4.0f, GAP = 1.9f;

    /** Room a letter takes on the grid; digits all the same, so a running number does not jitter. */
    private static float advance(char ch) {
        return ch == '.' || ch == ',' ? 2.2f : ch == ' ' ? 3.2f : ch == 'I' ? 2.6f : WIDE + GAP;
    }

    /** Width of a text at a height; spacing is extra room after each letter, in units. */
    static float width(String s, float height, float spacing) {
        float w = 0.0f, u = height / 6.0f;
        for (int i = 0; i < s.length(); i++) w += advance(s.charAt(i)) * u + spacing;
        return s.isEmpty() ? 0.0f : w - GAP * u - spacing;
    }

    float text(String s, float x, float y, float height, int align, int rgb, float alpha) {
        return text(s, x, y, height, align, rgb, alpha, 0.0f);
    }

    /** A line of text with its top at y; returns its width. With reveal under 1 it decodes from runes, left to right. */
    float text(String s, float x, float y, float height, int align, int rgb, float alpha, float spacing) {
        float w = width(s, height, spacing), u = height / 6.0f;
        float at = align == LEFT ? x : align == RIGHT ? x - w : x - w * 0.5f;
        haloSize = Math.max(0.55f, Math.min(1.0f, height / 11.0f));
        glowSize = height < GLOW_TEXT ? 0.0f : haloSize;
        int typed = reveal >= 1.0f ? s.length() : (int) (reveal * (s.length() + 1));
        for (int i = 0; i < s.length() && reveal > 0.0f; i++) {
            char ch = s.charAt(i);
            float room = advance(ch);
            // What is not decoded yet stands there as runes that keep changing.
            boolean coded = i >= typed && reveal < 1.0f && ch != ' ';
            if (coded) ch = rune(scramble * 7 + i * 5 + s.hashCode());
            String[] strokes = ch < 128 ? GLYPHS[ch] : null;
            // Narrow signs sit in the middle of their room, the grid's column 2.
            float shift = room < WIDE + GAP && !coded ? (room - GAP) * 0.5f - 2.0f : 0.0f;
            if (strokes != null) for (String st : strokes) {
                int n = st.length() / 2;
                for (int k = 0; k < n; k++) {
                    pts[k * 2] = at + (st.charAt(k * 2) - '0' + shift) * u;
                    pts[k * 2 + 1] = y + (st.charAt(k * 2 + 1) - '0') * u;
                }
                boolean loop = n > 3 && st.startsWith(st.substring(st.length() - 2));
                stroke(pts, n, Math.max(0.75f, height * 0.105f), rgb, coded ? alpha * 0.6f : alpha, null, loop);
            }
            at += room * u + spacing;
        }
        haloSize = glowSize = 1.0f;
        return w;
    }
}
