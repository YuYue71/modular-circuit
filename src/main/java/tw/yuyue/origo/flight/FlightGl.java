package tw.yuyue.origo.flight;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.FloatBuffer;

/**
 * Raw OpenGL drawing of the Elytra experience, so it works the same with vanilla rendering and with an Iris shader
 * pack: Iris swaps the game's shader programs and post effects for its own, so these use their own GLSL 150
 * programs on the main framebuffer at WorldRenderEvents.END, after Iris has composited the frame.
 * - draw3dBatch: textured, colored triangles in world space (the flight effects), blended over the frame.
 * - renderSonicBoomPost: copies the finished frame into a texture (glCopyTexSubImage2D) and draws it back through a
 *   full-screen triangle that bends it: speed fisheye, then the sonic boom shake, shockwave refraction, color
 *   fringe, flash and vignette; every look-up goes through one smear (scene()) that serves both the speed radial
 *   blur toward the crosshair and the hyperspace jump (HyperJump), 12 taps, 24 for a long smear, so with the blur on
 *   the pass runs every frame of fast flight (one frame copy and up to 72 look-ups a pixel during a sonic boom, 24
 *   otherwise). The jump bends the frame first (its drain toward the center and the charge's closing ball) and then
 *   draws over it (jumpOverlay: the tunnel, the stars and their lines, the ball and the flash); its star and tunnel
 *   loops are a fixed few iterations a pixel, and it costs nothing while HyperJump has nothing showing.
 *   finish() then adds the hypersonic plasma's edge glow, the G-force vision (grey tunnel or red wash) and the slow
 *   motion's echo: the last frame shown (histTex, copied after the draw while the echo lasts) mixed back in.
 * - drawRefractBatch: the refraction of the bow shock and the heat haze. It copies the frame so far (copyTex) and
 *   draws its triangles opaque, each pixel the copy at its own place moved by a bend from the vertex color and the
 *   noise texture; the bend fades with the strength, so the edges match the frame underneath.
 *
 * Risk: raw GL calls bypass RenderSystem's state tracking (GlStateManager caches the bound texture of each unit,
 * blend, depth and culling, and skips a call that matches its cache), so each pass reads every state it changes
 * (Saved) and puts exactly that back. Until 2026-12-30 the texture of unit 0 stayed bound and the switches were
 * forced to fixed values, so whatever drew next with a cached texture, the held item first, took the effect
 * texture or the screen copy instead (user report: a broken firework in hand).
 * A program that fails to compile or link is logged once and its effects stay off for the session.
 * Cost: the refraction pass adds one frame copy while a cone or haze is on screen, the echo one more for its 0.5 s.
 * Depends on: LWJGL OpenGL 3.0. Render thread only.
 */
public final class FlightGl {
    private static final Logger LOG = LoggerFactory.getLogger("Origo");

    private static final String VS_3D = """
            #version 150
            in vec3 aPos;
            in vec4 aColor;
            in vec2 aUv;
            uniform mat4 uProj;
            uniform mat4 uModelView;
            out vec4 vColor;
            out vec2 vUv;
            void main() {
                gl_Position = uProj * uModelView * vec4(aPos, 1.0);
                vColor = aColor;
                vUv = aUv;
            }
            """;

    private static final String FS_3D = """
            #version 150
            uniform sampler2D uTex;
            in vec4 vColor;
            in vec2 vUv;
            out vec4 fragColor;
            void main() {
                vec4 tex = texture(uTex, vUv);
                vec4 outCol = tex * vColor;
                if (outCol.a <= 0.002) discard;
                fragColor = outCol;
            }
            """;

    private static final String FS_REFRACT = """
            #version 150
            uniform sampler2D uTex;
            uniform sampler2D uScene;
            uniform vec2 uScreen;
            uniform float uMax;
            in vec4 vColor;
            in vec2 vUv;
            out vec4 fragColor;
            // The frame so far, looked up at this pixel's own place moved by a bend. The vertex color carries it:
            // alpha the strength (0 to 1), red and green a set direction on screen (0.5 for none), blue the share of
            // noise. uTex: red and green two noises, blue a finer one that ripples the set bend, alpha a soft edge
            // across a strip. Bends are in screen heights, at most uMax, so a round bend stays round on a wide screen.
            void main() {
                float a = vColor.a;
                if (a <= 0.003) discard;
                vec4 n = texture(uTex, vUv);
                float k = a * n.a;
                vec2 set = (vColor.rg * 2.0 - 1.0) * (0.55 + 0.9 * (n.b - 0.5));
                vec2 bend = set + (n.rg * 2.0 - 1.0) * vColor.b;
                vec2 here = gl_FragCoord.xy / uScreen;
                vec2 at = here + vec2(bend.x * uScreen.y / uScreen.x, bend.y) * k * uMax;
                vec3 col = texture(uScene, clamp(at, vec2(0.001), vec2(0.999))).rgb;
                // A faint light and shade where it bends most, as a schlieren picture shows a shock.
                col *= 1.0 + dot(bend, vec2(0.6, 0.8)) * k * 0.10;
                fragColor = vec4(col, 1.0);
            }
            """;

    private static final String VS_POST = """
            #version 150
            out vec2 texCoord;
            void main() {
                vec2 corner = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
                texCoord = corner;
                gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0);
            }
            """;

