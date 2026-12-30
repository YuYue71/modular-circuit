package tw.yuyue.origo.flight;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;

/**
 * Textures of the Elytra experience, computed once on first use instead of shipped as files: the plume head glow,
 * the streaky plume tail (tileable noise wisps with faint sparkles), the vapor cone cloud, a soft glow strip for
 * contrails, rings and diamonds, and the HUD gauge ring. All have soft edges that fade to zero alpha, so no hard
 * outline shows; they are linear filtered without mipmaps.
 * The plume tail, the plume head and the glow strip are cyan tinted, made for the blue plume. With trail_color on
 * the vertex color is the star color, and a tint multiplied by it shifts the hue: the coma's (0.55, 0.85, 1) times
 * the yellow (1, 0.88, 0.30) is (0.55, 0.75, 0.30), green (user report 2026-12-30: a green flash at every firework
 * at high speed, when the push swells the plume). So each of the three also has a gray copy of the same luminance
 * (gray()), which the star-colored passes draw with; everything else keeps the tinted ones.
 * The refraction noise (refractGlId) is no picture: FlightGl's refraction pass reads its channels as numbers, two
 * smooth tileable noises for the bend (red, green), a finer one (blue) and a soft edge across the strip (alpha).
 * Depends on: Minecraft's dynamic textures (TextureManager.registerDynamicTexture). Render thread only.
 */
public final class FlightTextures {

    private static NativeImageBackedTexture cometComaObj;
    private static NativeImageBackedTexture cometTailObj;
    private static NativeImageBackedTexture vaporCloudObj;
    private static NativeImageBackedTexture softGlowObj;
    private static NativeImageBackedTexture cometComaGray;
    private static NativeImageBackedTexture cometTailGray;
    private static NativeImageBackedTexture softGlowGray;
    private static NativeImageBackedTexture refractNoise;
    private static Identifier hudRingId;
    private static boolean initialized = false;

    public static void ensureInitialized() {
        if (initialized) {
            return;
        }
        initialized = true;
        MinecraftClient client = MinecraftClient.getInstance();

        cometComaObj = registerTex(client, "origo_flight_coma", generateCometComaTexture(256, 256));
        cometTailObj = registerTex(client, "origo_flight_tail", generateCometTailTexture(256, 256));
        vaporCloudObj = registerTex(client, "origo_flight_vapor", generateVaporTexture(256, 256));
        softGlowObj = registerTex(client, "origo_flight_glow", generateSoftGlowTexture(128, 128));
        // Generated again rather than copied: the generators are deterministic, and the tinted image now belongs
        // to its texture.
        cometComaGray = registerTex(client, "origo_flight_coma_gray", gray(generateCometComaTexture(256, 256)));
        cometTailGray = registerTex(client, "origo_flight_tail_gray", gray(generateCometTailTexture(256, 256)));
        softGlowGray = registerTex(client, "origo_flight_glow_gray", gray(generateSoftGlowTexture(128, 128)));
        refractNoise = registerTex(client, "origo_flight_refract", generateRefractNoise(128, 128));
        NativeImageBackedTexture ringTex = new NativeImageBackedTexture(generateHudRingTexture(128, 128));
        ringTex.setFilter(true, false);
        hudRingId = client.getTextureManager().registerDynamicTexture("origo_flight_hud_ring", ringTex);
    }

    public static Identifier hudRing() {
        ensureInitialized();
        return hudRingId;
    }

    /** The plume head; gray for a star-colored draw (neutral), so the tint does not shift the star color. */
    public static int comaGlId(boolean neutral) {
        ensureInitialized();
        return (neutral ? cometComaGray : cometComaObj).getGlId();
    }

    /** The plume tail; gray for a star-colored draw (neutral). */
    public static int cometTailGlId(boolean neutral) {
        ensureInitialized();
        return (neutral ? cometTailGray : cometTailObj).getGlId();
    }

    /** The glow strip; gray for a star-colored draw (neutral). */
    public static int glowGlId(boolean neutral) {
        ensureInitialized();
        return (neutral ? softGlowGray : softGlowObj).getGlId();
    }

