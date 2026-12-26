package tw.yuyue.modularcircuit.core;

import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.context.CommandContextBuilder;
import com.mojang.brigadier.context.ParsedCommandNode;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import java.util.*;
import java.util.function.Predicate;

/**
 * Expected world regions of one command, computed on the client before it is sent (2.0). The client's
 * dispatcher (the command tree the server sent) finds the argument boundaries; this class resolves the
 * argument text the way the server will when it executes the command from the player's state.
 * Covered: fill, clone (source and copy), setblock, fillbiome, forceload, summon, teleport, particle, kill,
 * entity selectors with x/y/z/dx/dy/dz/distance in any command, and the execute modifiers positioned, at,
 * as, rotated, facing, align, anchored and in. Anything else with a position argument is "range unknown".
 * Depends on: Brigadier only, so unit tests run without Minecraft. Vanilla 1.20.4 (yarn) references:
 * CoordinateArgument.parse, DefaultPosArgument.toAbsolutePos, LookingPosArgument.toAbsolutePos,
 * BlockPosArgumentType, Vec3ArgumentType, ColumnPosArgumentType, RotationArgumentType, EntitySelectorReader.build,
 * EntitySelector.getEntities, ServerCommandSource.withLookingAt, FillCommand, CloneCommand, FillBiomeCommand,
 * ForceLoadCommand, ExecuteCommand, MathHelper.sin/cos/atan2/wrapDegrees.
 */
public final class CommandRanges {
    private CommandRanges() {}

    /** Default of the commandModificationBlockLimit gamerule (GameRules) and ForceLoadCommand.MAX_CHUNKS. */
    public static final int DEFAULT_BLOCK_LIMIT = 32768, CHUNK_LIMIT = 256;
    /** World.isValidHorizontally: block positions must stay inside +-30,000,000. */
    private static final int HORIZONTAL = 30_000_000;

    /** The executing player: feet position, wrapped yaw and pitch in degrees, standing eye height, dimension id. */
    public record Source(double x, double y, double z, float yaw, float pitch, double eyeHeight, String dimension) {}

    /** What the client knows about the world the command runs in. Top is exclusive like World.getTopY. */
    public record World(String dimension, int bottomY, int topY, int blockLimit, Chunks chunks) {}

    @FunctionalInterface public interface Chunks { boolean loaded(int chunkX, int chunkZ); }

    /** One node of a parsed command: literal or argument, its text, and whether it is a position argument. */
    public record Part(String name, boolean literal, String text, boolean positional) {}

    /** One parse context: the node it started from (empty for the dispatcher root) and its parsed nodes. */
    public record Frame(String root, List<Part> parts) {}

    public enum Kind { BLOCKS, COPY, BIOMES, CHUNKS, BLOCK, POINT, SPREAD, SPHERE, BOX }
    public enum Warning { TOO_BIG, OVERLAP, UNLOADED, OUTSIDE, ELSEWHERE, INVALID }
    /** Entity targets without a positional bound: only the executor, or matches at any distance. */
    public enum Targets { NONE, SELF, ANY }

    /** A region in world coordinates with exclusive maxima. Count is blocks or chunks; elsewhere is another dimension. */
    public record Region(Kind kind, double minX, double minY, double minZ, double maxX, double maxY, double maxZ,
                         long count, boolean elsewhere) {
        public double centerX() { return (minX + maxX) / 2; }
        public double centerY() { return (minY + maxY) / 2; }
        public double centerZ() { return (minZ + maxZ) / 2; }
    }

    /**
     * Everything known about one command. Family is the command whose feedback the server will send (after
     * execute run and aliases such as tp), limit the block or chunk limit that applies to TOO_BIG.
     */
    public record Result(String family, List<Region> regions, Set<Warning> warnings, Targets targets,
                         boolean unknown, long limit, String dimension) {
        /** Whether the command has any positional effect worth showing. */
        public boolean positional() { return !regions.isEmpty() || unknown || targets != Targets.NONE; }
        /** Problems that likely make the server reject the command; another dimension is only informative. */
        public boolean warns() { return warnings.stream().anyMatch(w -> w != Warning.ELSEWHERE); }
    }

    /** A translation key under mc.ui. with its arguments, one piece of a range summary. */
    public record Note(String key, boolean warning, List<String> args) {}

