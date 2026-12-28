package tw.yuyue.origo.visual;

import java.util.*;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.biome.Biome;
import tw.yuyue.origo.api.HudRenderer;
import tw.yuyue.origo.api.Setting;
import static tw.yuyue.origo.api.Setting.*;

/**
 * Biome display (Visuals tab): the extent of the biome the player stands in, on one layer. A flood fill from the
 * player's column on that layer over horizontally adjacent blocks with the same biome as World.getBiome reports it
 * (what F3 shows, also what spawning reads), within a square radius; its border is drawn as lines at the layer's
 * height, through blocks by default. Biomes are 3D, so only one layer is shown (user decision, after the review).
 * The layer (user decision: the lines must not follow every step): a fixed Y the player sets, or the player's height,
 * which the lines keep until the feet are SLACK blocks above or below them, so steps, bumps and jumps leave them put.
 * A border edge against another biome is drawn in the layer's color; one where the fill stopped at the radius or at
 * a chunk this client has not loaded is gray, since the biome may go on there. A HUD line names the biome and the
 * size of the layer.
 * The fill runs over several ticks (BUDGET lookups each) and the last finished pass stays shown while the next runs;
 * a new pass starts once the player moved 4 blocks or more, the layer changed, the biome at the player's column on
 * the layer changed, or after 5 s.
 * Depends on: Visuals.Overlay (settings, xray and opacity), Painter.line, the biome translation keys of vanilla.
 */
final class BiomeView extends Visuals.Overlay implements HudRenderer {
    private final Setting<Integer> range = integer("radius", 64, 8, 128);
    private final Setting<String> hud = choice("hud", "top_right", "top_right", "top_left", "off");
    private final Setting<String> height = choice("height", "follow", "follow", "fixed");
    /** The fixed layer, overworld build limits; another dimension's limits clamp it (layer). */
    private final Setting<Integer> fixedY = integer("fixed_y", 64, -64, 319);
    /** How far (blocks) the feet may move up or down before the following lines move to them: more than a jump. */
    private static final int SLACK = 3;
    private static final int BUDGET = 6000, BORDER = 0x7fe0ff, LIMIT = 0x9a9a9a, MAX_SEGMENTS = 8192;
    /** Edge kinds while the border is built: none, against another biome, at the radius or unloaded land. */
    private static final byte NONE = 0, OTHER = 1, OPEN = 2;

    /** A finished pass: the biome, its block count on the layer, the layer's Y, and its border as merged segments. */
    private record Pass(RegistryEntry<Biome> biome, int blocks, int y, boolean open, boolean truncated, int[] segments, byte[] kinds) {}
    private Pass shown;

    // The pass under way: a breadth-first fill over the (2r+1)^2 square around origin, index = (dx+r) + (dz+r)*side.
    private ClientWorld world;
    private BlockPos origin;
    private RegistryEntry<Biome> target;
    private int r, side, head, tail, blocks;
    private int[] queue;
    private BitSet seen, inside, other;
    private boolean open, running;
    private long startedAt;
    private final BlockPos.Mutable probe = new BlockPos.Mutable();

    BiomeView() { options.addAll(List.of(range, height, fixedY, hud, opacity, xray)); }

    public String id() { return "biome_view"; }

    public void onDisable() { shown = null; running = false; world = null; origin = null; target = null; queue = null; seen = inside = other = null; }

    public void tick() {
        var client = MinecraftClient.getInstance();
        if (client.world == null || client.player == null) return;
        if (client.world != world) { onDisable(); world = client.world; }
        var feet = client.player.getBlockPos();
        var at = new BlockPos(feet.getX(), layer(feet.getY()), feet.getZ());
        // Never publish a fill for a previous layer, biome or distant column. Small steps can finish.
        if (origin != null && (invalidated(origin, at, r, range.get()) || !world.getBiome(at).equals(target))) {
            running = false;
            shown = null;
        }
        if (!running && stale(at)) start(at);
        if (running) step();
    }

