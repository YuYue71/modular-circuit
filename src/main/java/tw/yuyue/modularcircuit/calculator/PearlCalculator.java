package tw.yuyue.modularcircuit.calculator;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Stream;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.entity.Entity;
import net.minecraft.entity.TntEntity;
import net.minecraft.entity.projectile.thrown.EnderPearlEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.calculator.PearlCannon.Vec;
import tw.yuyue.modularcircuit.calculator.PearlFtl.*;
import tw.yuyue.modularcircuit.gui.CompactScreen;

/**
 * 2.3 pearl cannon calculator over PearlFtl, the port of PearlCalculatorCore (LegendsOfSky, MIT; see PearlFtl for
 * the notice), the general FTL calculator cannon builders ship their settings for. Rebuilt in 2.3 testing: the first
 * version, one screen with every TNT and pearl field, was found harder than the outside tools. Two steps now:
 * - main screen: pick the cannon, its pearl x and z, the target x and z (fill from where you stand or the block at
 *   the crosshair), Calculate; the best answer (red and blue TNT, ticks, offset, direction) is written on top and
 *   every result listed below in the chosen order; clicking a result picks it for Simulate, the pearl's flight.
 * - edit screen: the cannon itself (the four TNT corners relative to the pearl, the pearl, offset, start corner,
 *   TNT limit, dispenser groups), set up once; settings files of the original import from the clipboard or from a
 *   folder and export to the clipboard.
 * The older two TNT calculator (DichuuCraft's, any TNT positions) stays as Custom FTL (PearlCustom).
 *
 * Risk: cannons live in config/modular_circuit/pearl_cannons.json in the original's 2.71 settings format, so the file
 * opens in it too; a broken file is ignored (a default cannon is used and the next save replaces it). Imports read
 * config/modular_circuit/pearl_import/*.json and clipboard text, both from the user. Searches run on the client
 * thread when Calculate is pressed: up to 121 x MAX_TICKS^2 / 2 pearl ticks, about a tenth of a second at the cap.
 * Depends on: PearlFtl, PearlCustom, CompactScreen. Client thread only.
 */
public final class PearlCalculator implements ScreenProvider {
    public String id() { return "pearl_calculator"; }
    public String category() { return "tools"; }
    public Screen createScreen(Screen parent) { return new Main(parent); }

    /** Most ticks searched or traced, so a mistyped count cannot run for minutes. */
    static final int MAX_TICKS = 1000;
    /** Largest allowed offset from the target, in blocks. */
    static final double MAX_SPREAD = 1000;