    /**
     * Flattens a Brigadier parse into frames, following redirects (execute subcommands, run, aliases) through
     * CommandContextBuilder.getChild like CommandDispatcher.parseNodes builds them.
     */
    public static <S> List<Frame> frames(ParseResults<S> parse, Predicate<ArgumentType<?>> positional) {
        var out = new ArrayList<Frame>();
        String input = parse.getReader().getString();
        for (CommandContextBuilder<S> c = parse.getContext(); c != null; c = c.getChild()) {
            var parts = new ArrayList<Part>();
            for (ParsedCommandNode<S> n : c.getNodes()) {
                var node = n.getNode();
                boolean pos = node instanceof ArgumentCommandNode<S, ?> a && positional.test(a.getType());
                parts.add(new Part(node.getName(), node instanceof LiteralCommandNode, n.getRange().get(input), pos));
            }
            out.add(new Frame(c.getRootNode().getName(), List.copyOf(parts)));
        }
        return out;
    }

    /** Whether the server would accept the syntax: everything consumed and the last context executable. */
    public static <S> boolean complete(ParseResults<S> parse) {
        if (parse.getReader().canRead() || !parse.getExceptions().isEmpty()) return false;
        var c = parse.getContext();
        while (c.getChild() != null) c = c.getChild();
        return c.getCommand() != null;
    }

    /** Resolves the regions of a parsed command for the player's current state. */
    public static Result analyze(List<Frame> frames, Source player, World world, boolean valid) {
        var st = new State(player);
        var b = new Builder(world);
        if (!valid) b.warnings.add(Warning.INVALID);
        String family = "";
        for (int i = 0; i < frames.size(); i++) {
            var f = frames.get(i);
            var parts = f.parts();
            if (parts.isEmpty()) continue;
            boolean top = f.root().isEmpty();
            // An alias such as tp is a lone literal redirected to its target node, which the next frame continues.
            if (top && parts.size() == 1 && parts.get(0).literal() && i + 1 < frames.size()
                    && !frames.get(i + 1).root().isEmpty()) continue;
            String head = top ? parts.get(0).name() : f.root();
            var args = top ? parts.subList(1, parts.size()) : parts;
            // Selectors read the source before the modifier of the same frame changes it.
            b.selectors(args, st);
            if (head.equals("execute")) {
                family = "execute";
                execute(args, st, b);
                continue;
            }
            family = head;
            b.command(head, args, st);
            break;
        }
        return new Result(family, List.copyOf(b.regions), Collections.unmodifiableSet(b.warnings), b.targets,
                b.unknown, b.limit, st.dimension);
    }

    /** Summary pieces in display order: regions, targets, then warnings. */
    public static List<Note> notes(Result r) {
        var out = new ArrayList<Note>();
        boolean elsewhere = false;
        for (var g : r.regions()) {
            switch (g.kind()) {
                case BLOCKS -> out.add(note("range_blocks", false, dims(g), g.count(), corner(g, false), corner(g, true)));
                case COPY -> out.add(note("range_copy", false, corner(g, false)));
                case BIOMES -> out.add(note("range_biomes", false, dims(g), g.count(), corner(g, false), corner(g, true)));
                case CHUNKS -> out.add(note("range_chunks", false,
                        (long) ((g.maxX() - g.minX()) / 16) + "x" + (long) ((g.maxZ() - g.minZ()) / 16), g.count(),
                        chunk(g.minX()) + " " + chunk(g.minZ()), chunk(g.maxX() - 1) + " " + chunk(g.maxZ() - 1)));
                case BLOCK -> out.add(note("range_block", false, corner(g, false)));
                case POINT -> out.add(note("range_point", false, point(g.centerX(), g.centerY(), g.centerZ())));
                case SPREAD -> out.add(note("range_spread", false, point(g.centerX(), g.centerY(), g.centerZ()),
                        point((g.maxX() - g.minX()) / 2, (g.maxY() - g.minY()) / 2, (g.maxZ() - g.minZ()) / 2)));
                case SPHERE -> out.add(note("range_sphere", false, number((g.maxX() - g.minX()) / 2),
                        point(g.centerX(), g.centerY(), g.centerZ())));
                case BOX -> out.add(note("range_box", false, number(g.maxX() - g.minX()) + "x" + number(g.maxY() - g.minY())
                        + "x" + number(g.maxZ() - g.minZ()), point(g.minX(), g.minY(), g.minZ())));
            }
            elsewhere |= g.elsewhere();
        }
        if (r.targets() == Targets.ANY) out.add(note("range_any", false));
        else if (r.targets() == Targets.SELF && r.regions().isEmpty()) out.add(note("range_self", false));
        if (r.unknown()) out.add(note("range_unknown", false));
        if (elsewhere) out.add(note("range_elsewhere", false, r.dimension()));
        for (var w : r.warnings()) {
            switch (w) {
                case TOO_BIG -> out.add(note("range_too_big", true, r.limit()));
                case OVERLAP -> out.add(note("range_overlap", true));
                case UNLOADED -> out.add(note("range_unloaded", true));
                case OUTSIDE -> out.add(note("range_outside", true));
                case INVALID -> out.add(note("range_invalid", true));
                case ELSEWHERE -> {}
            }
        }
        return out;
    }

