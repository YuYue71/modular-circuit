package tw.yuyue.modularcircuit.calculator;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.Blocks;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.entity.Entity;
import net.minecraft.entity.TntEntity;
import net.minecraft.entity.projectile.thrown.EnderPearlEntity;
import net.minecraft.text.Text;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import tw.yuyue.modularcircuit.calculator.PearlCannon.*;
import tw.yuyue.modularcircuit.gui.CompactScreen;
import static tw.yuyue.modularcircuit.calculator.PearlCalculator.num;

/**
 * 2.3 pearl cannon calculator, custom FTL: any two TNT positions and a pearl, over PearlCannon (ported from
 * DichuuCraft's Pearl Calculator by Hadron67, MIT; see PearlCannon for the notice). Two modes, as in that original:
 * the trajectory for given TNT amounts, and the TNT amounts for a target. A TNT setup (two TNT positions) and a pearl
 * setup (the pearl's position and velocity one tick before the explosions) can each be saved under a name. Opened
 * from the general (four corner) calculator in PearlCalculator, which most cannon builders use.
 *
 * Fill buttons read the game: TNT from the crosshair (a primed TNT, a TNT block, or the cell in front of the face
 * looked at, where a TNT would be placed), the pearl from the ender pearl nearest the view direction within 16
 * blocks. Positions of other entities come from server packets, so their last digits may be off; a precise design
 * should use measured values.
 *
 * Risk: saved setups live in config/modular_circuit/pearl_cannon.json; a broken file is ignored (and replaced on the
 * next save) rather than stopping the screen. Field values are kept for the session only.
 * Depends on: PearlCannon, PearlCalculator (num, MAX_TICKS), CompactScreen. Client thread only.
 */
final class PearlCustom extends CompactScreen {
    private static final List<String> TNT_KEYS = List.of("x1", "y1", "z1", "x2", "y2", "z2");
    private static final List<String> PEARL_KEYS = List.of("x", "y", "z", "vx", "vy", "vz");

    /** Field values of this session, so reopening the screen keeps the cannon being worked on. */
    private static final Map<String, String> VALUES = new HashMap<>(Map.ofEntries(
            Map.entry("tnt_name", ""), Map.entry("pearl_name", ""),
            Map.entry("x1", "0.5"), Map.entry("y1", "64"), Map.entry("z1", "1.5"),
            Map.entry("x2", "1.5"), Map.entry("y2", "64"), Map.entry("z2", "0.5"),
            Map.entry("x", "0.5"), Map.entry("y", "64.5"), Map.entry("z", "0.5"),
            Map.entry("vx", "0"), Map.entry("vy", "0"), Map.entry("vz", "0"),
            Map.entry("n1", "10"), Map.entry("n2", "10"), Map.entry("ticks", "80"),
            Map.entry("tx", "1000"), Map.entry("tz", "1000"), Map.entry("max", "80")));
    private static boolean amountMode;
    /** Whether the two setups are shown; folding them leaves the table most of a small window. */
    private static boolean setupShown = true;

    // ---- saved setups ---------------------------------------------------------------------------------------

    private static Path file() { return FabricLoader.getInstance().getConfigDir().resolve("modular_circuit").resolve("pearl_cannon.json"); }

    /** Saved setups of one kind ("tnt" or "pearl"), name to field values, in saving order. */
    private static Map<String, Map<String, String>> saved(String kind) {
        var out = new LinkedHashMap<String, Map<String, String>>();
        try {
            if (!Files.isRegularFile(file())) return out;
            var root = JsonParser.parseString(Files.readString(file(), StandardCharsets.UTF_8)).getAsJsonObject();
            if (!(root.get(kind) instanceof JsonObject group)) return out;
            for (var entry : group.entrySet()) {
                if (!(entry.getValue() instanceof JsonObject fields)) continue;
                var values = new LinkedHashMap<String, String>();
                for (var f : fields.entrySet()) if (f.getValue().isJsonPrimitive()) values.put(f.getKey(), f.getValue().getAsString());
                out.put(entry.getKey(), values);
            }
        } catch (Exception e) {
            // Unreadable or hand-broken file: start empty; the next save writes a valid one.
        }
        return out;
    }