    /** The refraction pass's noise (Mach cone, heat haze); it repeats, so its coordinates may run on. */
    public static int refractGlId() {
        ensureInitialized();
        return refractNoise.getGlId();
    }

    public static int vaporGlId() {
        ensureInitialized();
        return vaporCloudObj.getGlId();
    }

    private static NativeImageBackedTexture registerTex(MinecraftClient client, String name, NativeImage image) {
        NativeImageBackedTexture tex = new NativeImageBackedTexture(image);
        tex.setFilter(true, false);
        client.getTextureManager().registerDynamicTexture(name, tex);
        return tex;
    }

    /**
     * Pure silky radial glow for the comet head (coma).
     * Guaranteed 0 alpha at edges -> zero hard circle outline!
     */
    private static NativeImage generateCometComaTexture(int w, int h) {
        NativeImage img = new NativeImage(NativeImage.Format.RGBA, w, h, false);
        for (int y = 0; y < h; y++) {
            double ny = ((double) y / (h - 1)) * 2.0 - 1.0;
            for (int x = 0; x < w; x++) {
                double nx = ((double) x / (w - 1)) * 2.0 - 1.0;
                double r = Math.sqrt(nx * nx + ny * ny);
                double edgeFade = 1.0 - smoothstep(0.65, 1.0, r);
                double core = Math.exp(-r * r * 14.0);
                double mid = Math.exp(-r * r * 4.5) * 0.62;
                double halo = Math.exp(-r * r * 1.8) * 0.28;
                double intensity = clamp01(core + mid + halo) * edgeFade;

                int a = (int) Math.round(intensity * 255.0);
                int cr = (int) Math.round(clamp01(0.55 + 0.45 * core) * 255.0);
                int cg = (int) Math.round(clamp01(0.85 + 0.15 * core) * 255.0);
                img.setColor(x, y, packAbgr(cr, cg, 255, a));
            }
        }
        return img;
    }

    /**
     * Feathery, multi-filament comet tail texture:
     * U tiles seamlessly along the tail length; V goes across ribbon width (0..1, 0.5 = bright spine).
     * Includes delicate wispy streaks and subtle glowing stardust speckles.
     */
    private static NativeImage generateCometTailTexture(int w, int h) {
        NativeImage img = new NativeImage(NativeImage.Format.RGBA, w, h, false);
        for (int y = 0; y < h; y++) {
            double v = (double) y / (h - 1);
            double dy = v * 2.0 - 1.0; // -1..1 across ribbon width
            double dist = Math.abs(dy);

            double coreProfile = Math.exp(-dy * dy * 11.0);
            double featherProfile = Math.exp(-dy * dy * 2.6) * (1.0 - smoothstep(0.72, 1.0, dist));

            for (int x = 0; x < w; x++) {
                double u = (double) x / w;

                // Long wispy filaments stretched along U (flight path)
                double wisp1 = tileableNoise(u * 3.0, v * 14.0, 3, 14, 19);
                double wisp2 = tileableNoise(u * 6.0, v * 28.0, 6, 28, 61);
                double wisp3 = tileableNoise(u * 12.0, v * 52.0, 12, 52, 103);
                double wisps = wisp1 * 0.50 + wisp2 * 0.32 + wisp3 * 0.18;

                // Subtle fine stardust sparkles scattered in the feathery outer tail
                double dustHash = hash2(x * 3, y * 3, 211);
                double sparkle = (dustHash > 0.992) ? 0.65 * featherProfile : 0.0;

                double body = coreProfile * (0.65 + 0.35 * wisps)
                        + featherProfile * Math.pow(clamp01(wisps), 1.35) * 0.85
                        + sparkle;

                double alpha = clamp01(body) * (1.0 - smoothstep(0.80, 1.0, dist));
                int a = (int) Math.round(alpha * 255.0);
                int r = (int) Math.round(clamp01(0.72 + 0.28 * coreProfile + sparkle) * 255.0);
                int g = (int) Math.round(clamp01(0.86 + 0.14 * coreProfile + sparkle) * 255.0);
                img.setColor(x, y, packAbgr(r, g, 255, a));
            }
        }
        return img;
    }