    private static Note note(String key, boolean warning, Object... args) {
        return new Note(key, warning, Arrays.stream(args).map(String::valueOf).toList());
    }

    private static String dims(Region g) {
        return (long) (g.maxX() - g.minX()) + "x" + (long) (g.maxY() - g.minY()) + "x" + (long) (g.maxZ() - g.minZ());
    }

    private static String corner(Region g, boolean max) {
        return max ? (long) g.maxX() - 1 + " " + ((long) g.maxY() - 1) + " " + ((long) g.maxZ() - 1)
                : (long) g.minX() + " " + (long) g.minY() + " " + (long) g.minZ();
    }

    private static long chunk(double block) { return Math.floorDiv((long) Math.floor(block), 16); }

    private static String point(double x, double y, double z) { return number(x) + " " + number(y) + " " + number(z); }

    /** Up to two decimals, no trailing zeros, independent of the locale. */
    static String number(double v) {
        double r = Math.round(v * 100) / 100.0;
        if (r == Math.rint(r) && Math.abs(r) < 1e15) return Long.toString((long) r);
        return String.format(Locale.ROOT, "%.2f", r).replaceAll("0+$", "");
    }

    /** Executor state threaded through execute modifiers, like the ServerCommandSource copies of ExecuteCommand. */
    private static final class State {
        final Source origin;
        double x, y, z;
        float yaw, pitch;
        String dimension;
        boolean posKnown = true, rotKnown = true, player = true, eyes;

        State(Source s) {
            origin = s;
            x = s.x(); y = s.y(); z = s.z();
            yaw = s.yaw(); pitch = s.pitch();
            dimension = s.dimension();
        }
    }

    /** execute modifiers that move or turn the source; conditions, store and run leave it unchanged. */
    private static void execute(List<Part> args, State st, Builder b) {
        if (args.isEmpty()) return;
        String sub = args.get(0).name();
        String pos = text(args, "pos"), targets = text(args, "targets");
        switch (sub) {
            // positioned resets the anchor to feet (ExecuteCommand: withPosition(..).withEntityAnchor(FEET)).
            case "positioned" -> {
                if (pos != null) {
                    double[] p = resolve(pos, Mode.VEC3, st);
                    if (p == null) st.posKnown = false;
                    else { st.x = p[0]; st.y = p[1]; st.z = p[2]; st.posKnown = true; }
                    st.eyes = false;
                } else if (targets != null) self(targets, st, true, false, false);
                else st.posKnown = false;
            }
            case "at" -> { if (targets != null) self(targets, st, true, true, true); }
            case "as" -> { if (targets != null && !isSelf(targets)) st.player = false; }
            case "rotated" -> {
                String rot = text(args, "rot");
                if (rot != null) {
                    double[] r = resolve(rot, Mode.ROTATION, st);
                    if (r == null) st.rotKnown = false;
                    else { st.yaw = (float) r[0]; st.pitch = (float) r[1]; st.rotKnown = true; }
                } else if (targets != null) self(targets, st, false, true, false);
            }
            case "facing" -> {
                double[] p = pos == null ? null : resolve(pos, Mode.VEC3, st);
                if (p == null || !st.posKnown || st.eyes && !st.player) st.rotKnown = false;
                else face(st, p);
            }
            case "align" -> {
                String axes = text(args, "axes");
                if (axes != null) {
                    if (axes.contains("x")) st.x = Math.floor(st.x);
                    if (axes.contains("y")) st.y = Math.floor(st.y);
                    if (axes.contains("z")) st.z = Math.floor(st.z);
                }
            }
            case "anchored" -> st.eyes = "eyes".equals(text(args, "anchor"));
            case "in" -> {
                String dim = text(args, "dimension");
                if (dim != null) st.dimension = dim.contains(":") ? dim : "minecraft:" + dim;
            }
            case "summon", "on" -> st.player = false;
            default -> {}
        }
    }