    /** A number for a field: at most six decimals, no trailing zeros. */
    static String num(double v) {
        return BigDecimal.valueOf(v).setScale(6, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    private static String f3(double v) { return String.format(Locale.ROOT, "%.3f", v); }

    // ---- cannons -----------------------------------------------------------------------------------------------

    /** Loaded on first open; always at least one. */
    private static List<Cannon> cannons;
    private static int selected;
    private static double targetX, targetZ;
    /** The original's TNT weight for the weighted order, 0 to 100. */
    private static int weight;
    /** Session fields of the main screen that belong to no cannon. */
    private static final Map<String, String> SESSION = new HashMap<>(Map.of("ticks", "100", "spread", "10", "red", "0", "blue", "0"));
    private static int fireDirection = PearlFtl.NORTH;
    /** Result order: 0 weighted (the original's default), 1 offset, 2 ticks, 3 total TNT. */
    private static int order;
    private static final String[] ORDERS = {"weighted", "offset", "tick", "total"};

    static Path dir() { return FabricLoader.getInstance().getConfigDir().resolve("modular_circuit"); }
    static Path file() { return dir().resolve("pearl_cannons.json"); }
    static Path importDir() { return dir().resolve("pearl_import"); }

    private static void ensureLoaded() {
        if (cannons != null) return;
        cannons = new ArrayList<>();
        try {
            if (Files.isRegularFile(file())) {
                var c = PearlFtl.read(Files.readString(file(), StandardCharsets.UTF_8));
                cannons.addAll(c.cannons());
                targetX = c.targetX();
                targetZ = c.targetZ();
                weight = MathHelper.clamp(c.weight(), 0, 100);
                for (int i = 0; i < cannons.size(); i++) if (cannons.get(i).name.equals(c.selected())) selected = i;
            }
        } catch (Exception e) {
            // Unreadable or hand-broken file: start with the default cannon; the next save writes a valid file.
            cannons.clear();
        }
        if (cannons.isEmpty()) cannons.add(new Cannon());
        selected = MathHelper.clamp(selected, 0, cannons.size() - 1);
    }

    static Cannon cannon() {
        ensureLoaded();
        return cannons.get(selected);
    }

    /** Writes every cannon; false when the file could not be written. */
    private static boolean save() {
        ensureLoaded();
        try {
            Files.createDirectories(dir());
            Files.writeString(file(), PearlFtl.write(cannons, cannon().name, targetX, targetZ, weight), StandardCharsets.UTF_8);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Settings text of one cannon, to tell identical imports from different ones of the same name. */
    private static String text(Cannon c) { return PearlFtl.write(List.of(c), c.name, 0, 0, 0); }

    /** A name no other cannon has: the name itself, else "name (2)", "name (3)"... */
    private static String freeName(String name, Cannon except) {
        String base = name.isBlank() ? "Cannon" : name.strip(), out = base;
        for (int n = 2; ; n++) {
            String probe = out;
            if (cannons.stream().noneMatch(c -> c != except && c.name.equals(probe))) return out;
            out = base + " (" + n + ")";
        }
    }

    /**
     * Adds imported cannons: one identical to a cannon of the same name is skipped, one that differs gets a free
     * name. Returns the index of the first cannon added, or -1 when nothing was new.
     */
    private static int merge(List<Cannon> in) {
        ensureLoaded();
        int first = -1;
        for (var c : in) {
            String same = text(c);
            if (cannons.stream().anyMatch(o -> o.name.equals(c.name) && text(o).equals(same))) continue;
            c.name = freeName(c.name, null);
            cannons.add(c);
            if (first < 0) first = cannons.size() - 1;
        }
        return first;
    }

    // ---- reading the game ----------------------------------------------------------------------------------

    /** TNT position at the crosshair: a primed TNT, a TNT block, or the cell in front of the face looked at. */
    private static Vec3d aimedTnt(MinecraftClient client) {
        if (client.world == null) return null;
        HitResult hit = client.crosshairTarget;
        if (hit instanceof EntityHitResult e && e.getEntity() instanceof TntEntity tnt) return tnt.getPos();
        if (hit instanceof BlockHitResult b && b.getType() == HitResult.Type.BLOCK) {
            BlockPos pos = client.world.getBlockState(b.getBlockPos()).isOf(Blocks.TNT) ? b.getBlockPos() : b.getBlockPos().offset(b.getSide());
            // A primed TNT stands at the bottom center of its cell.
            return new Vec3d(pos.getX() + .5, pos.getY(), pos.getZ() + .5);
        }
        return null;
    }

    /** The ender pearl nearest the view direction within 16 blocks, or null. */
    private static Entity nearestPearl(MinecraftClient client) {
        if (client.world == null || client.player == null) return null;
        Vec3d eye = client.player.getEyePos(), dir = client.player.getRotationVec(1);
        Entity best = null;
        double score = -2;
        for (Entity e : client.world.getEntities()) {
            if (!(e instanceof EnderPearlEntity) || e.squaredDistanceTo(eye) > 256) continue;
            double s = dir.dotProduct(e.getPos().subtract(eye).normalize());
            if (s > score) { score = s; best = e; }
        }
        return best;
    }

    /** Text of a side or corner. */
    private static Text side(int d) {
        return ui(switch (d) {
            case PearlFtl.NORTH -> "pearl_north";
            case PearlFtl.SOUTH -> "pearl_south";
            case PearlFtl.EAST -> "pearl_east";
            case PearlFtl.WEST -> "pearl_west";
            case PearlFtl.NORTH_WEST -> "pearl_nw";
            case PearlFtl.NORTH_EAST -> "pearl_ne";
            case PearlFtl.SOUTH_WEST -> "pearl_sw";
            case PearlFtl.SOUTH_EAST -> "pearl_se";
            default -> "pearl_none";
        });
    }

    /** CompactScreen.t for the static helpers here, which are not screens. */
    private static Text ui(String key, Object... args) { return Text.translatable("mc.ui." + key, args); }

    /** Number in a field, or IllegalArgumentException naming the field. */
    private static double parse(String text, String key) {
        try {
            double v = Double.parseDouble(text.strip());
            if (Double.isFinite(v)) return v;
        } catch (NumberFormatException | NullPointerException ignored) {}
        throw new IllegalArgumentException(key);
    }

    private static int whole(String text, String key, int min, int max) {
        double v = parse(text, key);
        if (v < min || v > max || v != Math.rint(v)) throw new IllegalArgumentException(key);
        return (int) v;
    }

    // ---- main screen ---------------------------------------------------------------------------------------

    private static final class Main extends CompactScreen {
        private static final int ROW = 10, BW = 84, STATUS = 124, TABLE = 138;
        private final Map<String, String> fields = new HashMap<>();
        private List<String> header = List.of();
        private List<String[]> rows = List.of();
        /** Results behind the rows (none while a trace is shown), for a click to pick one. */
        private List<Result> results = List.of();
        private Search search;
        private int scroll;
        private Text status = ui("pearl_ftl_hint");
        private int statusColor = DIM;

        Main(Screen parent) { super(parent, "pearl_calculator"); }

        @Override protected void init() {
            ensureLoaded();
            layout(430, 312);
            var c = cannon();
            fields.put("px", num(c.pearl.x()));
            fields.put("pz", num(c.pearl.z()));
            fields.put("max_tnt", Integer.toString(c.maxTnt));
            fields.put("tx", num(targetX));
            fields.put("tz", num(targetZ));
            fields.putAll(SESSION);
            button(span - 62, 2, 62, Text.translatable("mc.gui.back"), this::close);
            button(span - 62 - 4 - BW, 2, BW, t("pearl_custom"), () -> client.setScreen(new PearlCustom(this)));

            int lx = 60, fw = (span - lx - BW - 12) / 2;
            button(lx, 24, span - lx - BW - 4, Text.literal(c.name + "  (" + (selected + 1) + "/" + cannons.size() + ")"), () -> {
                save();
                selected = (selected + 1) % cannons.size();
                clearReset();
            });
            button(span - BW, 24, BW, t("pearl_edit"), () -> client.setScreen(new Edit(this)));

            value(lx, 44, fw, "px", s -> cannon().pearl = new Vec(parse(s, "px"), cannon().pearl.y(), cannon().pearl.z()));
            value(lx + fw + 4, 44, fw, "pz", s -> cannon().pearl = new Vec(cannon().pearl.x(), cannon().pearl.y(), parse(s, "pz")));
            button(span - BW, 44, BW, t("pearl_nearby"), this::fillPearl);

            value(lx, 64, fw, "tx", s -> targetX = parse(s, "tx"));
            value(lx + fw + 4, 64, fw, "tz", s -> targetZ = parse(s, "tz"));
            button(span - BW, 64, BW / 2 - 2, t("pearl_here"), this::fillHere);
            button(span - BW / 2 + 2, 64, BW / 2 - 2, t("pearl_aim"), this::fillAim);

            int pw = (span - BW - 4) / 3;
            for (int i = 0; i < 3; i++) {
                String key = List.of("max_tnt", "ticks", "spread").get(i);
                value(i * pw + pw - 50, 84, 48, key, key.equals("max_tnt")
                        ? s -> cannon().maxTnt = whole(s, "max_tnt", 0, Integer.MAX_VALUE) : s -> SESSION.put(key, s));
            }
            button(span - BW, 84, BW, t("pearl_calc"), this::calculate);

            value(26, 104, 44, "red", s -> SESSION.put("red", s));
            value(100, 104, 44, "blue", s -> SESSION.put("blue", s));
            button(148, 104, 78, t("pearl_dir", side(fireDirection)), () -> {
                int at = 0;
                while (PearlFtl.SIDES[at] != fireDirection) at++;
                fireDirection = PearlFtl.SIDES[(at + 1) % 4];
                clearAndInit();
            });
            button(230, 104, span - BW - 4 - 234, t("pearl_order", t("pearl_order_" + ORDERS[order])), () -> {
                order = (order + 1) % ORDERS.length;
                if (search != null && !results.isEmpty()) show(search);
                clearAndInit();
            });
            button(span - BW, 104, BW, t("pearl_simulate"), this::simulate);
        }

        /** Re-reads the fields from the selected cannon (after switching cannons or editing). */
        private void clearReset() {
            rows = List.of();
            results = List.of();
            search = null;
            status = ui("pearl_ftl_hint");
            statusColor = DIM;
            clearAndInit();
        }

        /** A number field: the text is kept, and applied through apply when it parses. */
        private void value(int x, int y, int w, String key, Consumer<String> apply) {
            field(x, y, w, 24, fields.get(key), Text.literal(key), s -> {
                fields.put(key, s);
                try { apply.accept(s); } catch (IllegalArgumentException ignored) { /* reported on Calculate */ }
            });
        }

        private void say(Text text, int color) { status = text; statusColor = color; }

        private void fillPearl() {
            Entity p = nearestPearl(client);
            if (p == null) { say(t(client.world == null ? "pearl_no_world" : "pearl_no_pearl"), RED); return; }
            var c = cannon();
            c.pearl = new Vec(p.getX(), c.pearl.y(), p.getZ());
            say(t("pearl_filled_pearl"), GOLD);
            clearAndInit();
        }

        private void fillHere() {
            if (client.player == null) { say(t("pearl_no_world"), RED); return; }
            targetX = client.player.getX();
            targetZ = client.player.getZ();
            say(t("pearl_filled_target"), GOLD);
            clearAndInit();
        }

        /** Target from the block at the crosshair, as far as the view distance: its center. */
        private void fillAim() {
            var cam = client.getCameraEntity();
            if (cam == null || client.world == null) { say(t("pearl_no_world"), RED); return; }
            HitResult hit = cam.raycast(client.options.getClampedViewDistance() * 16.0, 1, false);
            if (!(hit instanceof BlockHitResult b) || hit.getType() != HitResult.Type.BLOCK) { say(t("pearl_no_target"), RED); return; }
            targetX = b.getBlockPos().getX() + .5;
            targetZ = b.getBlockPos().getZ() + .5;
            say(t("pearl_filled_target"), GOLD);
            clearAndInit();
        }

        /** The label a player sees for a field key, for the bad value message. */
        private String label(String key) {
            return switch (key) {
                case "px" -> t("pearl_pearl").getString() + " X";
                case "pz" -> t("pearl_pearl").getString() + " Z";
                case "tx" -> t("pearl_target").getString() + " X";
                case "tz" -> t("pearl_target").getString() + " Z";
                case "max_tnt" -> t("pearl_max_tnt").getString();
                case "ticks" -> t("pearl_max_ticks").getString();
                case "spread" -> t("pearl_spread").getString();
                case "red" -> t("pearl_red").getString();
                case "blue" -> t("pearl_blue").getString();
                default -> key;
            };
        }

        /** Applies every field, or reports the first bad one and returns false. */
        private boolean apply() {
            try {
                var c = cannon();
                c.pearl = new Vec(parse(fields.get("px"), "px"), c.pearl.y(), parse(fields.get("pz"), "pz"));
                c.maxTnt = whole(fields.get("max_tnt"), "max_tnt", 0, Integer.MAX_VALUE);
                targetX = parse(fields.get("tx"), "tx");
                targetZ = parse(fields.get("tz"), "tz");
                whole(fields.get("ticks"), "ticks", 1, MAX_TICKS);
                double spread = parse(fields.get("spread"), "spread");
                if (spread <= 0 || spread > MAX_SPREAD) throw new IllegalArgumentException("spread");
                return true;
            } catch (IllegalArgumentException e) {
                say(t("pearl_ftl_bad", label(e.getMessage())), RED);
                rows = List.of();
                return false;
            }
        }

        private void calculate() {
            if (!apply()) return;
            save();
            var c = cannon();
            var s = PearlFtl.search(c, targetX, targetZ, whole(fields.get("ticks"), "ticks", 1, MAX_TICKS), parse(fields.get("spread"), "spread"));
            scroll = 0;
            if (s == null) {
                search = null;
                results = List.of();
                rows = List.of();
                say(t("pearl_ftl_unsolvable"), RED);
                return;
            }
            fireDirection = s.direction();
            show(s);
            clearAndInit();
        }

        /** Lists a search's results in the chosen order and writes the best one on top. */
        private void show(Search s) {
            search = s;
            var list = new ArrayList<>(s.results());
            list.sort(switch (order) {
                case 1 -> PearlFtl.BY_DISTANCE;
                case 2 -> PearlFtl.BY_TICK;
                case 3 -> PearlFtl.BY_TOTAL;
                default -> PearlFtl.weighted(weight, s);
            });
            results = list;
            var c = cannon();
            boolean groups = !c.redGroups.isEmpty() || !c.blueGroups.isEmpty();
            var h = new ArrayList<>(List.of(col("tick"), col("red"), col("blue"), col("total"), col("offset"), col("landing")));
            if (groups) h.add(col("groups"));
            header = h;
            var out = new ArrayList<String[]>();
            for (Result r : list) {
                var row = new ArrayList<>(List.of(Integer.toString(r.tick()), Integer.toString(r.red()), Integer.toString(r.blue()),
                        Integer.toString(r.total()), f3(r.distance()), f3(r.position().x()) + ", " + f3(r.position().z())));
                if (groups) row.add(groups(c.redGroups, r.red()) + " / " + groups(c.blueGroups, r.blue()));
                out.add(row.toArray(String[]::new));
            }
            rows = out;
            if (list.isEmpty()) {
                say(t("pearl_ftl_none", fields.get("ticks"), fields.get("spread")), RED);
                return;
            }
            Result best = list.get(0);
            SESSION.put("red", Integer.toString(best.red()));
            SESSION.put("blue", Integer.toString(best.blue()));
            say(t("pearl_ftl_best", best.red(), best.blue(), best.tick(), f3(best.distance()), side(s.direction()),
                    String.format(Locale.ROOT, "%.1f", s.angle())), GOLD);
        }

        /** Dispenser groups making a count, "32+2", with what is left over when they cannot make it exactly. */
        private String groups(List<Integer> groups, int amount) {
            if (groups.isEmpty()) return "-";
            var used = PearlFtl.combination(groups, amount);
            int left = used.remove(used.size() - 1);
            String s = used.isEmpty() ? "0" : String.join("+", used.stream().map(String::valueOf).toList());
            return left == 0 ? s : s + " (" + t("pearl_left", left).getString() + ")";
        }

        private void simulate() {
            if (!apply()) return;
            int red, blue, ticks;
            try {
                red = whole(fields.get("red"), "red", 0, Integer.MAX_VALUE);
                blue = whole(fields.get("blue"), "blue", 0, Integer.MAX_VALUE);
                ticks = whole(fields.get("ticks"), "ticks", 1, MAX_TICKS);
            } catch (IllegalArgumentException e) {
                say(t("pearl_ftl_bad", label(e.getMessage())), RED);
                return;
            }
            save();
            results = List.of();
            search = null;
            scroll = 0;
            header = List.of(col("tick"), col("position"), col("motion"), col("chunk"));
            var out = new ArrayList<String[]>();
            for (State st : PearlFtl.trace(cannon(), red, blue, ticks, fireDirection)) {
                Vec p = st.position(), m = st.motion();
                out.add(new String[] {Integer.toString(st.tick()), f3(p.x()) + ", " + f3(p.y()) + ", " + f3(p.z()),
                        f3(m.x()) + ", " + f3(m.y()) + ", " + f3(m.z()),
                        Math.floorDiv(MathHelper.floor(p.x()), 16) + ", " + Math.floorDiv(MathHelper.floor(p.z()), 16)});
            }
            rows = out;
            say(t("pearl_ftl_traced", red, blue, side(fireDirection)), GOLD);
        }

        private String col(String key) { return t("pearl_col_" + key).getString(); }

        /** Column starts, laid out for a 430 px panel and scaled to the actual width. */
        private int[] columns() {
            int[] at = results.isEmpty() && search == null && header.size() == 4 ? new int[] {0, 30, 160, 300}
                    : new int[] {0, 30, 70, 110, 150, 195, 315};
            for (int i = 0; i < at.length; i++) at[i] = at[i] * span / 430;
            return at;
        }

        /** Table rows that fit above the panel's bottom, one line kept for the "rows a to b of n" note. */
        private int visible() {
            int bottom = height - Math.max(2, top - 2) - 6;
            return Math.max(1, (bottom - (top + TABLE + 12)) / ROW - 1);
        }

        @Override public boolean mouseClicked(double mx, double my, int button) {
            if (super.mouseClicked(mx, my, button)) return true;
            int r = (int) Math.floor((my - (top + TABLE + 12)) / ROW);
            if (results.isEmpty() || r < 0 || r >= Math.min(visible(), rows.size() - scroll)) return false;
            Result picked = results.get(scroll + r);
            SESSION.put("red", Integer.toString(picked.red()));
            SESSION.put("blue", Integer.toString(picked.blue()));
            if (search != null) fireDirection = search.direction();
            say(t("pearl_ftl_picked", picked.red(), picked.blue(), picked.tick()), GOLD);
            clearAndInit();
            return true;
        }

        @Override public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
            if (my >= top + TABLE) {
                scroll = Math.max(0, Math.min(Math.max(0, rows.size() - visible()), scroll - (int) Math.signum(vertical) * 3));
                return true;
            }
            return super.mouseScrolled(mx, my, horizontal, vertical);
        }

        @Override public void removed() { save(); }

        @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
            super.renderBackground(ctx, mx, my, delta);
            line(ctx, 0, 28, 58, t("pearl_cannon").getString(), WHITE);
            line(ctx, 0, 48, 58, t("pearl_pearl").getString() + " X Z", DIM);
            line(ctx, 0, 68, 58, t("pearl_target").getString() + " X Z", DIM);
            int pw = (span - BW - 4) / 3;
            for (int i = 0; i < 3; i++)
                line(ctx, i * pw, 88, pw - 54, t(List.of("pearl_max_tnt", "pearl_max_ticks", "pearl_spread").get(i)).getString(), DIM);
            line(ctx, 0, 108, 24, t("pearl_red").getString(), DIM);
            line(ctx, 74, 108, 24, t("pearl_blue").getString(), DIM);
            line(ctx, 0, STATUS, span, status.getString(), statusColor);
            int[] cols = columns();
            for (int i = 0; i < header.size(); i++) {
                int end = i + 1 < header.size() ? cols[i + 1] : span;
                line(ctx, cols[i], TABLE, end - cols[i] - 4, header.get(i), WHITE);
            }
            int shown = Math.min(visible(), rows.size() - scroll);
            for (int r = 0; r < shown; r++) {
                String[] row = rows.get(scroll + r);
                int color = scroll + r == 0 && !results.isEmpty() ? GOLD : WHITE;
                for (int i = 0; i < row.length; i++) {
                    int end = i + 1 < row.length ? cols[i + 1] : span;
                    line(ctx, cols[i], TABLE + 12 + r * ROW, end - cols[i] - 4, row[i], color);
                }
            }
            if (rows.size() > shown) line(ctx, 0, TABLE + 12 + shown * ROW, span, t("pearl_more", scroll + 1, scroll + shown, rows.size()).getString(), DIM);
        }
    }

    // ---- edit screen ---------------------------------------------------------------------------------------

    private static final class Edit extends CompactScreen {
        private static final int BW = 62, GAP = 19;
        private static final String[] CORNER_KEYS = {"nw", "ne", "sw", "se"};
        private final Map<String, String> fields = new HashMap<>();
        /** Fields whose text does not parse; their cannon values stay as they were. */
        private final Set<String> bad = new HashSet<>();
        private Cannon work;
        private Text status = ui("pearl_edit_hint");
        private int statusColor = DIM;

        Edit(Screen parent) {
            super(parent, "pearl_calculator");
            load();
        }

        /** Starts editing a copy of the selected cannon. */
        private void load() {
            work = cannon().copy();
            bad.clear();
            fields.clear();
            fields.put("name", work.name);
            for (int i = 0; i < 4; i++) vecFields("c" + i, work.corner(PearlFtl.CORNERS[i]));
            vecFields("p", work.pearl);
            vecFields("m", work.motion);
            fields.put("ox", num(work.offsetX));
            fields.put("oz", num(work.offsetZ));
            fields.put("max_tnt", Integer.toString(work.maxTnt));
            fields.put("weight", Integer.toString(weight));
            fields.put("rg", join(work.redGroups));
            fields.put("bg", join(work.blueGroups));
        }

        private void vecFields(String key, Vec v) {
            fields.put(key + "x", num(v.x()));
            fields.put(key + "y", num(v.y()));
            fields.put(key + "z", num(v.z()));
        }

        private static String join(List<Integer> list) { return String.join(", ", list.stream().map(String::valueOf).toList()); }

        private static List<Integer> groups(String s) {
            var out = new ArrayList<Integer>();
            for (String part : s.split("[,\\s]+")) {
                if (part.isBlank()) continue;
                try {
                    int n = Integer.parseInt(part);
                    if (n <= 0) throw new IllegalArgumentException();
                    out.add(n);
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException(part);
                }
            }
            return out;
        }

        /** The title, then which page this is. */
        @Override protected int titleWidth() { return textRenderer.getWidth(title) + 4; }

        @Override protected void init() {
            layout(430, 250);
            button(span - 62, 2, 62, Text.translatable("mc.gui.back"), this::close);
            int lx = 66, fw = (span - lx - BW - 12) / 3, y = 22;
            int bw = 50;
            text(lx, y, span - lx - 3 * (bw + 4), "name", s -> work.name = s);
            button(span - 3 * bw - 8, y, bw, t("pearl_new"), () -> add(new Cannon(), t("pearl_cannon_n", cannons.size() + 1).getString()));
            button(span - 2 * bw - 4, y, bw, t("pearl_duplicate"), () -> { commit(); add(cannon().copy(), cannon().name); });
            button(span - bw, y, bw, t("pearl_delete"), this::delete);
            for (int i = 0; i < 4; i++) {
                int corner = PearlFtl.CORNERS[i];
                y += GAP;
                vector(lx, y, fw, "c" + i, v -> work.corner(corner, v));
                button(span - BW, y, BW, t("pearl_aim"), () -> fillCorner(corner));
            }
            y += GAP;
            vector(lx, y, fw, "p", v -> work.pearl = v);
            button(span - BW, y, BW, t("pearl_nearby"), this::fillPearl);
            y += GAP;
            vector(lx, y, fw, "m", v -> work.motion = v);
            y += GAP;
            number(lx, y, 44, "ox", v -> work.offsetX = v);
            number(lx + 48, y, 44, "oz", v -> work.offsetZ = v);
            button(lx + 100, y, 130, t("pearl_start", side(work.red), side(work.blue())), () -> {
                int at = 0;
                while (PearlFtl.CORNERS[at] != work.red) at++;
                work.red = PearlFtl.CORNERS[(at + 1) % 4];
                clearAndInit();
            });
            text(span - 56, y, 56, "max_tnt", s -> work.maxTnt = whole(s, "max_tnt", 0, Integer.MAX_VALUE));
            y += GAP;
            int gw = (span - lx - 66 - 4 - 92) / 2;
            text(lx, y, gw, "rg", t("pearl_groups_hint"), s -> work.redGroups = groups(s));
            text(lx + gw + 4 + 62, y, gw, "bg", t("pearl_groups_hint"), s -> work.blueGroups = groups(s));
            text(span - 30, y, 30, "weight", s -> whole(s, "weight", 0, 100));
            y += GAP;
            int iw = (span - 12) / 4;
            button(0, y, iw, t("pearl_import_clip"), this::importClipboard);
            button(iw + 4, y, iw, t("pearl_export_clip"), this::exportClipboard);
            button(2 * (iw + 4), y, iw, t("pearl_import_dir"), this::importFolder);
            button(3 * (iw + 4), y, iw, t("pearl_open_dir"), this::openFolder);
        }

        /** A text field applied through apply when it parses; a bad one is remembered and named on leaving. */
        private void text(int x, int y, int w, String key, Consumer<String> apply) { text(x, y, w, key, Text.literal(key), apply); }

        private void text(int x, int y, int w, String key, Text hint, Consumer<String> apply) {
            field(x, y, w, 256, fields.get(key), hint, s -> {
                fields.put(key, s);
                try {
                    apply.accept(s);
                    bad.remove(key);
                } catch (IllegalArgumentException e) {
                    bad.add(key);
                }
            });
        }

        private void number(int x, int y, int w, String key, java.util.function.DoubleConsumer apply) {
            text(x, y, w, key, s -> apply.accept(parse(s, key)));
        }

        /** Three number fields for a vector; the vector is applied when all three parse. */
        private void vector(int x, int y, int w, String key, Consumer<Vec> apply) {
            for (int i = 0; i < 3; i++) {
                String k = key + "xyz".charAt(i);
                text(x + i * (w + 4), y, w, k, s -> apply.accept(new Vec(parse(fields.get(key + "x"), key + "x"),
                        parse(fields.get(key + "y"), key + "y"), parse(fields.get(key + "z"), key + "z"))));
            }
        }

        private void say(Text text, int color) { status = text; statusColor = color; }

        /** Puts the edited cannon back in the list under a free name and saves; true when the file was written. */
        private boolean commit() {
            work.name = freeName(work.name, cannons.get(selected));
            if (fields.get("weight") != null) try { weight = whole(fields.get("weight"), "weight", 0, 100); } catch (IllegalArgumentException ignored) {}
            cannons.set(selected, work);
            work = work.copy();
            return save();
        }

        private void add(Cannon c, String name) {
            commit();
            c.name = freeName(name, null);
            cannons.add(c);
            selected = cannons.size() - 1;
            load();
            say(t("pearl_added", c.name), GOLD);
            clearAndInit();
        }

        private void delete() {
            if (cannons.size() == 1) { say(t("pearl_keep_one"), RED); return; }
            String name = cannons.get(selected).name;
            cannons.remove(selected);
            selected = Math.max(0, selected - 1);
            save();
            load();
            say(t("pearl_deleted", name), GOLD);
            clearAndInit();
        }

        /** A TNT corner from the crosshair, stored relative to the pearl's x and z as the original expects. */
        private void fillCorner(int corner) {
            Vec3d at = aimedTnt(client);
            if (at == null) { say(t(client.world == null ? "pearl_no_world" : "pearl_fill_none"), RED); return; }
            work.corner(corner, new Vec(at.x - work.pearl.x(), at.y, at.z - work.pearl.z()));
            for (int i = 0; i < 4; i++) if (PearlFtl.CORNERS[i] == corner) vecFields("c" + i, work.corner(corner));
            say(t("pearl_corner_filled"), GOLD);
            clearAndInit();
        }

        private void fillPearl() {
            Entity p = nearestPearl(client);
            if (p == null) { say(t(client.world == null ? "pearl_no_world" : "pearl_no_pearl"), RED); return; }
            work.pearl = new Vec(p.getX(), p.getY(), p.getZ());
            Vec3d v = p.getVelocity();
            work.motion = new Vec(v.x, v.y, v.z);
            vecFields("p", work.pearl);
            vecFields("m", work.motion);
            say(t("pearl_filled"), GOLD);
            clearAndInit();
        }

        /** Takes the imported cannons in, selects the first new one and reports how many came in. */
        private void took(List<Cannon> in, int files) {
            commit();
            int before = cannons.size(), first = merge(in);
            if (first >= 0) selected = first;
            save();
            load();
            say(t("pearl_imported", cannons.size() - before, files), GOLD);
            clearAndInit();
        }

        private void importClipboard() {
            try {
                took(PearlFtl.read(client.keyboard.getClipboard()).cannons(), 1);
            } catch (RuntimeException e) {
                say(t("pearl_import_bad"), RED);
            }
        }

        private void importFolder() {
            var in = new ArrayList<Cannon>();
            int files = 0, broken = 0;
            try {
                Files.createDirectories(importDir());
                try (Stream<Path> list = Files.list(importDir())) {
                    for (Path p : list.filter(f -> f.toString().toLowerCase(Locale.ROOT).endsWith(".json")).sorted().toList()) {
                        try {
                            in.addAll(PearlFtl.read(Files.readString(p, StandardCharsets.UTF_8)).cannons());
                            files++;
                        } catch (Exception e) {
                            broken++;
                        }
                    }
                }
            } catch (Exception e) {
                say(t("pearl_save_failed"), RED);
                return;
            }
            if (files == 0) { say(t("pearl_import_none", broken), RED); return; }
            took(in, files);
        }

        private void exportClipboard() {
            commit();
            client.keyboard.setClipboard(PearlFtl.write(cannons, cannon().name, targetX, targetZ, weight));
            say(t("pearl_exported", cannons.size()), GOLD);
        }

        private void openFolder() {
            try {
                Files.createDirectories(importDir());
                Util.getOperatingSystem().open(importDir().toUri());
            } catch (Exception e) {
                say(t("pearl_save_failed"), RED);
            }
        }

        @Override public void close() {
            boolean written = commit();
            if (!bad.isEmpty()) {
                // Leave with the last good values but say which fields were not taken.
                parentNotice(t("pearl_edit_bad", String.join(", ", bad)));
            } else if (!written) parentNotice(t("pearl_save_failed"));
            client.setScreen(parent);
        }

        private void parentNotice(Text text) {
            if (parent instanceof Main m) m.say(text, RED);
        }

        @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
            super.renderBackground(ctx, mx, my, delta);
            line(ctx, titleWidth() + 4, 6, span - titleWidth() - 70, t("pearl_edit_title").getString(), DIM);
            int y = 22;
            line(ctx, 0, y + 4, 64, t("pearl_name").getString(), WHITE);
            for (int i = 0; i < 4; i++) { y += GAP; line(ctx, 0, y + 4, 64, t("pearl_corner_" + CORNER_KEYS[i]).getString(), DIM); }
            y += GAP;
            line(ctx, 0, y + 4, 64, t("pearl_pearl_pos").getString(), DIM);
            y += GAP;
            line(ctx, 0, y + 4, 64, t("pearl_pearl_motion").getString(), DIM);
            y += GAP;
            int lx = 66;
            line(ctx, 0, y + 4, 64, t("pearl_offset").getString() + " X Z", DIM);
            line(ctx, lx + 234, y + 4, span - 56 - lx - 236, t("pearl_max_tnt").getString(), DIM);
            y += GAP;
            int gw = (span - lx - 66 - 4 - 92) / 2;
            line(ctx, 0, y + 4, 64, t("pearl_red_groups").getString(), DIM);
            line(ctx, lx + gw + 4, y + 4, 60, t("pearl_blue_groups").getString(), DIM);
            line(ctx, span - 92, y + 4, 60, t("pearl_weight").getString(), DIM);
            y += 2 * GAP;
            line(ctx, 0, y + 2, span, status.getString(), statusColor);
        }
    }
}
