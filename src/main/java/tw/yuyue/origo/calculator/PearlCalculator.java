package tw.yuyue.origo.calculator;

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
import tw.yuyue.origo.api.*;
import tw.yuyue.origo.calculator.PearlCannon.Vec;
import tw.yuyue.origo.calculator.PearlFtl.Cannon;
import tw.yuyue.origo.calculator.PearlSolver.*;
import tw.yuyue.origo.gui.CompactScreen;

/**
 * Pearl cannon calculator over PearlSolver (the game's own physics) and PearlFtl (the cannon and its files, from
 * PearlCalculatorCore, LegendsOfSky, MIT; see PearlFtl for the notice). What it offers follows Pearl Calculator RS
 * (PCRS): standard and vector (3D) cannons, the cannon Y, a tick range, the Y-plane intercept, the target pasted from
 * F3+C, bit results and PCRS files. Two screens:
 * - main: pick the cannon, the pearl's x and z and the cannon Y, the target x, y and z (from where you stand, the
 *   block at the crosshair or F3+C on the clipboard), the tick range and the largest distance, then Calculate. The
 *   best answer is written on top with its bits and every result listed below in the chosen order; clicking one
 *   picks it for Simulate, which lists the flight and says the closest approach, the landing on the plane, the face
 *   the pearl enters the target block by and the highest point.
 * - edit: the cannon itself (corners, pearl, offset, start corner, limits, groups, type and vertical TNT, bit
 *   template), set up once. Files of PearlCalculatorCore and PCRS import from the clipboard or a folder and export
 *   to the clipboard in either format.
 * The older two TNT calculator (DichuuCraft's, any TNT positions) stays as Custom FTL (PearlCustom).
 *
 * Risk: cannons live in config/origo/pearl_cannons.json in PearlCalculatorCore's 2.71 format with added
 * fields, so the file opens there too; a broken file is ignored (a default cannon is used and the next save
 * replaces it). Imports read config/origo/pearl_import/*.json and clipboard text, both from the user.
 * Searches run on the client thread when Calculate is pressed (PearlSolver keeps them short).
 * Depends on: PearlSolver, PearlFtl, PearlBits, PearlCustom, CompactScreen. Client thread only.
 */
public final class PearlCalculator implements ScreenProvider {
    public String id() { return "pearl_calculator"; }
    public String category() { return "tools"; }
    public Screen createScreen(Screen parent) { return new Main(parent); }

    /** Most ticks searched or traced, so a mistyped count cannot run for minutes. */
    static final int MAX_TICKS = 1000;
    /** Largest allowed distance from the target, in blocks. */
    static final double MAX_SPREAD = 1000;