    /**
     * at, positioned as and rotated as with @s copy the executor's position or rotation; only at also moves to its
     * world. Any other target hides the source, since the client cannot know where those entities are.
     */
    private static void self(String targets, State st, boolean position, boolean rotation, boolean world) {
        boolean known = isSelf(targets) && st.player;
        if (position) {
            st.posKnown = known;
            if (known) { st.x = st.origin.x(); st.y = st.origin.y(); st.z = st.origin.z(); }
            if (known && world) st.dimension = st.origin.dimension();
        }
        if (rotation) {
            st.rotKnown = known;
            if (known) { st.yaw = st.origin.yaw(); st.pitch = st.origin.pitch(); }
        }
    }

    private static boolean isSelf(String targets) { return targets.equals("@s") || targets.startsWith("@s["); }

    /** ServerCommandSource.withLookingAt with the vanilla table atan2 and wrapDegrees. */
    private static void face(State st, double[] p) {
        double ay = st.y + (st.eyes ? st.origin.eyeHeight() : 0);
        double d = p[0] - st.x, e = p[1] - ay, f = p[2] - st.z;
        double g = Math.sqrt(d * d + f * f);
        st.pitch = wrap((float) (-(atan2(e, g) * 180.0F / (float) Math.PI)));
        st.yaw = wrap((float) (atan2(f, d) * 180.0F / (float) Math.PI) - 90.0F);
        st.rotKnown = true;
    }

    /** Position argument types: BlockPos (whole absolute values), Vec3 (x/z centered), Vec3 without centering, ColumnPos, Rotation. */
    enum Mode { BLOCK, VEC3, DELTA, COLUMN, ROTATION }

    /**
     * Resolves a position argument against the state like DefaultPosArgument and LookingPosArgument.toAbsolutePos.
     * Returns null when the text is not a valid position of this mode or needs a source the client cannot know.
     */
    static double[] resolve(String text, Mode mode, State st) {
        String[] t = text.split(" ", -1);
        int n = mode == Mode.COLUMN || mode == Mode.ROTATION ? 2 : 3;
        if (t.length != n) return null;
        if (t[0].startsWith("^")) {
            // Only BlockPos and Vec3 accept local coordinates; all three must use ^ (argument.pos.mixed).
            if (n != 3) return null;
            double[] local = new double[3];
            for (int i = 0; i < 3; i++) {
                if (!t[i].startsWith("^")) return null;
                Double v = t[i].length() == 1 ? Double.valueOf(0) : decimal(t[i].substring(1));
                if (v == null) return null;
                local[i] = v;
            }
            if (!st.posKnown || !st.rotKnown || st.eyes && !st.player) return null;
            return local(st, local[0], local[1], local[2]);
        }
        double[] base = mode == Mode.ROTATION ? new double[]{st.yaw, st.pitch}
                : mode == Mode.COLUMN ? new double[]{st.x, st.z} : new double[]{st.x, st.y, st.z};
        double[] out = new double[n];
        for (int i = 0; i < n; i++) {
            String s = t[i];
            if (s.startsWith("^")) return null;
            boolean relative = s.startsWith("~");
            String digits = relative ? s.substring(1) : s;
            double v;
            if (digits.isEmpty()) {
                if (!relative) return null;
                v = 0;
            } else {
                // CoordinateArgument.parse(reader): absolute block coordinates are ints, relative ones doubles.
                boolean whole = !relative && (mode == Mode.BLOCK || mode == Mode.COLUMN);
                Double d = whole ? whole(digits) : decimal(digits);
                if (d == null) return null;
                v = d;
                // CoordinateArgument.parse(reader, true): Vec3 centers absolute x and z written without a point.
                if (mode == Mode.VEC3 && !relative && i != 1 && !digits.contains(".")) v += .5;
            }
            if (relative && !(mode == Mode.ROTATION ? st.rotKnown : st.posKnown)) return null;
            out[i] = relative ? v + base[i] : v;
        }
        return out;
    }

    /** Brigadier StringReader.readDouble accepts digits, '.' and '-' only. */
    static Double decimal(String s) {
        if (s.isEmpty() || !s.chars().allMatch(c -> c >= '0' && c <= '9' || c == '.' || c == '-')) return null;
        try { return Double.parseDouble(s); } catch (NumberFormatException e) { return null; }
    }

    private static Double whole(String s) {
        if (!s.matches("-?[0-9]+")) return null;
        try { return (double) Integer.parseInt(s); } catch (NumberFormatException e) { return null; }
    }