    /**
     * Soft multi-octave condensation cloud texture with smooth axial feathering at V=0 and V=1.
     */
    private static NativeImage generateVaporTexture(int w, int h) {
        NativeImage img = new NativeImage(NativeImage.Format.RGBA, w, h, false);
        for (int y = 0; y < h; y++) {
            double v = (double) y / (h - 1);
            double edgeIn = smoothstep(0.0, 0.24, v);
            double edgeOut = 1.0 - smoothstep(0.32, 1.0, v);
            double axialMask = edgeIn * edgeOut;

            for (int x = 0; x < w; x++) {
                double u = (double) x / w;

                double n1 = tileableNoise(u * 8.0, v * 5.0, 8, 5, 11);
                double n2 = tileableNoise(u * 16.0, v * 10.0, 16, 10, 37);
                double n3 = tileableNoise(u * 32.0, v * 20.0, 32, 20, 71);
                double cloud = n1 * 0.55 + n2 * 0.30 + n3 * 0.15;

                double density = axialMask * (0.42 + 0.58 * smoothstep(0.22, 0.82, cloud));
                int a = (int) Math.round(clamp01(density) * 255.0);
                int c = (int) Math.round(clamp01(0.88 + 0.12 * cloud) * 255.0);
                img.setColor(x, y, packAbgr(c, Math.min(255, c + 6), 255, a));
            }
        }
        return img;
    }

    /**
     * Smooth Gaussian radial/axial glow strip for Mach rings, shockwaves, and wingtip contrails.
     */
    private static NativeImage generateSoftGlowTexture(int w, int h) {
        NativeImage img = new NativeImage(NativeImage.Format.RGBA, w, h, false);
        for (int y = 0; y < h; y++) {
            double dy = ((double) y / (h - 1)) * 2.0 - 1.0;
            double core = Math.exp(-dy * dy * 14.0);
            double halo = Math.exp(-dy * dy * 3.8) * 0.55;
            double intensity = clamp01(core + halo);
            double edgeFade = 1.0 - smoothstep(0.75, 1.0, Math.abs(dy));
            double alpha = intensity * edgeFade;

            for (int x = 0; x < w; x++) {
                double u = (double) x / w;
                double subtle = 0.92 + 0.08 * Math.sin(u * Math.PI * 6.0);
                int a = (int) Math.round(clamp01(alpha * subtle) * 255.0);
                int r = (int) Math.round(clamp01(0.65 + 0.35 * core) * 255.0);
                int g = (int) Math.round(clamp01(0.85 + 0.15 * core) * 255.0);
                img.setColor(x, y, packAbgr(r, g, 255, a));
            }
        }
        return img;
    }

    /**
     * Crisp anti-aliased glowing circular gauge ring + dark translucent glass interior for futuristic HUD.
     */
    private static NativeImage generateHudRingTexture(int w, int h) {
        NativeImage img = new NativeImage(NativeImage.Format.RGBA, w, h, false);
        for (int y = 0; y < h; y++) {
            double ny = ((double) y / (h - 1)) * 2.0 - 1.0;
            for (int x = 0; x < w; x++) {
                double nx = ((double) x / (w - 1)) * 2.0 - 1.0;
                double r = Math.sqrt(nx * nx + ny * ny);

                // Outer crisp glowing ring at r = 0.86
                double dist = Math.abs(r - 0.86);
                double ringCore = Math.exp(-dist * dist / 0.0014);
                double ringGlow = Math.exp(-dist * dist / 0.0085) * 0.45;
                double ringAlpha = clamp01(ringCore + ringGlow);

                // Subtle dark-tinted interior glass circle (r < 0.84)
                double inside = 1.0 - smoothstep(0.80, 0.86, r);
                double totalAlpha = clamp01(Math.max(ringAlpha, inside * 0.32));

                if (ringAlpha > inside * 0.32) {
                    int cr = (int) Math.round(clamp01(0.45 + 0.55 * ringCore) * 255.0);
                    int cg = (int) Math.round(clamp01(0.82 + 0.18 * ringCore) * 255.0);
                    img.setColor(x, y, packAbgr(cr, cg, 255, (int) Math.round(totalAlpha * 255.0)));
                } else {
                    img.setColor(x, y, packAbgr(12, 22, 40, (int) Math.round(totalAlpha * 255.0)));
                }
            }
        }
        return img;
    }