    /**
     * The Y of the layer to scan and draw: the fixed height, or the player's, kept while the feet stay within SLACK
     * blocks of the layer last scanned; clamped to the world's build limits (the Nether and the End are lower).
     */
    private int layer(int feetY) {
        int y;
        if (height.get().equals("fixed")) y = fixedY.get();
        else {
            int last = running && origin != null ? origin.getY() : shown != null ? shown.y : feetY;
            y = Math.abs(feetY - last) >= SLACK ? feetY : last;
        }
        return MathHelper.clamp(y, world.getBottomY(), world.getTopY() - 1);
    }

    /** Restart a partial fill only for a changed layer, setting or substantial displacement. */
    static boolean invalidated(BlockPos origin, BlockPos at, int radius, int wanted) {
        return at.getY() != origin.getY() || radius != wanted
                || Math.max(Math.abs(at.getX() - origin.getX()), Math.abs(at.getZ() - origin.getZ())) >= Math.max(8, radius / 2);
    }

    /** Ordinary movement refreshes the last finished pass without starving a long scan. */
    private boolean stale(BlockPos at) {
        return shown == null || origin == null || Util.getMeasuringTimeMs() - startedAt > 5000
                || Math.abs(at.getX() - origin.getX()) + Math.abs(at.getZ() - origin.getZ()) >= 4;
    }

    private void start(BlockPos at) {
        origin = at.toImmutable();
        r = range.get();
        side = 2 * r + 1;
        int cells = side * side;
        queue = new int[cells];
        seen = new BitSet(cells);
        inside = new BitSet(cells);
        other = new BitSet(cells);
        target = world.getBiome(origin);
        int first = r + r * side;
        seen.set(first);
        inside.set(first);
        queue[0] = first;
        head = 0;
        tail = 1;
        blocks = 1;
        open = false;
        running = true;
        startedAt = Util.getMeasuringTimeMs();
    }

    /** Up to BUDGET biome lookups of the fill; builds the border when the queue runs dry. */
    private void step() {
        var chunks = world.getChunkManager();
        int y = origin.getY(), lookups = 0;
        while (head < tail && lookups < BUDGET) {
            int cell = queue[head++], cx = cell % side, cz = cell / side;
            for (int d = 0; d < 4; d++) {
                int nx = cx + (d == 0 ? 1 : d == 1 ? -1 : 0), nz = cz + (d == 2 ? 1 : d == 3 ? -1 : 0);
                if (nx < 0 || nz < 0 || nx >= side || nz >= side) { open = true; continue; }
                int n = nx + nz * side;
                if (seen.get(n)) continue;
                seen.set(n);
                int bx = origin.getX() + nx - r, bz = origin.getZ() + nz - r;
                // Unloaded land stays unseen as a biome: neither inside nor another biome, an open edge.
                if (!chunks.isChunkLoaded(bx >> 4, bz >> 4)) { open = true; continue; }
                lookups++;
                if (world.getBiome(probe.set(bx, y, bz)).equals(target)) {
                    inside.set(n);
                    queue[tail++] = n;
                    blocks++;
                } else other.set(n);
            }
        }
        if (head < tail) return;
        running = false;
        shown = border();
        queue = null;
        seen = other = null;
    }

    /** The kind of the edge between an inside cell and its neighbor (nx, nz). */
    private byte edge(int nx, int nz) {
        if (nx < 0 || nz < 0 || nx >= side || nz >= side) return OPEN;
        int n = nx + nz * side;
        return inside.get(n) ? NONE : other.get(n) ? OTHER : OPEN;
    }