    private static final String FS_POST = """
            #version 150
            uniform sampler2D DiffuseSampler;
            uniform float Intensity;
            uniform float RippleTime;
            uniform float Time;
            uniform float Buildup;
            uniform float Fisheye;
            uniform float Aspect;
            uniform float Radial;
            uniform vec2 RadialCenter;
            uniform vec2 JumpCenter;
            uniform vec3 JumpClear;
            uniform vec4 JumpA;
            uniform vec4 JumpB;
            uniform vec4 JumpC;
            uniform vec2 JumpD;
            uniform float Plasma;
            uniform vec3 PlasmaColor;
            uniform float GForce;
            uniform float Echo;
            uniform sampler2D History;
            in vec2 texCoord;
            out vec4 fragColor;
            // One look-up, clamped inside the frame; with ca > 0 a color fringe: red out along dir, blue in.
            vec3 fetch(vec2 uv, vec2 dir, float ca) {
                vec2 lo = vec2(0.001), hi = vec2(0.999);
                if (ca <= 0.0) return texture(DiffuseSampler, clamp(uv, lo, hi)).rgb;
                return vec3(texture(DiffuseSampler, clamp(uv + dir * ca, lo, hi)).r,
                        texture(DiffuseSampler, clamp(uv, lo, hi)).g,
                        texture(DiffuseSampler, clamp(uv - dir * ca, lo, hi)).b);
            }
            // Speed fisheye: the center is magnified and the edges squeezed, corners fixed, so no black border.
            // tan(r p) / tan(b p) bends the radius; the center is magnified tan(b p) / (b p), 1.39 times at k 0.67
            // (FlightView.FISHEYE_MAX), past which the stretched pixels blur.
            vec2 fisheye(vec2 uv) {
                float k = clamp(Fisheye, 0.0, 0.67);
                if (k < 0.001) return uv;
                vec2 m = vec2(0.5, 0.5 / Aspect);
                vec2 p = vec2(uv.x, uv.y / Aspect);
                vec2 d = p - m;
                float r = length(d);
                if (r < 1e-5) return uv;
                float bind = length(m);
                float power = k * 0.85 * 1.5707963 / bind;
                vec2 q = m + d / r * tan(r * power) * bind / tan(bind * power);
                return vec2(q.x, q.y * Aspect);
            }
            // Hyperspace jump (HyperJump; user request 2026-12-31, in place of the space collapse). JumpA: the drain
            // toward the center, the flash, the tunnel and the star field's presence, each 0 to 1; JumpB: the lines'
            // stretch (0 points, 1 full), unused, seconds since the flash for the
            // flow (below 0 none) and the strength setting, 0 to 2; JumpC: the shake in screen heights, a twinkle
            // clock in seconds, the side the view looks (1 ahead, -1 back) and a strength that dips for a moment when
            // that side flips; JumpD: the presence of the ball of air closing in, and its clock.
            // It all centers on JumpCenter, where the flight direction meets the screen, so the view
            // shows which way is ahead (user report 2026-12-31: centered on the screen, it turned with Freecam and
            // front and back looked the same): looking ahead it streams out of the glowing far end, looking back the
            // lines stream into a dark point behind. Side on that point lies far off the screen (FlightFx holds it
            // within reach), and the lines stream across the screen almost in parallel.
            // JumpClear keeps the player clear in third person: its screen position and radius (0 for none).
            // Distances in screen heights.
            float jumpR = 0.0;
            float jumpAng = 0.0;
            float jumpRmax = 1.0;
            float jumpSmear = 0.0;
            float jumpSign = 1.0;
            float jumpKeep = 1.0;
            void jumpPolar(vec2 uv) {
                vec2 p = vec2((uv.x - JumpCenter.x) * Aspect, uv.y - JumpCenter.y);
                jumpR = length(p);
                jumpAng = atan(p.y, p.x);
                jumpRmax = length(vec2(max(JumpCenter.x, 1.0 - JumpCenter.x) * Aspect,
                        max(JumpCenter.y, 1.0 - JumpCenter.y)));
            }
            // The drain: looking ahead the frame pulled in toward the center, the middle squeezed small and the
            // surroundings stretched in after it; a radius r shows what was at rmax (r / rmax) ^ (1 - 0.85 pull), so
            // the farthest corner stays put. Looking back it spreads out from the point behind instead (power above 1).
            vec2 jumpDrain(vec2 uv, float pull) {
                if (pull < 0.001) return uv;
                vec2 p = vec2((uv.x - JumpCenter.x) * Aspect, uv.y - JumpCenter.y);
                float r = length(p);
                if (r < 1e-5) return uv;
                float x = clamp(r / max(jumpRmax, 1e-3), 0.0, 1.0);
                float e = jumpSign > 0.0 ? 1.0 - 0.85 * pull : 1.0 + 1.2 * pull;
                vec2 q = p / r * jumpRmax * pow(x, e);
                return vec2(JumpCenter.x + q.x / Aspect, JumpCenter.y + q.y);
            }
            // 1 away from the player in third person, 0 on it, so the jump leaves the body and wings clear.
            float jumpClearMask(vec2 uv) {
                if (JumpClear.z <= 0.0) return 1.0;
                float d = length(vec2((uv.x - JumpClear.x) * Aspect, uv.y - JumpClear.y));
                return smoothstep(JumpClear.z, JumpClear.z * 1.3 + 0.01, d);
            }
            // One smear for the speed radial blur and the jump: look-ups from uv toward RadialCenter (the crosshair)
            // by the blur's amount plus toward JumpCenter by jumpSmear (in while draining, out in the tunnel),
            // averaged with weights that fall off along the way. The blur leaves a tenth of the screen height around
            // the aim sharp (user decision 2026-12-30: keep the aim sharp), then grows with the distance, measured in
            // screen heights so the clear core is round on a wide screen. Per-pixel noise offsets the taps, turning
            // banding into grain; a smear longer than 0.08 screen heights takes 24 taps, a shorter one 12.
            vec3 scene(vec2 uv, vec2 dir, float ca) {
                vec2 toRadial = RadialCenter - uv;
                float blur = 0.0;
                if (Radial > 0.001) blur = clamp(Radial, 0.0, 2.5) * 0.06
                        * smoothstep(0.10, 0.65, length(vec2(toRadial.x * Aspect, toRadial.y)));
                vec2 reach = toRadial * blur + (JumpCenter - uv) * jumpSmear;
                float len = length(vec2(reach.x * Aspect, reach.y));
                if (len < 0.0004) return fetch(uv, dir, ca);
                int taps = len > 0.08 ? 24 : 12;
                float jitter = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
                vec3 sum = vec3(0.0);
                float total = 0.0;
                for (int i = 0; i < taps; i++) {
                    float t = (float(i) + jitter) / float(taps);
                    float w = 1.0 - 0.65 * t;
                    sum += fetch(uv + reach * t, dir, ca) * w;
                    total += w;
                }
                return sum / total;
            }
            float jumpHash(vec2 v) {
                return fract(sin(dot(v, vec2(127.1, 311.7))) * 43758.5453);
            }
            // Value noise that repeats every period cells along x, so it wraps round the tunnel without a seam.
            float jumpNoise(vec2 v, float period) {
                vec2 i = floor(v);
                vec2 f = fract(v);
                vec2 u = f * f * (3.0 - 2.0 * f);
                float x0 = mod(i.x, period);
                float x1 = mod(i.x + 1.0, period);
                float a = jumpHash(vec2(x0, i.y));
                float b = jumpHash(vec2(x1, i.y));
                float c = jumpHash(vec2(x0, i.y + 1.0));
                float d = jumpHash(vec2(x1, i.y + 1.0));
                return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
            }
            // Stars and their lines: three layers of angular sectors round the center (a whole number of them, so no
            // seam), a star in about half of them, each with its own ray, depth and radius. Charging they sit still and
            // twinkle; as the stretch grows each one draws a line outward, the near ones (small depth) first and the
            // far ones later and shorter, so the lines do not grow in step (user reference 2026-12-31: staggered by a
            // random depth); in the tunnel they flow outward, faster toward the edges, as stars passed at speed.
            // With the center far off the screen (a side view) the screen spans only a sliver of the sectors, so two
            // finer layers come in with the distance, keeping the lines as dense as ahead.
            float jumpStars(float present, float stretch, float flow) {
                float light = 0.0;
                float x = jumpR / jumpRmax;
                float far = smoothstep(0.6, 1.8, length(vec2((JumpCenter.x - 0.5) * Aspect, JumpCenter.y - 0.5)));
                for (int layer = 0; layer < 5; layer++) {
                    float fl = float(layer);
                    float lw = layer < 3 ? 1.0 : far;
                    if (lw < 0.01) continue;
                    float n = layer < 3 ? 72.0 + 64.0 * fl : (layer == 3 ? 560.0 : 1040.0);
                    float a = (jumpAng / 6.2831853 + 0.5) * n;
                    float id = floor(a);
                    float h1 = jumpHash(vec2(id, fl * 17.0 + 1.0));
                    if (h1 > 0.55) continue;
                    float depth = jumpHash(vec2(id, fl * 17.0 + 2.0));
                    float h3 = jumpHash(vec2(id, fl * 17.0 + 3.0));
                    float ray = fract(a) - 0.5 - (h3 - 0.5) * 0.6;
                    float rs = jumpRmax * (0.08 + 0.85 * h3);
                    if (flow >= 0.0) {
                        float ph = fract(h3 + jumpSign * flow * (0.35 + 0.5 * (1.0 - depth)));
                        rs = jumpRmax * (0.03 + 1.1 * ph * ph);
                    }
                    float across = ray * (6.2831853 / n) * max(jumpR, 0.001);
                    float w = (0.0010 + 0.0022 * x) * (1.0 - 0.3 * depth);
                    float line = exp(-(across * across) / (w * w));
                    if (line < 0.01) continue;
                    float grow = smoothstep(depth * 0.55, depth * 0.55 + 0.45, stretch);
                    float len = grow * (0.02 + 0.55 * rs / jumpRmax) * jumpRmax * (1.0 - 0.4 * depth);
                    float twinkle = 0.55 + 0.45 * sin(JumpC.y * (9.0 + 7.0 * h1) + h3 * 40.0);
                    float bright = mix(twinkle * 0.5, 1.0, grow) * (1.0 - 0.45 * depth);
                    float dr = (jumpR - rs) / max(w * 1.6, 1e-4);
                    float along = exp(-dr * dr);
                    if (len > 0.0015 && jumpR >= rs && jumpR <= rs + len) along = max(along, 0.35 + 0.65 * (jumpR - rs) / len);
                    light += line * along * bright * lw;
                }
                return light * present;
            }
            // The air closing in while the jump charges (user request 2026-12-31: no particles, a see-through white ball
            // shrinking onto the player; it starts past the edges of the screen, so where it forms is never seen, and
            // gets whiter and denser the smaller it is, like air pressed together): clearest in the middle and whiter
            // toward its rim, round the player; not in first person (user request 2026-12-31), where there is no player to close on. JumpD.y is
            // its clock: a new ball starts each step and closes in over three, by a like share of its size all the way,
            // so the faster the clock the more often they come and the quicker they shut. bend, to add to the look-up,
            // pinches the picture inside it. Returns how white.
            float jumpBall(vec2 uv, out vec2 bend) {
                bend = vec2(0.0);
                if (JumpD.x < 0.001 || JumpClear.z <= 0.0) return 0.0;
                vec2 at = JumpClear.xy;
                float inner = clamp(JumpClear.z * 1.1, 0.012, 0.16);
                // Past the farthest corner from its middle.
                float outer = 1.15 * length(vec2(max(at.x, 1.0 - at.x) * Aspect, max(at.y, 1.0 - at.y)));
                vec2 p = vec2((uv.x - at.x) * Aspect, uv.y - at.y);
                float r = length(p);
                float white = 0.0;
                for (int i = 0; i < 2; i++) {
                    float ph = (float(i) + fract(JumpD.y)) / 2.0;
                    float size = outer * pow(inner / outer, ph);
                    float edge = 0.0025 + 0.015 * size;
                    if (r > size + edge) continue;
                    float x = min(r / size, 1.0);
                    // The ball's surface seen at a slant: 0 facing the view, 1 at the rim.
                    float slant = 1.0 - sqrt(max(0.0, 1.0 - x * x));
                    float here = (1.0 - smoothstep(0.93, 1.0, ph)) * JumpD.x;
                    // Pressed together: nearly clear at full size, nearly solid white at the end.
                    float dense = ph * sqrt(ph);
                    float a = mix(0.03 + 0.22 * slant * slant, 0.80 + 0.20 * slant, dense) * (1.0 - smoothstep(size - edge, size + edge, r)) * here;
                    white = 1.0 - (1.0 - white) * (1.0 - clamp(a, 0.0, 0.96));
                    bend += p * slant * 0.05 / max(size, 0.22) * here;
                }
                bend = vec2(bend.x / Aspect, bend.y);
                return white;
            }
            // The hyperspace tunnel: the frame as the inside of a cylinder along the flight axis, depth 1 / r, its wall
            // a noise of streaks and swirls scrolled toward the viewer fast by the flow clock, blue-white with violet,
            // running on in to the glowing core at the far end and its bloom; looking back the wall streams away and
            // the far end is dark. The wall reaches in to the core (user report 2026-12-31: it faded out over the
            // middle third, which the player covered up close, but with the camera pulled back the player sat in a
            // window of the plain world, as if outside the tunnel); a deep blue fills it where the streaks are dark,
            // and the fine streaks give way to the broad ones toward the core, where they would shimmer.
            vec3 jumpTunnel(float flow) {
                float x = jumpR / jumpRmax;
                float depth = 0.12 / max(x, 0.01);
                float u = jumpAng / 6.2831853 + 0.5;
                float v = depth - jumpSign * flow * 2.6;
                float fine = smoothstep(0.03, 0.12, x);
                float streak = (jumpNoise(vec2(u * 48.0, v * 2.0), 48.0) * (0.6 + 0.4 * (1.0 - fine))
                        + jumpNoise(vec2(u * 112.0, v * 5.0 + 7.0), 112.0) * 0.4 * fine);
                streak = streak * streak * streak;
                float swirl = 0.5 + 0.5 * sin(jumpAng * 3.0 + depth * 2.5 - jumpSign * flow * 3.0);
                vec3 col = mix(vec3(0.20, 0.42, 1.0), vec3(0.62, 0.42, 1.0), swirl) * streak * (0.5 + 0.8 * swirl) * 1.6;
                col += vec3(0.75, 0.88, 1.0) * streak * streak * 0.8;
                col += vec3(0.03, 0.06, 0.17) * (0.6 + 0.4 * swirl);
                col *= smoothstep(0.004, 0.06, x);
                float glow = exp(-x * x / 0.0018) * 1.4 + exp(-x * x / 0.03) * 0.45 + exp(-x / 0.25) * 0.12;
                return col + vec3(0.80, 0.90, 1.0) * glow * (jumpSign > 0.0 ? 1.0 : 0.1);
            }
            // The jump over the looked-up frame: the drain's Doppler tint and darkening rim with light gathering at the
            // center, the tunnel over a dimmed world, the stars and their lines, the ball of air, and the flash, an
            // overexposure in blue-white. In third person the player's core stays clear.
            vec3 jumpOverlay(vec3 col, float ball, float k) {
                float pull = clamp(JumpA.x, 0.0, 1.0);
                float tunnel = clamp(JumpA.z, 0.0, 1.0);
                float x = jumpR / jumpRmax;
                float clear = jumpKeep;
                if (pull > 0.001) {
                    col *= mix(vec3(1.0), vec3(0.78, 0.84, 1.22), clamp(pull * (1.0 - x) * 0.6, 0.0, 0.9))
                            * mix(vec3(1.0), vec3(1.15, 0.72, 0.62), clamp(pull * x * 0.5, 0.0, 0.9));
                    col *= 1.0 - 0.35 * pull * smoothstep(0.15, 0.9, x) * clear;
                    col += vec3(0.75, 0.88, 1.0) * pull * pull * pull * exp(-x * x / 0.004) * 0.7 * k
                            * (jumpSign > 0.0 ? 1.0 : 0.25);
                }
                if (tunnel > 0.001) {
                    float t = tunnel * clear;
                    col = mix(col, col * vec3(0.45, 0.55, 0.90) * 0.12, t * min(1.0, k));
                    col += jumpTunnel(max(JumpB.z, 0.0)) * t * k;
                }
                float present = clamp(JumpA.w, 0.0, 1.0);
                if (present > 0.001) col += vec3(0.82, 0.90, 1.0)
                        * jumpStars(present, clamp(JumpB.x, 0.0, 1.0), JumpB.z) * clear * k * 1.2;
                col = mix(col, vec3(0.95, 0.98, 1.0), ball * min(k, 1.0));
                float f = clamp(JumpA.y * k, 0.0, 1.0);
                col = mix(col, vec3(0.88, 0.94, 1.0), clamp(f * (0.7 + 0.3 * exp(-x * x * 4.0)), 0.0, 0.97));
                return col * (1.0 + f * 0.8);
            }
            vec3 finish(vec3 col) {
                float sr = length(vec2((texCoord.x - 0.5) * Aspect, texCoord.y - 0.5));
                // Hypersonic plasma (first person, FlightView.plasma): the hot sheath's light (orange, or the speed's
                // color with trail_color) creeping in from the edges, flickering.
                if (Plasma > 0.001) {
                    float flick = 0.86 + 0.14 * sin(Time * 47.0 + sr * 19.0 + texCoord.x * 7.0);
                    col += PlasmaColor * clamp(Plasma, 0.0, 1.0) * smoothstep(0.30, 0.95, sr) * 0.42 * flick;
                }
                // G-force vision (FlightView.gForce): pulling (above 0) greys the view and closes it in from the edges,
                // pushing (below 0) washes it red, as a pilot's eyes do.
                if (abs(GForce) > 0.001) {
                    float gp = clamp(GForce, 0.0, 1.0);
                    float gn = clamp(-GForce, 0.0, 1.0);
                    float luma = dot(col, vec3(0.2126, 0.7152, 0.0722));
                    col = mix(col, vec3(luma), gp * 0.7);
                    float inner = mix(1.0, 0.16, gp);
                    col *= 1.0 - smoothstep(inner, inner + 0.40, sr) * gp * 0.94;
                    col = mix(col, vec3(0.30 + luma * 0.9, luma * 0.12, luma * 0.10), gn * 0.55);
                    col *= 1.0 - smoothstep(0.35, 0.95, sr) * gn * 0.5;
                }
                // Sonic boom slow motion: the last frame shown lingers, so everything trails as time seems to stall.
                if (Echo > 0.001) col = mix(col, texture(History, texCoord).rgb, clamp(Echo, 0.0, 0.85));
                return col;
            }
            void main() {
                vec2 uv = fisheye(texCoord);
                vec2 centre = vec2(0.5, 0.5);
                jumpPolar(uv);
                float jk = min(clamp(JumpB.w, 0.0, 2.0), 1.5) * clamp(JumpC.w, 0.0, 1.0);
                jumpSign = JumpC.z < 0.0 ? -1.0 : 1.0;
                jumpKeep = jumpClearMask(uv);
                bool jumpOn = jk > 0.001 && (JumpA.x > 0.001 || JumpA.y > 0.001 || JumpA.z > 0.001
                        || JumpA.w > 0.001 || JumpD.x > 0.001);

                float intensity = clamp(Intensity, 0.0, 5.0);
                float buildup = clamp(Buildup, 0.0, 1.0);
                float fade = max(0.0, 1.0 - RippleTime);

                // The Mach 1 crossing as a pilot meets it (user decision 2026-12-30: close to reality but still
                // striking): the transonic buffeting shakes harder as Mach 1 nears, a short hard jolt as the shock
                // passes over, then calm, as supersonic flight is smooth. One pressure wave sweeps out from the aim,
                // with the color fringe only on its crest, then the flash and the vignette of the pressure.
                // 1. Buffeting and the jolt, and the jump's shake. It moves the whole frame, so it stops growing past
                // intensity 1.5: at most about 1.4% of the frame for the jolt, 0.8% for the buffeting.
                float shakeI = min(intensity, 1.5);
                float jolt = fade * fade;
                jolt *= jolt * jolt * jolt;
                float impactShake = 0.006 * jolt * shakeI;
                float preShake = 0.0035 * buildup * buildup * shakeI;
                float totalShake = impactShake + preShake + (jumpOn ? JumpC.x * jk : 0.0);

                uv.x += (sin(Time * 97.3) + 0.5 * cos(Time * 163.1)) * totalShake;
                uv.y += (cos(Time * 113.7) + 0.5 * sin(Time * 191.9)) * totalShake;

                // The jump's drain and the closing ball bend the picture before it is looked up; its smear streams in
                // toward the center while draining and out in the tunnel; the color fringe grows with the drain and the tunnel.
                float ball = 0.0;
                vec2 jdir = vec2(0.0);
                float jca = 0.0;
                if (jumpOn) {
                    vec2 ballBend;
                    ball = jumpBall(uv, ballBend);
                    // A quarter of the drain only: it squeezes the middle small, against the view closing in.
                    uv = mix(uv, jumpDrain(uv, 0.25 * clamp(JumpA.x, 0.0, 1.0) * min(jk, 1.0)), jumpKeep);
                    uv += ballBend * min(jk, 1.0);
                    vec2 dj = uv - JumpCenter;
                    float lj = length(dj);
                    if (lj > 1e-4) jdir = dj / lj;
                    jumpSmear = (0.45 * clamp(JumpA.x, 0.0, 1.0) - 0.3 * clamp(JumpA.z, 0.0, 1.0)) * min(jk, 1.0)
                            * jumpKeep;
                    jca = (0.004 * JumpA.x + 0.006 * JumpA.z) * jk * (0.4 + jumpR);
                }

                vec2 delta = uv - centre;
                float radius = length(delta);
                vec3 col;

                if (radius > 0.002 && (fade > 0.001 || buildup > 0.001)) {
                    vec2 dir = delta / radius;

                    // 2. The pressure wave: one ring that bends the picture as it passes.
                    float dist1 = abs(radius - RippleTime * 1.18);
                    float ring1 = exp(-dist1 * dist1 / 0.0055) * fade;
                    float radialPunch = ring1 * 0.034 * intensity;
                    vec2 warpedUv = clamp(uv - dir * radialPunch, vec2(0.001), vec2(0.999));

                    // 3. Color fringe on the wave's crest only, and a trace of it in the buffeting.
                    float caStrength = (0.026 * ring1 + 0.003 * buildup) * intensity;
                    float caOffset = caStrength * (0.35 + radius * radius * 3.8);

                    col = scene(warpedUv, dir, caOffset);

                    // 4. The crest's gleam
                    col += vec3(0.55, 0.85, 1.0) * ring1 * 0.24 * intensity;

                    // 5. The barrier-break flash (user report 2026-12-30: too faint; it was gone within 0.05 s, at
                    // most 0.55): white-cyan, fading over about 0.4 s, stronger round the aim, where the nose is.
                    float flash = exp(-RippleTime * 4.2) * 0.62 * min(1.5, intensity);
                    float aim = exp(-radius * radius * 7.0);
                    col = mix(col, vec3(0.90, 0.96, 1.0), clamp(flash * (0.55 + 0.45 * aim), 0.0, 0.8));

                    // 6. Impact pressure vignette
                    float vigMask = smoothstep(0.28, 0.88, radius);
                    float vigStrength = clamp((0.20 * fade * fade + 0.18 * buildup) * min(1.4, intensity), 0.0, 0.55);
                    col *= (1.0 - vigMask * vigStrength);
                } else {
                    col = scene(uv, jdir, jca);
                }
                if (jumpOn) col = jumpOverlay(col, ball, jk);
                fragColor = vec4(finish(col), 1.0);
            }
            """;