    /** A number for a field: at most six decimals, no trailing zeros. */
    static String num(double v) {
        return BigDecimal.valueOf(v).setScale(6, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    private static String f3(double v) { return String.format(Locale.ROOT, "%.3f", v); }

    private static String f1(double v) { return String.format(Locale.ROOT, "%.1f", v); }

    private static String xyz(Vec v) { return f3(v.x()) + ", " + f3(v.y()) + ", " + f3(v.z()); }

    // ---- cannons -----------------------------------------------------------------------------------------------

    /** Loaded on first open; always at least one. */
    private static List<Cannon> cannons;
    private static int selected;
    private static boolean preserveUnreadable;
    /** The target; targetY is NaN when none was given (a standard cannon without the intercept needs none). */
    private static double targetX, targetY = Double.NaN, targetZ;
    private static boolean intercept;
    /** The original's TNT weight for the weighted order, 0 to 100. */
    private static int weight;
    /** Session fields of the main screen that belong to no cannon. */
    private static final Map<String, String> SESSION = new HashMap<>(Map.of("tmin", "1", "tmax", "100", "spread", "10",
            "red", "0", "blue", "0", "vert", "0"));
    private static int fireDirection = PearlFtl.NORTH;
    /** Result order: 0 weighted (the original's default), 1 offset, 2 ticks, 3 total TNT. */
    private static int order;
    private static final String[] ORDERS = {"weighted", "offset", "tick", "total"};

    static Path dir() { return tw.yuyue.origo.core.ConfigDir.get(); }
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
                targetY = c.targetY();
                targetZ = c.targetZ();
                intercept = c.intercept();
                weight = MathHelper.clamp(c.weight(), 0, 100);
                for (int i = 0; i < cannons.size(); i++) if (cannons.get(i).name.equals(c.selected())) selected = i;
            }
        } catch (Exception e) {
            // A screen change also saves. Keep the original even if stricter validation rejected it.
            preserveUnreadable = true;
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
            if (preserveUnreadable) {
                Files.copy(file(), file().resolveSibling(file().getFileName() + ".invalid-" + System.currentTimeMillis()));
                preserveUnreadable = false;
            }
            Files.writeString(file(), all(), StandardCharsets.UTF_8);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Every cannon with the session's target, as the store and the clipboard export write them. */
    private static String all() { return PearlFtl.write(cannons, cannon().name, targetX, targetY, targetZ, weight, intercept); }

    /** Settings text of one cannon, to tell identical imports from different ones of the same name. */
    private static String text(Cannon c) { return PearlFtl.write(List.of(c), c.name, 0, Double.NaN, 0, 0, false); }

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

    /**
     * The bits for a result's counts, or why there are none: the template's problem, or nothing (empty text) when
     * the cannon has no template. Vertical TNT has no bits in PCRS's template, so it is not encoded.
     */
    private static Text bits(Cannon c, int red, int blue, int direction) {
        if (c.bitValues.isEmpty()) return Text.empty();
        var problem = PearlBits.problem(c.bitValues, c.maxTnt);
        if (problem != null) return ui(problem.key(), problem.args());
        var r = PearlBits.split(c.bitValues, red);
        var b = PearlBits.split(c.bitValues, blue);
        String code = PearlBits.code(c.bitMasks, direction);
        Text line = c.bitSwapped ? ui("pearl_bits_line_swapped", b.bits(), r.bits(), code == null ? "-" : code)
                : ui("pearl_bits_line", r.bits(), b.bits(), code == null ? "-" : code);
        if (r.left() == 0 && b.left() == 0) return line;
        return line.copy().append("  ").append(ui("pearl_bits_left", r.left(), b.left()));
    }

    // ---- main screen ---------------------------------------------------------------------------------------

    private static final class Main extends CompactScreen {
        private static final int ROW = 10, BW = 84, STATUS = 124, DETAIL = 135, TABLE = 150;
        private final Map<String, String> fields = new HashMap<>();
        private List<String> header = List.of();
        /** Column widths in a 430 px panel, the last column taking the rest. */
        private int[] widths = {};
        private List<String[]> rows = List.of();
        /** Results behind the rows (none while a trace is shown), for a click to pick one. */
        private List<Result> results = List.of();
        private Search search;
        private int scroll;
        private Text status = ui("pearl_ftl_hint"), detail = Text.empty();
        private int statusColor = DIM, detailColor = DIM;

        private Cannon displayed;

        Main(Screen parent) { super(parent, "pearl_calculator"); }

        @Override protected void init() {
            ensureLoaded();
            layout(430, 330);
            var c = cannon();
            if (displayed != c) {
                resetCannon();
            }
            fields.putIfAbsent("tx", num(targetX));
            fields.putIfAbsent("ty", Double.isNaN(targetY) ? "" : num(targetY));
            fields.putIfAbsent("tz", num(targetZ));
            fields.putAll(SESSION);
            button(span - 62, 2, 62, Text.translatable("mc.gui.back"), this::close);
            button(span - 62 - 4 - BW, 2, BW, t("pearl_custom"), () -> client.setScreen(new PearlCustom(this)));

            int lx = 60;
            String tag = c.vector ? "  [" + t("pearl_mode_vector").getString() + "]" : "";
            button(lx, 24, span - lx - BW - 4, Text.literal(c.name + "  (" + (selected + 1) + "/" + cannons.size() + ")" + tag), () -> {
                save();
                selected = (selected + 1) % cannons.size();
                clearAndInit();
            });
            button(span - BW, 24, BW, t("pearl_edit"), () -> client.setScreen(new Edit(this)));

            int cyW = 44, cyX = span - BW - 4 - cyW, fw = (cyX - 50 - lx - 4) / 2;
            value(lx, 44, fw, "px", s -> cannon().pearl = new Vec(parse(s, "px"), cannon().pearl.y(), cannon().pearl.z()));
            value(lx + fw + 4, 44, fw, "pz", s -> cannon().pearl = new Vec(cannon().pearl.x(), cannon().pearl.y(), parse(s, "pz")));
            value(cyX, 44, cyW, "cy", s -> {});
            button(span - BW, 44, BW, t("pearl_nearby"), this::fillPearl);

            int bw = 50, tw = (span - 3 * (bw + 4) - lx - 8) / 3;
            value(lx, 64, tw, "tx", s -> {});
            value(lx + tw + 4, 64, tw, "ty", t("pearl_y_optional"), s -> {});
            value(lx + 2 * (tw + 4), 64, tw, "tz", s -> {});
            button(span - 3 * bw - 8, 64, bw, t("pearl_here"), this::fillHere);
            button(span - 2 * bw - 4, 64, bw, t("pearl_aim"), this::fillAim);
            button(span - bw, 64, bw, t("pearl_paste"), this::paste);

            value(36, 84, 36, "tmin", s -> SESSION.put("tmin", s));
            value(82, 84, 44, "tmax", s -> SESSION.put("tmax", s));
            value(186, 84, 44, "spread", s -> SESSION.put("spread", s));
            button(234, 84, span - BW - 4 - 234, t(intercept ? "pearl_intercept_on" : "pearl_intercept_off"), () -> {
                intercept = !intercept;
                invalidateResults();
                clearAndInit();
            });
            button(span - BW, 84, BW, t("pearl_calc"), this::calculate);

            value(26, 104, 44, "red", s -> SESSION.put("red", s));
            value(100, 104, 44, "blue", s -> SESSION.put("blue", s));
            int x = 148;
            if (c.vector) {
                value(178, 104, 40, "vert", s -> SESSION.put("vert", s));
                x = 222;
            }
            int left = span - BW - 4 - x, dw = Math.min(78, (left - 4) / 2);
            button(x, 104, dw, t("pearl_dir", side(fireDirection)), () -> {
                int at = 0;
                while (PearlFtl.SIDES[at] != fireDirection) at++;
                fireDirection = PearlFtl.SIDES[(at + 1) % 4];
                invalidateResults();
                clearAndInit();
            });
            button(x + dw + 4, 104, left - dw - 4, t("pearl_order", t("pearl_order_" + ORDERS[order])), () -> {
                order = (order + 1) % ORDERS.length;
                if (search != null && !results.isEmpty()) show(search);
                clearAndInit();
            });
            button(span - BW, 104, BW, t("pearl_simulate"), this::simulate);
        }

        /** Only a new or edited cannon replaces the muzzle draft. Keep the target across cannon changes. */
        private void resetCannon() {
            var c = cannon();
            displayed = c;
            fields.put("px", num(c.pearl.x()));
            fields.put("pz", num(c.pearl.z()));
            fields.put("cy", Integer.toString(c.cannonY != null ? c.cannonY : c.recordedY()));
            invalidateResults();
        }

        /** Explicit target sources replace just the target draft, including an optional Y. */
        private void resetTarget() {
            fields.put("tx", num(targetX));
            fields.put("ty", Double.isNaN(targetY) ? "" : num(targetY));
            fields.put("tz", num(targetZ));
            invalidateResults();
        }

        /** Discard the backing search too, so sorting cannot bring back rows for old inputs. */
        private void invalidateResults() {
            scroll = 0;
            header = List.of();
            rows = List.of();
            results = List.of();
            search = null;
            status = ui("pearl_ftl_hint");
            statusColor = DIM;
            detail = Text.empty();
        }

        /** A number field: the text is kept, and applied through apply when it parses. */
        private void value(int x, int y, int w, String key, Consumer<String> apply) { value(x, y, w, key, Text.literal(key), apply); }

        private void value(int x, int y, int w, String key, Text hint, Consumer<String> apply) {
            field(x, y, w, 24, fields.get(key), hint, s -> {
                if (search == null || !(key.equals("red") || key.equals("blue") || key.equals("vert")))
                    invalidateResults();
                fields.put(key, s);
                try { apply.accept(s); } catch (IllegalArgumentException ignored) { /* reported on Calculate */ }
            });
        }

        private void say(Text text, int color) { status = text; statusColor = color; }

        private void note(Text text, int color) { detail = text; detailColor = color; }

        /** The pearl's x and z from a pearl in the world, and the cannon Y from the block it is in. */
        private void fillPearl() {
            Entity p = nearestPearl(client);
            if (p == null) { say(t(client.world == null ? "pearl_no_world" : "pearl_no_pearl"), RED); return; }
            var c = cannon();
            c.pearl = new Vec(p.getX(), c.pearl.y(), p.getZ());
            int y = MathHelper.floor(p.getY());
            c.cannonY = y == c.recordedY() ? null : y;
            resetCannon();
            say(t("pearl_filled_pearl"), GOLD);
            clearAndInit();
        }

        private void fillHere() {
            if (client.player == null) { say(t("pearl_no_world"), RED); return; }
            targetX = client.player.getX();
            targetY = client.player.getY();
            targetZ = client.player.getZ();
            resetTarget();
            say(t("pearl_filled_target"), GOLD);
            clearAndInit();
        }

        /** Target from the block at the crosshair, as far as the view distance: the middle of its top face. */
        private void fillAim() {
            var cam = client.getCameraEntity();
            if (cam == null || client.world == null) { say(t("pearl_no_world"), RED); return; }
            HitResult hit = cam.raycast(client.options.getClampedViewDistance() * 16.0, 1, false);
            if (!(hit instanceof BlockHitResult b) || hit.getType() != HitResult.Type.BLOCK) { say(t("pearl_no_target"), RED); return; }
            targetX = b.getBlockPos().getX() + .5;
            targetY = b.getBlockPos().getY() + 1;
            targetZ = b.getBlockPos().getZ() + .5;
            resetTarget();
            say(t("pearl_filled_target"), GOLD);
            clearAndInit();
        }

        /** Target from the clipboard: what F3+C copies, or any text with three numbers. */
        private void paste() {
            double[] at = PearlFtl.coordinates(client.keyboard.getClipboard());
            if (at == null) { say(t("pearl_paste_none"), RED); return; }
            targetX = at[0];
            targetY = at[1];
            targetZ = at[2];
            resetTarget();
            say(t("pearl_pasted"), GOLD);
            clearAndInit();
        }

        /** The label a player sees for a field key, for the bad value message. */
        private String label(String key) {
            return switch (key) {
                case "px" -> t("pearl_pearl").getString() + " X";
                case "pz" -> t("pearl_pearl").getString() + " Z";
                case "cy" -> t("pearl_cannon_y").getString();
                case "tx" -> t("pearl_target").getString() + " X";
                case "ty" -> t("pearl_target").getString() + " Y";
                case "tz" -> t("pearl_target").getString() + " Z";
                case "tmin", "tmax" -> t("pearl_ticks_range").getString();
                case "spread" -> t("pearl_spread").getString();
                case "red" -> t("pearl_red").getString();
                case "blue" -> t("pearl_blue").getString();
                case "vert" -> t("pearl_vertical").getString();
                default -> key;
            };
        }

        /** Applies every field, or reports the first bad one and returns false. */
        private boolean apply() {
            try {
                var c = cannon();
                Vec pearl = new Vec(parse(fields.get("px"), "px"), c.pearl.y(), parse(fields.get("pz"), "pz"));
                int cy = whole(fields.get("cy"), "cy", -100000, 100000);
                double tx = parse(fields.get("tx"), "tx");
                String y = fields.get("ty");
                double ty = y == null || y.isBlank() ? Double.NaN : parse(y, "ty");
                double tz = parse(fields.get("tz"), "tz");
                int min = whole(fields.get("tmin"), "tmin", 0, MAX_TICKS), max = whole(fields.get("tmax"), "tmax", 1, MAX_TICKS);
                if (min > max) throw new IllegalArgumentException("tmin");
                double spread = parse(fields.get("spread"), "spread");
                if (spread <= 0 || spread > MAX_SPREAD) throw new IllegalArgumentException("spread");
                c.pearl = pearl;
                c.cannonY = cy == c.recordedY() ? null : cy;
                targetX = tx;
                targetY = ty;
                targetZ = tz;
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
            if ((c.vector || intercept) && Double.isNaN(targetY)) {
                say(t("pearl_need_y"), RED);
                rows = List.of();
                return;
            }
            var q = new Query(targetX, targetY, targetZ, intercept, whole(fields.get("tmin"), "tmin", 0, MAX_TICKS),
                    whole(fields.get("tmax"), "tmax", 1, MAX_TICKS), parse(fields.get("spread"), "spread"));
            var s = PearlSolver.search(c, q);
            scroll = 0;
            note(Text.empty(), DIM);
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

        /** Lists a search's results in the chosen order and writes the best one on top, its bits below. */
        private void show(Search s) {
            search = s;
            var list = new ArrayList<>(s.results());
            list.sort(switch (order) {
                case 1 -> PearlFtl.BY_DISTANCE;
                case 2 -> PearlFtl.BY_TICK;
                case 3 -> PearlFtl.BY_TOTAL;
                default -> PearlFtl.weighted(weight, s.results());
            });
            results = list;
            var c = cannon();
            boolean groups = !c.redGroups.isEmpty() || !c.blueGroups.isEmpty(), vector = c.vector;
            var h = new ArrayList<>(List.of(col("tick"), col("red"), col("blue")));
            var w = new ArrayList<>(List.of(30, 38, 38));
            if (vector) { h.add(col("vertical")); w.add(38); }
            h.addAll(List.of(col("total"), col("offset"), col(vector ? "landing_3d" : "landing")));
            w.addAll(List.of(42, 48, groups ? (vector ? 150 : 170) : 0));
            if (groups) { h.add(col("groups")); w.add(0); }
            header = h;
            widths = w.stream().mapToInt(Integer::intValue).toArray();
            var out = new ArrayList<String[]>();
            for (Result r : list) {
                var row = new ArrayList<>(List.of(Integer.toString(r.tick()), Integer.toString(r.red()), Integer.toString(r.blue())));
                if (vector) row.add(Integer.toString(r.vertical()));
                Vec p = r.position();
                row.addAll(List.of(Integer.toString(r.total()), f3(r.distance()),
                        vector ? f3(p.x()) + ", " + f3(p.y()) + ", " + f3(p.z()) : f3(p.x()) + ", " + f3(p.z())));
                if (groups) row.add(groups(c.redGroups, r.red()) + " / " + groups(c.blueGroups, r.blue()));
                out.add(row.toArray(String[]::new));
            }
            rows = out;
            if (list.isEmpty()) {
                say(s.capped() ? t("logic_incomplete") : t("pearl_ftl_none_range", fields.get("tmin"), fields.get("tmax"), fields.get("spread")), RED);
                return;
            }
            Result best = list.get(0);
            pick(best);
            if (s.capped() && list.size() >= PearlSolver.MAX_RESULTS) note(t("pearl_capped", list.size()), RED);
            String angle = f1(s.angle());
            say(vector ? t("pearl_ftl_best_3d", best.red(), best.blue(), best.vertical(), best.tick(), f3(best.distance()), side(s.direction()), angle)
                    : t("pearl_ftl_best", best.red(), best.blue(), best.tick(), f3(best.distance()), side(s.direction()), angle), GOLD);
        }

        /** Puts a result's counts in the fields for Simulate and its bits on the detail line. */
        private void pick(Result r) {
            SESSION.put("red", Integer.toString(r.red()));
            SESSION.put("blue", Integer.toString(r.blue()));
            SESSION.put("vert", Integer.toString(r.vertical()));
            if (search != null) fireDirection = search.direction();
            Text settings = bits(cannon(), r.red(), r.blue(), fireDirection);
            if (search != null && search.capped()) {
                note(Text.empty().append(t("logic_incomplete")).append(" (" + results.size() + ")  ").append(settings), RED);
            } else note(settings, GOLD);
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
            var c = cannon();
            int red, blue, vert, ticks;
            try {
                red = whole(fields.get("red"), "red", 0, Integer.MAX_VALUE);
                blue = whole(fields.get("blue"), "blue", 0, Integer.MAX_VALUE);
                vert = c.vector ? whole(fields.get("vert"), "vert", 0, Integer.MAX_VALUE) : 0;
                ticks = whole(fields.get("tmax"), "tmax", 1, MAX_TICKS);
            } catch (IllegalArgumentException e) {
                say(t("pearl_ftl_bad", label(e.getMessage())), RED);
                return;
            }
            save();
            results = List.of();
            search = null;
            scroll = 0;
            header = List.of(col("tick"), col("position"), col("motion"), col("chunk"));
            widths = new int[] {28, 160, 120, 0};
            var path = PearlSolver.trace(c, red, blue, vert, fireDirection, ticks);
            var out = new ArrayList<String[]>();
            for (State st : path) {
                Vec p = st.position(), m = st.motion();
                out.add(new String[] {Integer.toString(st.tick()), xyz(p), xyz(m),
                        Math.floorDiv(MathHelper.floor(p.x()), 16) + ", " + Math.floorDiv(MathHelper.floor(p.z()), 16)});
            }
            rows = out;
            boolean hasY = !Double.isNaN(targetY);
            var approach = PearlSolver.closest(path, new Vec(targetX, hasY ? targetY : 0, targetZ), !hasY);
            Text traced = c.vector ? t("pearl_ftl_traced_3d", red, blue, vert, side(fireDirection)) : t("pearl_ftl_traced", red, blue, side(fireDirection));
            say(traced.copy().append("  ").append(t("pearl_approach", approach.tick(), f3(approach.distance()))), GOLD);
            note(analysis(path, hasY), WHITE);
        }

        /**
         * The detail line of a trace: the landing on the Y plane (with the intercept), the face the pearl enters the
         * target block by (when there is a target Y; the block under the target point, so a target on a block's top
         * means that block), and the highest point.
         */
        private Text analysis(List<State> path, boolean hasY) {
            var out = Text.empty().copy();
            if (hasY && intercept) {
                var land = PearlSolver.intercept(path.get(0).position(), path.get(0).motion(), targetY, path.size() - 1);
                if (land == null) out.append(t("pearl_landing_none", path.size() - 1, num(targetY)));
                else {
                    Vec p = land.position(), v = land.motion();
                    double off = Math.sqrt(p.flat2(new Vec(targetX, 0, targetZ)));
                    out.append(t("pearl_landing", land.tick(), xyz(p), f3(off), f1(Math.toDegrees(Math.atan2(-v.y(), Math.hypot(v.x(), v.z()))))));
                }
                out.append("  ");
            }
            if (hasY) {
                int bx = MathHelper.floor(targetX), by = (int) Math.ceil(targetY) - 1, bz = MathHelper.floor(targetZ);
                String block = bx + ", " + by + ", " + bz;
                var entry = PearlSolver.enter(path, bx, by, bz);
                out.append(entry == null ? t("pearl_hit_none", block)
                        : t("pearl_hit", t("pearl_face_" + entry.face()), block, entry.tick(), f1(entry.descent())));
                out.append("  ");
            }
            var peak = PearlSolver.peak(path);
            out.append(t("pearl_peak", f3(peak.position().y()), peak.tick()));
            return out;
        }

        private String col(String key) { return t("pearl_col_" + key).getString(); }

        /** Column starts: the widths are for a 430 px panel and scale to the actual width. */
        private int[] columns() {
            int[] at = new int[widths.length];
            int x = 0;
            for (int i = 0; i < widths.length; i++) { at[i] = x * span / 430; x += widths[i]; }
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
            pick(picked);
            say(cannon().vector ? t("pearl_ftl_picked_3d", picked.red(), picked.blue(), picked.vertical(), picked.tick())
                    : t("pearl_ftl_picked", picked.red(), picked.blue(), picked.tick()), GOLD);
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
            int cyX = span - BW - 4 - 44;
            line(ctx, cyX - 48, 48, 46, t("pearl_cannon_y").getString(), DIM);
            line(ctx, 0, 68, 58, t("pearl_target").getString() + " X Y Z", DIM);
            line(ctx, 0, 88, 34, t("pearl_ticks_range").getString(), DIM);
            line(ctx, 74, 88, 8, "~", DIM);
            line(ctx, 130, 88, 54, t("pearl_spread").getString(), DIM);
            line(ctx, 0, 108, 24, t("pearl_red").getString(), DIM);
            line(ctx, 74, 108, 24, t("pearl_blue").getString(), DIM);
            if (cannon().vector) line(ctx, 148, 108, 28, t("pearl_vertical").getString(), DIM);
            line(ctx, 0, STATUS, span, status.getString(), statusColor);
            line(ctx, 0, DETAIL, span, detail.getString(), detailColor);
            int[] cols = columns();
            for (int i = 0; i < header.size() && i < cols.length; i++) {
                int end = i + 1 < cols.length ? cols[i + 1] : span;
                line(ctx, cols[i], TABLE, end - cols[i] - 4, header.get(i), WHITE);
            }
            int shown = Math.min(visible(), rows.size() - scroll);
            for (int r = 0; r < shown; r++) {
                String[] row = rows.get(scroll + r);
                int color = scroll + r == 0 && !results.isEmpty() ? GOLD : WHITE;
                for (int i = 0; i < row.length && i < cols.length; i++) {
                    int end = i + 1 < cols.length ? cols[i + 1] : span;
                    line(ctx, cols[i], TABLE + 12 + r * ROW, end - cols[i] - 4, row[i], color);
                }
            }
            if (rows.size() > shown) line(ctx, 0, TABLE + 12 + shown * ROW, span, t("pearl_more", scroll + 1, scroll + shown, rows.size()).getString(), DIM);
        }
    }

    // ---- edit screen ---------------------------------------------------------------------------------------

    private static final class Edit extends CompactScreen {
        private static final int BW = 62;
        /**
         * Row pitch: 19 when the window is tall enough, down to 17 (buttons touching) so every row fits a short
         * window; set in init from the rows shown (the vertical TNT row only for a vector cannon).
         */
        private int gap = 19;
        private static final String[] CORNER_KEYS = {"nw", "ne", "sw", "se"};
        /** The sides a mask cycles through: unset first, then PCRS's order. */
        private static final int[] MASK_CYCLE = {0, PearlFtl.NORTH, PearlFtl.EAST, PearlFtl.WEST, PearlFtl.SOUTH};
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
            vecFields("v", work.vertical);
            fields.put("ox", num(work.offsetX));
            fields.put("oz", num(work.offsetZ));
            fields.put("max_tnt", Integer.toString(work.maxTnt));
            fields.put("max_vertical", Integer.toString(work.maxVertical));
            fields.put("weight", Integer.toString(weight));
            fields.put("rg", join(work.redGroups));
            fields.put("bg", join(work.blueGroups));
            fields.put("bits", join(work.bitValues));
        }

        private void vecFields(String key, Vec v) {
            fields.put(key + "x", num(v.x()));
            fields.put(key + "y", num(v.y()));
            fields.put(key + "z", num(v.z()));
        }

        private static String join(List<Integer> list) { return String.join(", ", list.stream().map(String::valueOf).toList()); }

        /** Positive whole numbers separated by commas or spaces. */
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

        /** Widget rows: name, four corners, pearl, motion, offset, groups, vertical TNT (vector), bits, files. */
        private int rows() { return work.vector ? 12 : 11; }

        @Override protected void init() {
            // 22 above the first row, the status line below the last (2 + 9) and a margin of 4.
            gap = MathHelper.clamp((height - 37) / rows(), 17, 19);
            layout(430, 22 + rows() * gap + 15);
            button(span - 62, 2, 62, Text.translatable("mc.gui.back"), this::close);
            int lx = 66, fw = (span - lx - BW - 12) / 3, y = 22;
            int bw = 50, tw = 84;
            text(lx, y, span - lx - 3 * (bw + 4) - tw - 4, "name", s -> work.name = s);
            button(span - 3 * bw - 8 - tw - 4, y, tw, t("pearl_mode", t(work.vector ? "pearl_mode_vector" : "pearl_mode_standard")), () -> {
                work.vector = !work.vector;
                clearAndInit();
            });
            button(span - 3 * bw - 8, y, bw, t("pearl_new"), () -> add(new Cannon(), t("pearl_cannon_n", cannons.size() + 1).getString()));
            button(span - 2 * bw - 4, y, bw, t("pearl_duplicate"), () -> { commit(); add(cannon().copy(), cannon().name); });
            button(span - bw, y, bw, t("pearl_delete"), this::delete);
            for (int i = 0; i < 4; i++) {
                int corner = PearlFtl.CORNERS[i];
                y += gap;
                vector(lx, y, fw, "c" + i, v -> work.corner(corner, v));
                button(span - BW, y, BW, t("pearl_aim"), () -> fillCorner(corner));
            }
            y += gap;
            vector(lx, y, fw, "p", v -> work.pearl = v);
            button(span - BW, y, BW, t("pearl_nearby"), this::fillPearl);
            y += gap;
            vector(lx, y, fw, "m", v -> work.motion = v);
            y += gap;
            number(lx, y, 44, "ox", v -> work.offsetX = v);
            number(lx + 48, y, 44, "oz", v -> work.offsetZ = v);
            button(lx + 100, y, 130, t("pearl_start", side(work.red), side(work.blue())), () -> {
                int at = 0;
                while (PearlFtl.CORNERS[at] != work.red) at++;
                work.red = PearlFtl.CORNERS[(at + 1) % 4];
                clearAndInit();
            });
            text(span - 56, y, 56, "max_tnt", s -> work.maxTnt = whole(s, "max_tnt", 0, Integer.MAX_VALUE));
            y += gap;
            int gw = (span - lx - 66 - 4 - 92) / 2;
            text(lx, y, gw, "rg", t("pearl_groups_hint"), s -> work.redGroups = groups(s));
            text(lx + gw + 4 + 62, y, gw, "bg", t("pearl_groups_hint"), s -> work.blueGroups = groups(s));
            text(span - 30, y, 30, "weight", s -> whole(s, "weight", 0, 100));
            if (work.vector) {
                // The vertical TNT, its limit (label drawn in renderBackground) and Aim on one row.
                y += gap;
                int vw = (span - lx - BW - 12 - 92) / 3;
                vector(lx, y, vw, "v", v -> work.vertical = v);
                text(span - BW - 4 - 44, y, 44, "max_vertical", s -> work.maxVertical = whole(s, "max_vertical", 0, Integer.MAX_VALUE));
                button(span - BW, y, BW, t("pearl_aim"), this::fillVertical);
            }
            y += gap;
            // Values field, four code buttons sharing what is left, and the colour order button.
            int bitsW = 90, swapW = 60, mw = (span - lx - bitsW - 4 - swapW - 4 * 3) / 4;
            text(lx, y, bitsW, "bits", t("pearl_bits_hint"), s -> {
                work.bitValues = groups(s);
                var problem = work.bitValues.isEmpty() ? null : PearlBits.problem(work.bitValues, work.maxTnt);
                if (problem != null) say(ui(problem.key(), problem.args()), RED);
                else say(ui("pearl_edit_hint"), DIM);
            });
            for (int i = 0; i < 4; i++) {
                int code = i;
                Text label = Text.literal(PearlBits.CODES[i] + " ").append(work.bitMasks[i] == 0 ? Text.literal("-") : side(work.bitMasks[i]));
                button(lx + bitsW + 4 + i * (mw + 3), y, mw, label, () -> {
                    int at = 0;
                    while (MASK_CYCLE[at] != work.bitMasks[code]) at++;
                    work.bitMasks[code] = MASK_CYCLE[(at + 1) % MASK_CYCLE.length];
                    clearAndInit();
                });
            }
            int sx = lx + bitsW + 4 + 4 * (mw + 3);
            button(sx, y, span - sx, t(work.bitSwapped ? "pearl_swap_on" : "pearl_swap_off"), () -> {
                work.bitSwapped = !work.bitSwapped;
                clearAndInit();
            });
            y += gap;
            int iw = (span - 16) / 5;
            button(0, y, iw, t("pearl_import_clip"), this::importClipboard);
            button(iw + 4, y, iw, t("pearl_export_clip"), this::exportClipboard);
            button(2 * (iw + 4), y, iw, t("pearl_export_pcrs"), this::exportPcrs);
            button(3 * (iw + 4), y, iw, t("pearl_import_dir"), this::importFolder);
            button(4 * (iw + 4), y, span - 4 * (iw + 4), t("pearl_open_dir"), this::openFolder);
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

        /** A TNT spot from the crosshair, relative to the pearl's x and z as the corners expect; null when none. */
        private Vec aimedSpot() {
            Vec3d at = aimedTnt(client);
            if (at == null) { say(t(client.world == null ? "pearl_no_world" : "pearl_fill_none"), RED); return null; }
            return new Vec(at.x - work.pearl.x(), at.y, at.z - work.pearl.z());
        }

        private void fillCorner(int corner) {
            Vec v = aimedSpot();
            if (v == null) return;
            work.corner(corner, v);
            for (int i = 0; i < 4; i++) if (PearlFtl.CORNERS[i] == corner) vecFields("c" + i, v);
            say(t("pearl_corner_filled"), GOLD);
            clearAndInit();
        }

        private void fillVertical() {
            Vec v = aimedSpot();
            if (v == null) return;
            work.vertical = v;
            vecFields("v", v);
            say(t("pearl_corner_filled"), GOLD);
            clearAndInit();
        }

        private void fillPearl() {
            Entity p = nearestPearl(client);
            if (p == null) { say(t(client.world == null ? "pearl_no_world" : "pearl_no_pearl"), RED); return; }
            work.pearl = new Vec(p.getX(), p.getY(), p.getZ());
            Vec3d v = p.getVelocity();
            work.motion = new Vec(v.x, v.y, v.z);
            // A pearl recorded where it stands: the cannon is used where it was recorded.
            work.cannonY = null;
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
            client.keyboard.setClipboard(all());
            say(t("pearl_exported", cannons.size()), GOLD);
        }

        /** The edited cannon alone, as a PCRS file. */
        private void exportPcrs() {
            commit();
            client.keyboard.setClipboard(PearlFtl.writePcrs(cannon()));
            say(t("pearl_exported_pcrs", cannon().name), GOLD);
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
            if (parent instanceof Main m) m.resetCannon();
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
            int y = 22, lx = 66;
            line(ctx, 0, y + 4, 64, t("pearl_name").getString(), WHITE);
            for (int i = 0; i < 4; i++) { y += gap; line(ctx, 0, y + 4, 64, t("pearl_corner_" + CORNER_KEYS[i]).getString(), DIM); }
            y += gap;
            line(ctx, 0, y + 4, 64, t("pearl_pearl_pos").getString(), DIM);
            y += gap;
            line(ctx, 0, y + 4, 64, t("pearl_pearl_motion").getString(), DIM);
            y += gap;
            line(ctx, 0, y + 4, 64, t("pearl_offset").getString() + " X Z", DIM);
            line(ctx, lx + 234, y + 4, span - 56 - lx - 236, t("pearl_max_tnt").getString(), DIM);
            y += gap;
            int gw = (span - lx - 66 - 4 - 92) / 2;
            line(ctx, 0, y + 4, 64, t("pearl_red_groups").getString(), DIM);
            line(ctx, lx + gw + 4, y + 4, 60, t("pearl_blue_groups").getString(), DIM);
            line(ctx, span - 92, y + 4, 60, t("pearl_weight").getString(), DIM);
            if (work.vector) {
                y += gap;
                line(ctx, 0, y + 4, 64, t("pearl_vertical_tnt").getString(), DIM);
                int vw = (span - lx - BW - 12 - 92) / 3, after = lx + 3 * (vw + 4);
                line(ctx, after + 2, y + 4, span - BW - 4 - 44 - after - 4, t("pearl_max_vertical").getString(), DIM);
            }
            y += gap;
            line(ctx, 0, y + 4, 64, t("pearl_bits").getString(), DIM);
            y += 2 * gap;
            line(ctx, 0, y + 2, span, status.getString(), statusColor);
        }
    }
}