    /** LookingPosArgument.toAbsolutePos: left, up and forwards along the rotation, from the anchor. */
    private static double[] local(State st, double left, double up, double forwards) {
        final float rad = (float) (Math.PI / 180.0);
        float f = cos((st.yaw + 90.0F) * rad), g = sin((st.yaw + 90.0F) * rad);
        float h = cos(-st.pitch * rad), i = sin(-st.pitch * rad);
        float j = cos((-st.pitch + 90.0F) * rad), k = sin((-st.pitch + 90.0F) * rad);
        double ax = f * h, ay = i, az = g * h;
        double bx = f * j, by = k, bz = g * j;
        double cx = -(ay * bz - az * by), cy = -(az * bx - ax * bz), cz = -(ax * by - ay * bx);
        double oy = st.y + (st.eyes ? st.origin.eyeHeight() : 0);
        return new double[]{st.x + (ax * forwards + bx * up + cx * left), oy + (ay * forwards + by * up + cy * left),
                st.z + (az * forwards + bz * up + cz * left)};
    }

    /** MathHelper.sin: entry of the 65536-step sine table, computed on demand instead of stored. */
    static float sin(float v) { return (float) Math.sin((double) ((int) (v * 10430.378F) & 65535) * Math.PI * 2.0 / 65536.0); }

    static float cos(float v) { return (float) Math.sin((double) ((int) (v * 10430.378F + 16384.0F) & 65535) * Math.PI * 2.0 / 65536.0); }

    static float wrap(float degrees) {
        float f = degrees % 360.0F;
        if (f >= 180.0F) f -= 360.0F;
        if (f < -180.0F) f += 360.0F;
        return f;
    }

    private static final double ROUNDER = Double.longBitsToDouble(4805340802404319232L);
    private static final double[] ASIN = new double[257], COS_ASIN = new double[257];
    static {
        for (int i = 0; i < 257; i++) {
            double e = Math.asin(i / 256.0);
            COS_ASIN[i] = Math.cos(e);
            ASIN[i] = e;
        }
    }

    /** MathHelper.atan2, the table approximation the server uses for execute facing. */
    static double atan2(double y, double x) {
        double d = x * x + y * y;
        if (Double.isNaN(d)) return Double.NaN;
        boolean negY = y < 0.0;
        if (negY) y = -y;
        boolean negX = x < 0.0;
        if (negX) x = -x;
        boolean swap = y > x;
        if (swap) { double e = x; x = y; y = e; }
        double half = 0.5 * d;
        double e = Double.longBitsToDouble(6910469410427058090L - (Double.doubleToRawLongBits(d) >> 1));
        e = e * (1.5 - half * e * e);
        x *= e;
        y *= e;
        double f = ROUNDER + y;
        int i = (int) Double.doubleToRawLongBits(f);
        double g = ASIN[i], h = COS_ASIN[i];
        double j = f - ROUNDER;
        double k = y * h - x * j;
        double m = g + (6.0 + k * k) * k * 0.16666666666666666;
        if (swap) m = (Math.PI / 2) - m;
        if (negX) m = Math.PI - m;
        if (negY) m = -m;
        return m;
    }

    private static String text(List<Part> args, String name) {
        for (var p : args) if (!p.literal() && p.name().equals(name)) return p.text();
        return null;
    }

    private static boolean literal(List<Part> args, String name) {
        for (var p : args) if (p.literal() && p.name().equals(name)) return true;
        return false;
    }

    /** Positional options of an entity selector (EntitySelectorOptions x, y, z, dx, dy, dz, distance). */
    record Selector(char base, Double x, Double y, Double z, Double dx, Double dy, Double dz, double min, double max) {
        boolean bounded() { return dx != null || dy != null || dz != null || !Double.isNaN(max); }
    }

    /** Parses @p, @a, @r, @s or @e with options; null for player names, UUIDs and malformed text. */
    static Selector selector(String text) {
        if (text.length() < 2 || text.charAt(0) != '@' || "parse".indexOf(text.charAt(1)) < 0) return null;
        var options = new HashMap<String, String>();
        if (text.length() > 2) {
            if (text.charAt(2) != '[' || !text.endsWith("]")) return null;
            for (String option : split(text.substring(3, text.length() - 1))) {
                int eq = option.indexOf('=');
                if (eq > 0) options.putIfAbsent(option.substring(0, eq).strip(), option.substring(eq + 1).strip());
            }
        }
        double[] distance = range(options.get("distance"));
        return new Selector(text.charAt(1), value(options, "x"), value(options, "y"), value(options, "z"),
                value(options, "dx"), value(options, "dy"), value(options, "dz"), distance[0], distance[1]);
    }