    // 3D batch resources
    private static int prog3d = 0;
    private static int vao3d = 0;
    private static int vbo3d = 0;
    private static int uProj3d = -1;
    private static int uMv3d = -1;
    private static int uTex3d = -1;
    private static boolean failed3d = false;

    // Post-FX resources
    private static int progPost = 0;
    private static int vaoPost = 0;
    private static int copyTex = 0;
    private static int copyW = -1;
    private static int copyH = -1;
    private static int uDiffusePost = -1;
    private static int uIntensityPost = -1;
    private static int uRipplePost = -1;
    private static int uTimePost = -1;
    private static int uBuildupPost = -1;
    private static int uFisheyePost = -1;
    private static int uAspectPost = -1;
    private static int uRadialPost = -1;
    private static int uRadialCenterPost = -1;
    private static int uJumpCenterPost = -1, uJumpClearPost = -1, uJumpAPost = -1, uJumpBPost = -1, uJumpCPost = -1, uJumpDPost = -1;
    private static int uPlasmaPost = -1, uPlasmaColorPost = -1, uGForcePost = -1, uEchoPost = -1, uHistoryPost = -1;
    private static boolean failedPost = false;
    /** The slow motion's last shown frame, and whether it holds the frame just before this one. */
    private static int histTex = 0, histW = -1, histH = -1;
    private static boolean histFresh = false;