    /**
     * Red and green: two smooth noises of 8 cells across with a finer octave, for the bend's two directions; blue: a
     * finer noise of 16 cells; alpha: sin(pi y) to the power 1.5, so a strip's bend fades to nothing at both sides.
     * All four tile across the edges, alpha only along x.
     */
    private static NativeImage generateRefractNoise(int w, int h) {
        NativeImage img = new NativeImage(NativeImage.Format.RGBA, w, h, false);
        for (int y = 0; y < h; y++) {
            double edge = Math.pow(Math.sin(Math.PI * (y + 0.5) / h), 1.5);
            for (int x = 0; x < w; x++) {
                double fx = (double) x / w, fy = (double) y / h;
                double r = tileableNoise(fx * 8, fy * 8, 8, 8, 101) * 0.67 + tileableNoise(fx * 16, fy * 16, 16, 16, 102) * 0.33;
                double g = tileableNoise(fx * 8, fy * 8, 8, 8, 201) * 0.67 + tileableNoise(fx * 16, fy * 16, 16, 16, 202) * 0.33;
                double b = tileableNoise(fx * 16, fy * 16, 16, 16, 301) * 0.6 + tileableNoise(fx * 32, fy * 32, 32, 32, 302) * 0.4;
                img.setColor(x, y, packAbgr((int) Math.round(clamp01(r) * 255), (int) Math.round(clamp01(g) * 255),
                        (int) Math.round(clamp01(b) * 255), (int) Math.round(clamp01(edge) * 255)));
            }
        }
        return img;
    }

    private static double tileableNoise(double x, double y, int periodX, int periodY, int seed) {
        int x0 = (int) Math.floor(x);
        int y0 = (int) Math.floor(y);
        double fx = x - x0;
        double fy = y - y0;
        double ux = fx * fx * (3.0 - 2.0 * fx);
        double uy = fy * fy * (3.0 - 2.0 * fy);

        int ix0 = Math.floorMod(x0, periodX);
        int ix1 = Math.floorMod(x0 + 1, periodX);
        int iy0 = Math.floorMod(y0, periodY);
        int iy1 = Math.floorMod(y0 + 1, periodY);

        double n00 = hash2(ix0, iy0, seed);
        double n10 = hash2(ix1, iy0, seed);
        double n01 = hash2(ix0, iy1, seed);
        double n11 = hash2(ix1, iy1, seed);

        double nx0 = n00 + (n10 - n00) * ux;
        double nx1 = n01 + (n11 - n01) * ux;
        return nx0 + (nx1 - nx0) * uy;
    }

    private static double hash2(int x, int y, int seed) {
        int n = x * 374761393 + y * 668265263 + seed * 1442695041;
        n = (n ^ (n >>> 13)) * 1274126177;
        n = n ^ (n >>> 16);
        return (n & 0x7fffffff) / (double) 0x7fffffff;
    }

    private static double smoothstep(double edge0, double edge1, double x) {
        double t = clamp01((x - edge0) / (edge1 - edge0));
        return t * t * (3.0 - 2.0 * t);
    }

    private static double clamp01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }

    /** img turned gray in place, each texel its luminance (Rec. 709) with the alpha kept; returns img. */
    private static NativeImage gray(NativeImage img) {
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                int c = img.getColor(x, y);
                int v = (int) Math.round(0.2126 * (c & 0xFF) + 0.7152 * ((c >> 8) & 0xFF) + 0.0722 * ((c >> 16) & 0xFF));
                img.setColor(x, y, packAbgr(v, v, v, c >>> 24));
            }
        }
        return img;
    }

    private static int packAbgr(int r, int g, int b, int a) {
        return ((a & 0xFF) << 24) | ((b & 0xFF) << 16) | ((g & 0xFF) << 8) | (r & 0xFF);
    }
}