    /** Writes one kind's setups back, keeping the other kind. False when the file could not be written. */
    private static boolean store(String kind, Map<String, Map<String, String>> setups) {
        var other = kind.equals("tnt") ? "pearl" : "tnt";
        var root = new JsonObject();
        for (var k : List.of(kind, other)) {
            var group = new JsonObject();
            for (var entry : (k.equals(kind) ? setups : saved(other)).entrySet()) {
                var fields = new JsonObject();
                entry.getValue().forEach(fields::addProperty);
                group.add(entry.getKey(), fields);
            }
            root.add(k, group);
        }
        try {
            Files.createDirectories(file().getParent());
            Files.writeString(file(), new GsonBuilder().setPrettyPrinting().create().toJson(root), StandardCharsets.UTF_8);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static String f3(double v) { return String.format(Locale.ROOT, "%.3f", v); }
    private static String vec(Vec v) { return f3(v.x()) + ", " + f3(v.y()) + ", " + f3(v.z()); }

    // ---- screen ---------------------------------------------------------------------------------------------

    private static final int ROW = 10;
    private List<String> header = List.of();
    private List<String[]> rows = List.of();
    private int best = -1, scroll;
    private Text problem, notice;

    PearlCustom(Screen parent) { super(parent, "pearl_calculator"); }

    @Override protected void init() {
        layout(430, 312);
        button(span - 62, 2, 62, Text.translatable("mc.gui.back"), this::close);
        button(span - 62 - 4 - 104, 2, 104, t(amountMode ? "pearl_mode_amount" : "pearl_mode_trajectory"),
                () -> { amountMode = !amountMode; scroll = 0; clearAndInit(); });
        button(span - 62 - 4 - 104 - 4 - 64, 2, 64, t(setupShown ? "pearl_fold" : "pearl_unfold"),
                () -> { setupShown = !setupShown; clearAndInit(); });
        if (setupShown) {
            setup(24, "tnt", t("pearl_tnt_config"), TNT_KEYS);
            vector(44, "x1", "y1", "z1", t("pearl_aim"), () -> fillTnt(1));
            vector(64, "x2", "y2", "z2", t("pearl_aim"), () -> fillTnt(2));
            setup(88, "pearl", t("pearl_pearl_config"), PEARL_KEYS);
            vector(108, "x", "y", "z", t("pearl_nearby"), this::fillPearl);
            vector(128, "vx", "vy", "vz", null, null);
        }
        int label = 60, w = (span - 3 * label - 66) / 3, y = inputs();
        List<String> inputs = amountMode ? List.of("tx", "tz", "max") : List.of("n1", "n2", "ticks");
        for (int i = 0; i < 3; i++) value(label + i * (label + w), y, w, inputs.get(i));
        button(span - 62, y, 62, t("copy"), this::copy);
        update();
    }

    /** Row of the mode's three inputs: under the setups, or at the top while they are folded. */
    private int inputs() { return setupShown ? 152 : 24; }

    /** Top of the table header; the status line sits just above it. */
    private int table() { return inputs() + 36; }

    /** A setup row: name field, then load (the next saved), save and delete. */
    private void setup(int y, String kind, Text label, List<String> keys) {
        String nameKey = kind + "_name";
        int bw = 50, nameW = span - 60 - 3 * (bw + 4);
        field(60, y, nameW, 32, VALUES.get(nameKey), t("pearl_name"), s -> VALUES.put(nameKey, s.strip()));
        button(span - 3 * bw - 8, y, bw, t("pearl_load"), () -> load(kind, keys));
        button(span - 2 * bw - 4, y, bw, t("pearl_save"), () -> save(kind, keys));
        button(span - bw, y, bw, t("pearl_delete"), () -> delete(kind));
    }

    /** Three number fields, and a fill button when given. */
    private void vector(int y, String a, String b, String c, Text fill, Runnable action) {
        int w = (span - 60 - 66 - 8) / 3;
        value(60, y, w, a);
        value(60 + w + 4, y, w, b);
        value(60 + 2 * (w + 4), y, w, c);
        if (fill != null) button(span - 62, y, 62, fill, action);
    }

    private void value(int x, int y, int w, String key) {
        field(x, y, w, 24, VALUES.get(key), Text.literal(key), s -> { VALUES.put(key, s); update(); });
    }

    private void load(String kind, List<String> keys) {
        var setups = saved(kind);
        if (setups.isEmpty()) { notice = t("pearl_none_saved"); return; }
        var names = new ArrayList<>(setups.keySet());
        int at = names.indexOf(VALUES.get(kind + "_name"));
        String name = names.get((at + 1) % names.size());
        VALUES.put(kind + "_name", name);
        for (String k : keys) VALUES.put(k, setups.get(name).getOrDefault(k, VALUES.get(k)));
        notice = t("pearl_loaded", name);
        clearAndInit();
    }

    private void save(String kind, List<String> keys) {
        String name = VALUES.get(kind + "_name");
        if (name.isBlank()) { notice = t("pearl_need_name"); return; }
        var setups = saved(kind);
        var values = new LinkedHashMap<String, String>();
        for (String k : keys) values.put(k, VALUES.get(k));
        setups.put(name, values);
        notice = store(kind, setups) ? t("pearl_saved", name) : t("pearl_save_failed");
    }

    private void delete(String kind) {
        String name = VALUES.get(kind + "_name");
        var setups = saved(kind);
        if (setups.remove(name) == null) { notice = t("pearl_none_named", name); return; }
        notice = store(kind, setups) ? t("pearl_deleted", name) : t("pearl_save_failed");
    }

    /** TNT position from the crosshair: a primed TNT, a TNT block, or the cell in front of the face looked at. */
    private void fillTnt(int n) {
        if (client.world == null) { notice = t("pearl_no_world"); return; }
        HitResult hit = client.crosshairTarget;
        Vec3d at = null;
        if (hit instanceof EntityHitResult e && e.getEntity() instanceof TntEntity tnt) at = tnt.getPos();
        else if (hit instanceof BlockHitResult b && b.getType() == HitResult.Type.BLOCK) {
            BlockPos pos = client.world.getBlockState(b.getBlockPos()).isOf(Blocks.TNT) ? b.getBlockPos() : b.getBlockPos().offset(b.getSide());
            // A primed TNT stands at the bottom center of its cell.
            at = new Vec3d(pos.getX() + .5, pos.getY(), pos.getZ() + .5);
        }
        if (at == null) { notice = t("pearl_fill_none"); return; }
        VALUES.put("x" + n, num(at.x));
        VALUES.put("y" + n, num(at.y));
        VALUES.put("z" + n, num(at.z));
        notice = t("pearl_filled");
        clearAndInit();
    }

    /** Pearl position and velocity from the ender pearl nearest the view direction within 16 blocks. */
    private void fillPearl() {
        if (client.world == null || client.player == null) { notice = t("pearl_no_world"); return; }
        Vec3d eye = client.player.getEyePos(), dir = client.player.getRotationVec(1);
        Entity best = null;
        double score = -2;
        for (Entity e : client.world.getEntities()) {
            if (!(e instanceof EnderPearlEntity) || e.squaredDistanceTo(eye) > 256) continue;
            double s = dir.dotProduct(e.getPos().subtract(eye).normalize());
            if (s > score) { score = s; best = e; }
        }
        if (best == null) { notice = t("pearl_no_pearl"); return; }
        Vec3d p = best.getPos(), v = best.getVelocity();
        VALUES.put("x", num(p.x)); VALUES.put("y", num(p.y)); VALUES.put("z", num(p.z));
        VALUES.put("vx", num(v.x)); VALUES.put("vy", num(v.y)); VALUES.put("vz", num(v.z));
        notice = t("pearl_filled");
        clearAndInit();
    }

    private double number(String key) {
        try {
            double v = Double.parseDouble(VALUES.get(key).strip());
            if (Double.isFinite(v)) return v;
        } catch (NumberFormatException ignored) {}
        throw new IllegalArgumentException(key);
    }

    private int ticks(String key) {
        double v = number(key);
        if (v < 1 || v > PearlCalculator.MAX_TICKS || v != Math.rint(v)) throw new IllegalArgumentException(key);
        return (int) v;
    }

    /** Recomputes the table from the fields; a bad field leaves an empty table and names the field. */
    private void update() {
        best = -1;
        try {
            var pearl = new Pearl(new Vec(number("x"), number("y"), number("z")), new Vec(number("vx"), number("vy"), number("vz")));
            Vec tnt1 = new Vec(number("x1"), number("y1"), number("z1")), tnt2 = new Vec(number("x2"), number("y2"), number("z2"));
            var out = new ArrayList<String[]>();
            if (amountMode) {
                header = List.of(col("tick"), col("tnt1"), col("tnt2"), col("landing"), col("error"), col("launch"));
                double least = Double.MAX_VALUE;
                for (Aim a : PearlCannon.amounts(pearl, tnt1, tnt2, number("tx"), number("tz"), ticks("max"))) {
                    if (a.solved()) {
                        if (a.error() < least) { least = a.error(); best = out.size(); }
                        out.add(new String[] {Integer.toString(a.tick()), Integer.toString(a.n1()), Integer.toString(a.n2()),
                                f3(a.pos().x()) + ", " + f3(a.pos().z()), f3(a.error()), vec(a.velocity())});
                    } else out.add(new String[] {Integer.toString(a.tick()), "-", "-", t("pearl_no_solution").getString(), "", vec(a.velocity())});
                }
            } else {
                double n1 = number("n1"), n2 = number("n2");
                if (n1 < 0 || n2 < 0) throw new IllegalArgumentException(n1 < 0 ? "n1" : "n2");
                header = List.of(col("tick"), col("velocity"), col("position"), col("chunk"));
                for (Step s : PearlCannon.trajectory(pearl, tnt1, tnt2, n1, n2, ticks("ticks")))
                    out.add(new String[] {Integer.toString(s.tick()), vec(s.velocity()), vec(s.position()), s.chunkX() + ", " + s.chunkZ()});
            }
            rows = out;
            problem = null;
        } catch (IllegalArgumentException e) {
            rows = List.of();
            problem = t("pearl_bad", fieldName(e.getMessage()));
        }
        scroll = Math.min(scroll, Math.max(0, rows.size() - visible()));
    }

    private String col(String key) { return t("pearl_col_" + key).getString(); }

    /** The label a player sees for a field key, for the bad value message. */
    private String fieldName(String key) {
        if (key.length() == 2 && (key.endsWith("1") || key.endsWith("2")) && !key.startsWith("n"))
            return "TNT " + key.charAt(1) + " " + key.charAt(0);
        return switch (key) {
            case "x", "y", "z" -> t("pearl_position").getString() + " " + key;
            case "vx", "vy", "vz" -> t("pearl_velocity").getString() + " " + key.charAt(1);
            case "tx" -> t("pearl_target_x").getString();
            case "tz" -> t("pearl_target_z").getString();
            case "max" -> t("pearl_max_ticks").getString();
            default -> t("pearl_" + key).getString();
        };
    }

    /** Column starts per mode, laid out for a 430 px panel and scaled to the actual width. */
    private int[] columns() {
        int[] at = amountMode ? new int[] {0, 30, 70, 110, 230, 280} : new int[] {0, 30, 175, 330};
        for (int i = 0; i < at.length; i++) at[i] = at[i] * span / 430;
        return at;
    }

    /** Table rows that fit above the panel's bottom, one line kept for the "rows a to b of n" note. */
    private int visible() {
        int bottom = height - Math.max(2, top - 2) - 6;
        return Math.max(1, (bottom - (top + table() + 12)) / ROW - 1);
    }

    private void copy() {
        if (rows.isEmpty()) return;
        var text = new StringBuilder(String.join("\t", header));
        for (String[] r : rows) text.append('\n').append(String.join("\t", r));
        client.keyboard.setClipboard(text.toString());
        notice = t("pearl_copied");
    }

    @Override public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        if (my >= top + table()) {
            scroll = Math.max(0, Math.min(Math.max(0, rows.size() - visible()), scroll - (int) Math.signum(vertical) * 3));
            return true;
        }
        return super.mouseScrolled(mx, my, horizontal, vertical);
    }

    /** The title, then which calculator this is, so it is not mistaken for the general one. */
    @Override protected int titleWidth() { return textRenderer.getWidth(title) + 4; }

    @Override public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        super.renderBackground(ctx, mx, my, delta);
        line(ctx, titleWidth() + 4, 6, span - titleWidth() - 250, t("pearl_custom_title").getString(), DIM);
        int table = table();
        if (notice != null) line(ctx, 0, table - 13, span, notice.getString(), GOLD);
        if (setupShown) {
            line(ctx, 0, 28, 58, t("pearl_tnt_config").getString(), WHITE);
            line(ctx, 0, 48, 58, "TNT 1", DIM);
            line(ctx, 0, 68, 58, "TNT 2", DIM);
            line(ctx, 0, 92, 58, t("pearl_pearl_config").getString(), WHITE);
            line(ctx, 0, 112, 58, t("pearl_position").getString(), DIM);
            line(ctx, 0, 132, 58, t("pearl_velocity").getString(), DIM);
        }
        int label = 60, w = (span - 3 * label - 66) / 3;
        List<String> inputs = amountMode ? List.of("target_x", "target_z", "max_ticks") : List.of("n1", "n2", "ticks");
        for (int i = 0; i < 3; i++) line(ctx, i * (label + w), inputs() + 4, label - 2, t("pearl_" + inputs.get(i)).getString(), DIM);
        if (problem != null) { line(ctx, 0, table, span, problem.getString(), RED); return; }
        int[] cols = columns();
        for (int i = 0; i < header.size(); i++) {
            int end = i + 1 < cols.length ? cols[i + 1] : span;
            line(ctx, cols[i], table, end - cols[i] - 4, header.get(i), WHITE);
        }
        int shown = Math.min(visible(), rows.size() - scroll);
        for (int r = 0; r < shown; r++) {
            String[] row = rows.get(scroll + r);
            int color = scroll + r == best ? GOLD : row[1].equals("-") ? DIM : WHITE;
            for (int i = 0; i < row.length; i++) {
                int end = i + 1 < cols.length ? cols[i + 1] : span;
                line(ctx, cols[i], table + 12 + r * ROW, end - cols[i] - 4, row[i], color);
            }
        }
        if (rows.size() > shown) line(ctx, 0, table + 12 + shown * ROW, span, t("pearl_more", scroll + 1, scroll + shown, rows.size()).getString(), DIM);
    }
}