    // Refraction pass resources; it shares the 3D pass's vertex array and buffer, and the post pass's frame copy.
    private static int progRefract = 0;
    private static int uProjRefract = -1, uMvRefract = -1, uTexRefract = -1, uSceneRefract = -1, uScreenRefract = -1,
            uMaxRefract = -1;
    private static boolean failedRefract = false;
    /** Largest refraction bend, in screen heights. */
    private static final float REFRACT_MAX = 0.012f;

    // Reusable float buffers (9 floats per vertex: x, y, z, r, g, b, a, u, v)
    private static final int FLOATS_PER_VERTEX = 9;
    private static FloatBuffer vertexBuf = BufferUtils.createFloatBuffer(65536 * FLOATS_PER_VERTEX);
    private static final FloatBuffer MAT_BUF = BufferUtils.createFloatBuffer(16);

    public static final class Batch {
        private int vertexCount = 0;

        public void clear() {
            vertexBuf.clear();
            vertexCount = 0;
        }

        public void vertex(float x, float y, float z, float r, float g, float b, float a, float u, float v) {
            if (vertexBuf.remaining() < FLOATS_PER_VERTEX) {
                int newCap = vertexBuf.capacity() * 2;
                FloatBuffer grown = BufferUtils.createFloatBuffer(newCap);
                vertexBuf.flip();
                grown.put(vertexBuf);
                vertexBuf = grown;
            }
            vertexBuf.put(x).put(y).put(z).put(r).put(g).put(b).put(a).put(u).put(v);
            vertexCount++;
        }