    /** Merges the inside cells' edges into runs along rows (north and south) and columns (west and east). */
    private Pass border() {
        var segments = new ArrayList<int[]>();
        boolean truncated = false;
        int ox = origin.getX() - r, oz = origin.getZ() - r;
        // dir 0: north edge (line along x at z), 1: south (at z + 1), 2: west (line along z at x), 3: east (at x + 1).
        for (int dir = 0; dir < 4; dir++) {
            boolean rows = dir < 2;
            for (int a = 0; a < side; a++) {
                int runStart = -1;
                byte runKind = NONE;
                for (int b = 0; b <= side; b++) {
                    byte kind = NONE;
                    if (b < side) {
                        int x = rows ? b : a, z = rows ? a : b;
                        if (inside.get(x + z * side)) kind = switch (dir) {
                            case 0 -> edge(x, z - 1);
                            case 1 -> edge(x, z + 1);
                            case 2 -> edge(x - 1, z);
                            default -> edge(x + 1, z);
                        };
                    }
                    if (kind == runKind) continue;
                    if (runKind != NONE && segments.size() >= MAX_SEGMENTS) truncated = true;
                else if (runKind != NONE) {
                        int line = a + (dir == 1 || dir == 3 ? 1 : 0);
                        segments.add(rows ? new int[]{ox + runStart, oz + line, ox + b, oz + line, runKind}
                                : new int[]{ox + line, oz + runStart, ox + line, oz + b, runKind});
                    }
                    runStart = b;
                    runKind = kind;
                }
            }
        }
        var coords = new int[segments.size() * 4];
        var kinds = new byte[segments.size()];
        for (int i = 0; i < segments.size(); i++) {
            var s = segments.get(i);
            System.arraycopy(s, 0, coords, i * 4, 4);
            kinds[i] = (byte) s[4];
        }
        return new Pass(target, blocks, origin.getY(), open, truncated, coords, kinds);
    }

    void draw(WorldRenderContext ctx, Painter p) {
        var s = shown;
        if (s == null) return;
        double y = s.y + .05;
        for (int i = 0; i < s.kinds.length; i++) {
            int[] c = s.segments;
            p.line(c[i * 4], y, c[i * 4 + 1], c[i * 4 + 2], y, c[i * 4 + 3], s.kinds[i] == OTHER ? BORDER : LIMIT, 1.5, false);
        }
    }

    public void renderHud(DrawContext ctx, float delta) {
        var client = MinecraftClient.getInstance();
        if (hud.get().equals("off") || client.options.hudHidden || client.player == null) return;
        var s = shown;
        String text = s == null ? I18n.translate("mc.feature.biome_view.scanning")
                : I18n.translate(s.open ? "mc.feature.biome_view.hud_line_open" : "mc.feature.biome_view.hud_line", name(s.biome), s.blocks, s.y);
        if (s != null && s.truncated) text = I18n.translate("mc.feature.biome_view.truncated") + " " + text;
        var font = client.textRenderer;
        int available = Math.max(1, ctx.getScaledWindowWidth() - 12);
        if (font.getWidth(text) > available) text = font.trimToWidth(text, Math.max(0, available - font.getWidth("..."))) + "...";
        int w = font.getWidth(text);
        // Top right below the status effect icons (vanilla draws good effects in a row at y 1 and bad ones at y 27),
        // or top left below the lines other overlays keep there. Leave room for the tick monitor's first row.
        boolean left = hud.get().equals("top_left");
        int y = left ? 44 : 17;
        if (!left) for (var effect : client.player.getStatusEffects()) {
            if (!effect.shouldShowIcon()) continue;
            y = Math.max(y, effect.getEffectType().isBeneficial() ? 30 : 56);
        }
        int x = left ? 6 : ctx.getScaledWindowWidth() - w - 6;
        ctx.fill(x - 2, y - 2, x + w + 2, y + 10, 0x90000000);
        ctx.drawTextWithShadow(font, text, x, y, BORDER);
    }

    private static String name(RegistryEntry<Biome> biome) {
        return biome.getKey().map(k -> I18n.translate("biome." + k.getValue().getNamespace() + "." + k.getValue().getPath()))
                .orElse("?");
    }
}