    private static Double value(Map<String, String> options, String key) {
        String v = options.get(key);
        return v == null ? null : decimal(v);
    }

    /** Splits selector options at top-level commas, outside quotes, braces and brackets (nbt=, scores=). */
    static List<String> split(String body) {
        var out = new ArrayList<String>();
        int depth = 0, start = 0;
        char quote = 0;
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (quote != 0) {
                if (c == '\\') i++;
                else if (c == quote) quote = 0;
            } else if (c == '"' || c == '\'') quote = c;
            else if (c == '{' || c == '[') depth++;
            else if (c == '}' || c == ']') depth--;
            else if (c == ',' && depth == 0) { out.add(body.substring(start, i)); start = i + 1; }
        }
        out.add(body.substring(start));
        return out;
    }

    /** NumberRange.DoubleRange.parse: 5, ..5, 5.. or 1..5; NaN marks an open end. */
    static double[] range(String s) {
        double[] none = {Double.NaN, Double.NaN};
        if (s == null) return none;
        int dots = s.indexOf("..");
        if (dots < 0) {
            Double v = decimal(s);
            return v == null ? none : new double[]{v, v};
        }
        Double lo = dots == 0 ? null : decimal(s.substring(0, dots));
        Double hi = dots + 2 >= s.length() ? null : decimal(s.substring(dots + 2));
        return new double[]{lo == null ? Double.NaN : lo, hi == null ? Double.NaN : hi};
    }

    /** Collects regions and warnings of one command. */
    private static final class Builder {
        final World world;
        final List<Region> regions = new ArrayList<>();
        final Set<Warning> warnings = EnumSet.noneOf(Warning.class);
        Targets targets = Targets.NONE;
        boolean unknown;
        long limit;

        Builder(World world) { this.world = world; }

        boolean elsewhere(State st) {
            boolean other = !st.dimension.equals(world.dimension());
            if (other) warnings.add(Warning.ELSEWHERE);
            return other;
        }

        /** EntitySelector.getEntities: a dx/dy/dz box from the position, and a sphere of the distance maximum. */
        void selectors(List<Part> args, State st) {
            for (var p : args) {
                if (p.literal() || !p.text().startsWith("@")) continue;
                var s = selector(p.text());
                if (s == null) continue;
                if (!s.bounded()) {
                    if (s.base() != 's') targets = Targets.ANY;
                    else if (targets == Targets.NONE) targets = Targets.SELF;
                    continue;
                }
                if ((s.x() == null || s.y() == null || s.z() == null) && !st.posKnown) { unknown = true; continue; }
                double x = s.x() != null ? s.x() : st.x, y = s.y() != null ? s.y() : st.y, z = s.z() != null ? s.z() : st.z;
                boolean other = elsewhere(st);
                if (s.dx() != null || s.dy() != null || s.dz() != null) {
                    // EntitySelectorReader.createBox: from min(0, d) to max(0, d) + 1 on each axis.
                    double dx = s.dx() == null ? 0 : s.dx(), dy = s.dy() == null ? 0 : s.dy(), dz = s.dz() == null ? 0 : s.dz();
                    regions.add(new Region(Kind.BOX, x + Math.min(0, dx), y + Math.min(0, dy), z + Math.min(0, dz),
                            x + Math.max(0, dx) + 1, y + Math.max(0, dy) + 1, z + Math.max(0, dz) + 1, 0, other));
                }
                if (!Double.isNaN(s.max()))
                    regions.add(new Region(Kind.SPHERE, x - s.max(), y - s.max(), z - s.max(), x + s.max(), y + s.max(), z + s.max(), 0, other));
            }
        }

        void command(String head, List<Part> args, State st) {
            switch (head) {
                case "fill" -> fill(args, st);
                case "setblock" -> {
                    int[] p = block(text(args, "pos"), st);
                    if (p == null) { unknown = true; return; }
                    boolean other = elsewhere(st);
                    regions.add(blocks(Kind.BLOCK, p, p, other));
                    if (!other) check(p);
                }
                case "clone" -> clone(args, st);
                case "fillbiome" -> fillbiome(args, st);
                case "forceload" -> forceload(args, st);
                case "summon" -> point(text(args, "pos"), st);
                case "teleport" -> {
                    if (text(args, "location") != null) point(text(args, "location"), st);
                    else if (text(args, "destination") != null) unknown = true;
                }
                case "particle" -> particle(args, st);
                case "kill" -> { if (text(args, "targets") == null && targets == Targets.NONE) targets = Targets.SELF; }
                default -> { if (args.stream().anyMatch(Part::positional)) unknown = true; }
            }
        }

        /** FillCommand: BlockBox of from and to, limited by commandModificationBlockLimit; both corners must be loaded. */
        void fill(List<Part> args, State st) {
            int[] a = block(text(args, "from"), st), b = block(text(args, "to"), st);
            if (a == null || b == null) { unknown = true; return; }
            boolean other = elsewhere(st);
            var g = blocks(Kind.BLOCKS, a, b, other);
            regions.add(g);
            limit(g.count(), world.blockLimit());
            if (!other) { check(a); check(b); }
        }

        /**
         * CloneCommand: the copy starts at destination with the size of the source box; both regions must be loaded
         * (World.isRegionLoaded), and they may only overlap in force or move mode within one dimension.
         */
        void clone(List<Part> args, State st) {
            int[] a = block(text(args, "begin"), st), b = block(text(args, "end"), st), d = block(text(args, "destination"), st);
            if (a == null || b == null || d == null) { unknown = true; return; }
            String from = dimension(text(args, "sourceDimension"), st), to = dimension(text(args, "targetDimension"), st);
            boolean otherSource = !from.equals(world.dimension()), otherTarget = !to.equals(world.dimension());
            if (otherSource || otherTarget) warnings.add(Warning.ELSEWHERE);
            var source = blocks(Kind.BLOCKS, a, b, otherSource);
            int[] e = {d[0] + (int) (source.maxX() - source.minX()) - 1, d[1] + (int) (source.maxY() - source.minY()) - 1,
                    d[2] + (int) (source.maxZ() - source.minZ()) - 1};
            var copy = blocks(Kind.COPY, d, e, otherTarget);
            regions.add(source);
            regions.add(copy);
            limit(source.count(), world.blockLimit());
            boolean overlap = from.equals(to) && source.minX() < copy.maxX() && copy.minX() < source.maxX()
                    && source.minY() < copy.maxY() && copy.minY() < source.maxY() && source.minZ() < copy.maxZ() && copy.minZ() < source.maxZ();
            if (overlap && !literal(args, "force") && !literal(args, "move")) warnings.add(Warning.OVERLAP);
            if (!otherSource) { check(a); check(b); area(source); }
            if (!otherTarget) { check(d); area(copy); }
        }

        /** FillBiomeCommand: corners snap down to the 4-block biome grid; the limit counts the snapped BlockBox. */
        void fillbiome(List<Part> args, State st) {
            int[] a = block(text(args, "from"), st), b = block(text(args, "to"), st);
            if (a == null || b == null) { unknown = true; return; }
            boolean other = elsewhere(st);
            int[] lo = new int[3], hi = new int[3];
            long count = 1;
            for (int i = 0; i < 3; i++) {
                int p = Math.floorDiv(a[i], 4) * 4, q = Math.floorDiv(b[i], 4) * 4;
                lo[i] = Math.min(p, q);
                hi[i] = Math.max(p, q);
                count *= hi[i] - lo[i] + 1;
            }
            var g = new Region(Kind.BIOMES, lo[0], lo[1], lo[2], hi[0] + 4, hi[1] + 4, hi[2] + 4, count, other);
            regions.add(g);
            limit(count, world.blockLimit());
            if (!other) { check(a); check(b); area(g); }
        }

        /** ForceLoadCommand.executeChange: chunk area of two columns, at most 256 chunks. */
        void forceload(List<Part> args, State st) {
            if (!literal(args, "add") && !literal(args, "remove") || text(args, "from") == null) return;
            double[] a = resolve(text(args, "from"), Mode.COLUMN, st);
            double[] b = text(args, "to") == null ? a : resolve(text(args, "to"), Mode.COLUMN, st);
            if (a == null || b == null) { unknown = true; return; }
            long x0 = (long) Math.floor(Math.min(a[0], b[0])), x1 = (long) Math.floor(Math.max(a[0], b[0]));
            long z0 = (long) Math.floor(Math.min(a[1], b[1])), z1 = (long) Math.floor(Math.max(a[1], b[1]));
            if (x0 < -HORIZONTAL || z0 < -HORIZONTAL || x1 >= HORIZONTAL || z1 >= HORIZONTAL) warnings.add(Warning.OUTSIDE);
            long cx0 = Math.floorDiv(x0, 16), cx1 = Math.floorDiv(x1, 16), cz0 = Math.floorDiv(z0, 16), cz1 = Math.floorDiv(z1, 16);
            long count = (cx1 - cx0 + 1) * (cz1 - cz0 + 1);
            regions.add(new Region(Kind.CHUNKS, cx0 * 16, world.bottomY(), cz0 * 16, (cx1 + 1) * 16, world.topY(), (cz1 + 1) * 16,
                    count, elsewhere(st)));
            limit(count, CHUNK_LIMIT);
        }

        /** SummonCommand and TeleportCommand: a Vec3 position, the source position when omitted. */
        void point(String pos, State st) {
            double[] p = pos == null ? (st.posKnown ? new double[]{st.x, st.y, st.z} : null) : resolve(pos, Mode.VEC3, st);
            if (p == null) { unknown = true; return; }
            regions.add(new Region(Kind.POINT, p[0], p[1], p[2], p[0], p[1], p[2], 0, elsewhere(st)));
        }

        /** ParticleCommand: count particles spread by the delta (Vec3 without centering); count 0 is one particle. */
        void particle(List<Part> args, State st) {
            String delta = text(args, "delta"), count = text(args, "count");
            point(text(args, "pos"), st);
            if (delta == null || regions.isEmpty() || regions.get(regions.size() - 1).kind() != Kind.POINT) return;
            double[] d = resolve(delta, Mode.DELTA, st);
            Double n = count == null ? null : whole(count);
            if (d == null || n == null || n <= 0 || d[0] == 0 && d[1] == 0 && d[2] == 0) return;
            var c = regions.remove(regions.size() - 1);
            double dx = Math.abs(d[0]), dy = Math.abs(d[1]), dz = Math.abs(d[2]);
            regions.add(new Region(Kind.SPREAD, c.minX() - dx, c.minY() - dy, c.minZ() - dz, c.maxX() + dx, c.maxY() + dy,
                    c.maxZ() + dz, 0, c.elsewhere()));
        }

        int[] block(String text, State st) {
            if (text == null) return null;
            double[] p = resolve(text, Mode.BLOCK, st);
            // PosArgument.toAbsoluteBlockPos is BlockPos.ofFloored.
            return p == null ? null : new int[]{(int) Math.floor(p[0]), (int) Math.floor(p[1]), (int) Math.floor(p[2])};
        }

        String dimension(String text, State st) {
            if (text == null) return st.dimension;
            return text.contains(":") ? text : "minecraft:" + text;
        }

        Region blocks(Kind kind, int[] a, int[] b, boolean other) {
            long sx = Math.abs((long) a[0] - b[0]) + 1, sy = Math.abs((long) a[1] - b[1]) + 1, sz = Math.abs((long) a[2] - b[2]) + 1;
            return new Region(kind, Math.min(a[0], b[0]), Math.min(a[1], b[1]), Math.min(a[2], b[2]),
                    Math.max(a[0], b[0]) + 1, Math.max(a[1], b[1]) + 1, Math.max(a[2], b[2]) + 1, sx * sy * sz, other);
        }

        void limit(long count, long max) {
            limit = max;
            if (count > max) warnings.add(Warning.TOO_BIG);
        }

        /** BlockPosArgumentType.getLoadedBlockPos: the chunk must be loaded and the block inside the build limit. */
        void check(int[] p) {
            if (p[1] < world.bottomY() || p[1] >= world.topY() || Math.abs((long) p[0]) >= HORIZONTAL || Math.abs((long) p[2]) >= HORIZONTAL)
                warnings.add(Warning.OUTSIDE);
            else if (!world.chunks().loaded(p[0] >> 4, p[2] >> 4)) warnings.add(Warning.UNLOADED);
        }

        /** World.isRegionLoaded over the chunks of a region; skipped above 4096 chunks, where the limit fails first. */
        void area(Region g) {
            long x0 = Math.floorDiv((long) g.minX(), 16), x1 = Math.floorDiv((long) g.maxX() - 1, 16);
            long z0 = Math.floorDiv((long) g.minZ(), 16), z1 = Math.floorDiv((long) g.maxZ() - 1, 16);
            if ((x1 - x0 + 1) * (z1 - z0 + 1) > 4096) return;
            for (long x = x0; x <= x1; x++)
                for (long z = z0; z <= z1; z++)
                    if (!world.chunks().loaded((int) x, (int) z)) { warnings.add(Warning.UNLOADED); return; }
        }
    }
}