        public boolean isEmpty() {
            return vertexCount == 0;
        }

        public int count() {
            return vertexCount;
        }
    }

    public static boolean ensure3d() {
        if (failed3d) return false;
        if (prog3d != 0) return true;
        try {
            int vs = compileShader(GL20.GL_VERTEX_SHADER, VS_3D);
            int fs = compileShader(GL20.GL_FRAGMENT_SHADER, FS_3D);
            prog3d = GL20.glCreateProgram();
            GL20.glAttachShader(prog3d, vs);
            GL20.glAttachShader(prog3d, fs);
            GL20.glBindAttribLocation(prog3d, 0, "aPos");
            GL20.glBindAttribLocation(prog3d, 1, "aColor");
            GL20.glBindAttribLocation(prog3d, 2, "aUv");
            GL20.glLinkProgram(prog3d);
            GL20.glDeleteShader(vs);
            GL20.glDeleteShader(fs);

            if (GL20.glGetProgrami(prog3d, GL20.GL_LINK_STATUS) == 0) {
                throw new RuntimeException("3D link error: " + GL20.glGetProgramInfoLog(prog3d));
            }

            uProj3d = GL20.glGetUniformLocation(prog3d, "uProj");
            uMv3d = GL20.glGetUniformLocation(prog3d, "uModelView");
            uTex3d = GL20.glGetUniformLocation(prog3d, "uTex");

            vao3d = GL30.glGenVertexArrays();
            vbo3d = GL15.glGenBuffers();

            GL30.glBindVertexArray(vao3d);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo3d);
            int stride = FLOATS_PER_VERTEX * Float.BYTES;
            GL20.glEnableVertexAttribArray(0);
            GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, stride, 0L);
            GL20.glEnableVertexAttribArray(1);
            GL20.glVertexAttribPointer(1, 4, GL11.GL_FLOAT, false, stride, 3L * Float.BYTES);
            GL20.glEnableVertexAttribArray(2);
            GL20.glVertexAttribPointer(2, 2, GL11.GL_FLOAT, false, stride, 7L * Float.BYTES);
            GL30.glBindVertexArray(0);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);

            LOG.info("Elytra experience: flight effect shader ready");
            return true;
        } catch (Throwable t) {
            failed3d = true;
            LOG.warn("Elytra experience: flight effect shader failed, effects stay off: {}", t.toString());
            return false;
        }
    }

    /**
     * The GL state a pass changes, read when made and put back exactly by restore(), so RenderSystem's cache of it
     * stays true. The glGet reads stall the driver a little; they run only while an effect draws.
     */
    private static final class Saved {
        private final int program = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        private final int vao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        private final int buffer = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        private final int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        private final int texture, texture1;
        private final boolean blend = GL11.glIsEnabled(GL11.GL_BLEND), cull = GL11.glIsEnabled(GL11.GL_CULL_FACE),
                depth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST), mask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        private final int srcRgb = GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB), dstRgb = GL11.glGetInteger(GL14.GL_BLEND_DST_RGB),
                srcAlpha = GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA), dstAlpha = GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);

        /** Leaves texture unit 0 active, which every pass draws with; the refraction and the echo use unit 1 too. */
        Saved() {
            GL13.glActiveTexture(GL13.GL_TEXTURE1);
            texture1 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            texture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        }

        void restore() {
            GL30.glBindVertexArray(vao);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, buffer);
            GL13.glActiveTexture(GL13.GL_TEXTURE1);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture1);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GL13.glActiveTexture(active);
            GL20.glUseProgram(program);
            set(GL11.GL_BLEND, blend);
            set(GL11.GL_CULL_FACE, cull);
            set(GL11.GL_DEPTH_TEST, depth);
            GL11.glDepthMask(mask);
            GL14.glBlendFuncSeparate(srcRgb, dstRgb, srcAlpha, dstAlpha);
        }

        private static void set(int cap, boolean on) {
            if (on) GL11.glEnable(cap);
            else GL11.glDisable(cap);
        }
    }

    public static void draw3dBatch(Batch batch, Matrix4f projMat, Matrix4f modelViewMat, int glTexId, boolean additive, boolean depthTest) {
        if (batch.isEmpty()) return;
        // Saved before ensure3d: its one-time setup binds the program's vertex array and buffer.
        Saved saved = new Saved();
        if (!ensure3d()) {
            saved.restore();
            return;
        }

        GL11.glEnable(GL11.GL_BLEND);
        if (additive) {
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE);
        } else {
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        }
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL11.glDepthMask(false);
        if (depthTest) {
            GL11.glEnable(GL11.GL_DEPTH_TEST);
        } else {
            GL11.glDisable(GL11.GL_DEPTH_TEST);
        }

        GL20.glUseProgram(prog3d);

        MAT_BUF.clear();
        projMat.get(MAT_BUF);
        GL20.glUniformMatrix4fv(uProj3d, false, MAT_BUF);

        MAT_BUF.clear();
        modelViewMat.get(MAT_BUF);
        GL20.glUniformMatrix4fv(uMv3d, false, MAT_BUF);

        GL11.glBindTexture(GL11.GL_TEXTURE_2D, glTexId);
        GL20.glUniform1i(uTex3d, 0);

        GL30.glBindVertexArray(vao3d);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo3d);
        vertexBuf.flip();
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, vertexBuf, GL15.GL_STREAM_DRAW);

        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, batch.count());

        saved.restore();
    }

    private static boolean ensurePost() {
        if (failedPost) return false;
        if (progPost != 0) return true;
        try {
            int vs = compileShader(GL20.GL_VERTEX_SHADER, VS_POST);
            int fs = compileShader(GL20.GL_FRAGMENT_SHADER, FS_POST);
            progPost = GL20.glCreateProgram();
            GL20.glAttachShader(progPost, vs);
            GL20.glAttachShader(progPost, fs);
            GL20.glLinkProgram(progPost);
            GL20.glDeleteShader(vs);
            GL20.glDeleteShader(fs);

            if (GL20.glGetProgrami(progPost, GL20.GL_LINK_STATUS) == 0) {
                throw new RuntimeException("Post link error: " + GL20.glGetProgramInfoLog(progPost));
            }

            uDiffusePost = GL20.glGetUniformLocation(progPost, "DiffuseSampler");
            uIntensityPost = GL20.glGetUniformLocation(progPost, "Intensity");
            uRipplePost = GL20.glGetUniformLocation(progPost, "RippleTime");
            uTimePost = GL20.glGetUniformLocation(progPost, "Time");
            uBuildupPost = GL20.glGetUniformLocation(progPost, "Buildup");
            uFisheyePost = GL20.glGetUniformLocation(progPost, "Fisheye");
            uAspectPost = GL20.glGetUniformLocation(progPost, "Aspect");
            uRadialPost = GL20.glGetUniformLocation(progPost, "Radial");
            uRadialCenterPost = GL20.glGetUniformLocation(progPost, "RadialCenter");
            uJumpCenterPost = GL20.glGetUniformLocation(progPost, "JumpCenter");
            uJumpClearPost = GL20.glGetUniformLocation(progPost, "JumpClear");
            uJumpAPost = GL20.glGetUniformLocation(progPost, "JumpA");
            uJumpBPost = GL20.glGetUniformLocation(progPost, "JumpB");
            uJumpCPost = GL20.glGetUniformLocation(progPost, "JumpC");
            uJumpDPost = GL20.glGetUniformLocation(progPost, "JumpD");
            uPlasmaPost = GL20.glGetUniformLocation(progPost, "Plasma");
            uPlasmaColorPost = GL20.glGetUniformLocation(progPost, "PlasmaColor");
            uGForcePost = GL20.glGetUniformLocation(progPost, "GForce");
            uEchoPost = GL20.glGetUniformLocation(progPost, "Echo");
            uHistoryPost = GL20.glGetUniformLocation(progPost, "History");

            vaoPost = GL30.glGenVertexArrays();
            if (copyTex == 0) copyTex = GL11.glGenTextures();
            histTex = GL11.glGenTextures();

            LOG.info("Elytra experience: screen effect shader ready");
            return true;
        } catch (Throwable t) {
            failedPost = true;
            LOG.warn("Elytra experience: screen effect shader failed, screen effects stay off: {}", t.toString());
            return false;
        }
    }

    /**
     * Copies the current main framebuffer color buffer (works with Vanilla AND Iris shaders!)
     * and applies the violent sonic-boom screen distortion directly via a fullscreen triangle.
     * @param radial radial blur strength, 0 (off) to 2.5
     * @param centerX radial blur center in frame coordinates (0 to 1 is on screen, y up)
     * @param jumpX the hyperspace jump's center in frame coordinates, where the flight direction (or, looking back,
     *              the way behind) meets the screen; may lie off the screen
     * @param clearX the player's position in frame coordinates in third person, kept clear of the jump
     * @param clearR the radius kept clear there in screen heights, 0 for none (first person)
     * @param jump HyperJump.uniforms: 14 floats for JumpA, JumpB, JumpC and JumpD
     * @param plasma the hypersonic plasma's edge glow, 0 (none) to 1
     * @param plasmaColor its color, r, g and b
     * @param gForce the G-force vision, -1 (pushing, red) to 1 (pulling, grey tunnel), 0 for none
     * @param echo how much of the last shown frame lingers, 0 (none) to 0.85; above 0 the frame is kept for the next
     */
    public static void renderSonicBoomPost(float intensity, float rippleTime, float timeSec, float buildup, float fisheye,
                                           float radial, float centerX, float centerY,
                                           float jumpX, float jumpY, float clearX, float clearY, float clearR,
                                           float[] jump,
                                           float plasma, float[] plasmaColor, float gForce, float echo) {
        if (!ensurePost()) return;

        MinecraftClient client = MinecraftClient.getInstance();
        Framebuffer fb = client.getFramebuffer();
        int w = fb.textureWidth;
        int h = fb.textureHeight;
        if (w <= 0 || h <= 0) return;

        fb.beginWrite(true);
        Saved saved = new Saved();

        // Snapshot the already-composited frame (Vanilla or Iris final image) directly from main FBO!
        copyFrame(w, h);
        // The echo needs the frame shown just before; on its first frame there is none yet, so it only starts then.
        boolean echoOn = echo > 0.001f;
        if (!echoOn) histFresh = false;
        GL13.glActiveTexture(GL13.GL_TEXTURE1);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, histTex);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);

        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glDepthMask(false);
        GL11.glDisable(GL11.GL_BLEND);
        GL11.glDisable(GL11.GL_CULL_FACE);

        GL20.glUseProgram(progPost);
        GL20.glUniform1i(uDiffusePost, 0);
        GL20.glUniform1f(uIntensityPost, intensity);
        GL20.glUniform1f(uRipplePost, rippleTime);
        GL20.glUniform1f(uTimePost, timeSec);
        GL20.glUniform1f(uBuildupPost, buildup);
        GL20.glUniform1f(uFisheyePost, fisheye);
        GL20.glUniform1f(uAspectPost, (float) w / h);
        GL20.glUniform1f(uRadialPost, radial);
        GL20.glUniform2f(uRadialCenterPost, centerX, centerY);
        GL20.glUniform2f(uJumpCenterPost, jumpX, jumpY);
        GL20.glUniform3f(uJumpClearPost, clearX, clearY, clearR);
        GL20.glUniform4f(uJumpAPost, jump[0], jump[1], jump[2], jump[3]);
        GL20.glUniform4f(uJumpBPost, jump[4], jump[5], jump[6], jump[7]);
        GL20.glUniform4f(uJumpCPost, jump[8], jump[9], jump[10], jump[11]);
        GL20.glUniform2f(uJumpDPost, jump[12], jump[13]);
        GL20.glUniform1f(uPlasmaPost, plasma);
        GL20.glUniform3f(uPlasmaColorPost, plasmaColor[0], plasmaColor[1], plasmaColor[2]);
        GL20.glUniform1f(uGForcePost, gForce);
        GL20.glUniform1f(uEchoPost, echoOn && histFresh && w == histW && h == histH ? echo : 0.0f);
        GL20.glUniform1i(uHistoryPost, 1);

        GL30.glBindVertexArray(vaoPost);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);

        if (echoOn) {
            // The frame just drawn, for the next frame's echo.
            GL13.glActiveTexture(GL13.GL_TEXTURE1);
            if (w != histW || h != histH) {
                allocate(w, h);
                histW = w;
                histH = h;
            }
            GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, w, h);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            histFresh = true;
        }

        saved.restore();
    }

    /** A frame without the post pass: the echo's kept frame is no longer the one just before. */
    public static void resetEcho() {
        histFresh = false;
    }

    /** Copies the main framebuffer into copyTex, bound on the active texture unit; sized again when the window is. */
    private static void copyFrame(int w, int h) {
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, copyTex);
        if (w != copyW || h != copyH) {
            allocate(w, h);
            copyW = w;
            copyH = h;
        }
        GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, w, h);
    }

    /** Storage for a w x h frame copy in the bound texture, linear and clamped. */
    private static void allocate(int w, int h) {
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, w, h, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (java.nio.ByteBuffer) null);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL13.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL13.GL_CLAMP_TO_EDGE);
    }

    private static boolean ensureRefract() {
        if (failedRefract) return false;
        if (progRefract != 0) return true;
        if (!ensure3d()) return false;
        try {
            int vs = compileShader(GL20.GL_VERTEX_SHADER, VS_3D);
            int fs = compileShader(GL20.GL_FRAGMENT_SHADER, FS_REFRACT);
            progRefract = GL20.glCreateProgram();
            GL20.glAttachShader(progRefract, vs);
            GL20.glAttachShader(progRefract, fs);
            GL20.glBindAttribLocation(progRefract, 0, "aPos");
            GL20.glBindAttribLocation(progRefract, 1, "aColor");
            GL20.glBindAttribLocation(progRefract, 2, "aUv");
            GL20.glLinkProgram(progRefract);
            GL20.glDeleteShader(vs);
            GL20.glDeleteShader(fs);
            if (GL20.glGetProgrami(progRefract, GL20.GL_LINK_STATUS) == 0) {
                throw new RuntimeException("Refraction link error: " + GL20.glGetProgramInfoLog(progRefract));
            }
            uProjRefract = GL20.glGetUniformLocation(progRefract, "uProj");
            uMvRefract = GL20.glGetUniformLocation(progRefract, "uModelView");
            uTexRefract = GL20.glGetUniformLocation(progRefract, "uTex");
            uSceneRefract = GL20.glGetUniformLocation(progRefract, "uScene");
            uScreenRefract = GL20.glGetUniformLocation(progRefract, "uScreen");
            uMaxRefract = GL20.glGetUniformLocation(progRefract, "uMax");
            if (copyTex == 0) copyTex = GL11.glGenTextures();
            LOG.info("Elytra experience: refraction shader ready");
            return true;
        } catch (Throwable t) {
            failedRefract = true;
            LOG.warn("Elytra experience: refraction shader failed, the Mach cone and heat haze stay off: {}", t.toString());
            return false;
        }
    }

    /**
     * The Mach cone and heat haze: copies the frame so far, then draws the batch's triangles opaque, each pixel that
     * copy at its own place moved by the bend (FS_REFRACT), with noiseTex on unit 0 and the copy on unit 1.
     */
    public static void drawRefractBatch(Batch batch, Matrix4f projMat, Matrix4f modelViewMat, int noiseTex,
                                        boolean depthTest) {
        drawRefractBatch(batch, projMat, modelViewMat, noiseTex, depthTest, REFRACT_MAX);
    }

    /** drawRefractBatch with its own largest bend in screen heights (the bow shock bends harder than the haze). */
    public static void drawRefractBatch(Batch batch, Matrix4f projMat, Matrix4f modelViewMat, int noiseTex,
                                        boolean depthTest, float maxBend) {
        if (batch.isEmpty()) return;
        Framebuffer fb = MinecraftClient.getInstance().getFramebuffer();
        int w = fb.textureWidth;
        int h = fb.textureHeight;
        if (w <= 0 || h <= 0) return;
        // Saved before ensureRefract: its one-time setup binds the 3D program's vertex array and buffer.
        Saved saved = new Saved();
        if (!ensureRefract()) {
            saved.restore();
            return;
        }
        GL13.glActiveTexture(GL13.GL_TEXTURE1);
        copyFrame(w, h);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, noiseTex);

        GL11.glDisable(GL11.GL_BLEND);
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL11.glDepthMask(false);
        if (depthTest) GL11.glEnable(GL11.GL_DEPTH_TEST);
        else GL11.glDisable(GL11.GL_DEPTH_TEST);

        GL20.glUseProgram(progRefract);
        MAT_BUF.clear();
        projMat.get(MAT_BUF);
        GL20.glUniformMatrix4fv(uProjRefract, false, MAT_BUF);
        MAT_BUF.clear();
        modelViewMat.get(MAT_BUF);
        GL20.glUniformMatrix4fv(uMvRefract, false, MAT_BUF);
        GL20.glUniform1i(uTexRefract, 0);
        GL20.glUniform1i(uSceneRefract, 1);
        GL20.glUniform2f(uScreenRefract, w, h);
        GL20.glUniform1f(uMaxRefract, maxBend);

        GL30.glBindVertexArray(vao3d);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo3d);
        vertexBuf.flip();
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, vertexBuf, GL15.GL_STREAM_DRAW);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, batch.count());

        saved.restore();
    }

    private static int compileShader(int type, String src) {
        int id = GL20.glCreateShader(type);
        GL20.glShaderSource(id, src);
        GL20.glCompileShader(id);
        if (GL20.glGetShaderi(id, GL20.GL_COMPILE_STATUS) == 0) {
            String log = GL20.glGetShaderInfoLog(id);
            GL20.glDeleteShader(id);
            throw new RuntimeException("Shader compile error: " + log);
        }
        return id;
    }
}
