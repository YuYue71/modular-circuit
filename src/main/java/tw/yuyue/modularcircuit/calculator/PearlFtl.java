package tw.yuyue.modularcircuit.calculator;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import tw.yuyue.modularcircuit.calculator.PearlCannon.Vec;

/**
 * General FTL pearl cannon model for the pearl cannon calculator (2.3): a cannon with a TNT spot at each corner of
 * the pearl's cell, fired in one of the four directions, and its settings files.
 *
 * Ported from PearlCalculatorCore (https://github.com/LegendsOfSky/PearlCalculatorCore, PearlCalculatorLib: General,
 * VectorCalculation, World, Settings), the calculator many FTL cannon builders ship their settings for, published
 * under the MIT license. Its notice:
 *
 *   MIT License
 *
 *   Copyright (c) 2021 LegendsOfSky
 *
 *   Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated
 *   documentation files (the "Software"), to deal in the Software without restriction, including without limitation
 *   the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and
 *   to permit persons to whom the Software is furnished to do so, subject to the following conditions:
 *
 *   The above copyright notice and this permission notice shall be included in all copies or substantial portions
 *   of the Software.
 *
 *   THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO
 *   THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 *   AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF
 *   CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS
 *   IN THE SOFTWARE.
 *
 * The model, as in the original: the pearl stands at its absolute position plus a small offset inside its cell. The
 * four TNT corners are given relative to the pearl's x and z (absolute y). The red and blue TNT each start at one
 * corner, opposite each other; to fire a direction, the one already behind the pearl stays and the other is moved
 * (by slime blocks in the build) to the remaining corner on that side. A TNT pushes the pearl by its count times
 * motion(), the original's port of the explosion: the pearl taken 0.98/16 above the TNT, the push along the line to
 * the pearl's eyes, scaled by 1 - distance/8, with float square roots as the original (old Minecraft's
 * MathHelper.sqrt). The pearl then moves p += v, v = 0.99 v - (0, 0.03, 0) each tick, simulated tick by tick.
 * The TNT search solves the two counts for the target in the plane, divides by the flight's sum of 0.99^k for each
 * tick count, rounds them (half to even, as .NET's Convert.ToInt32) and tries every count within 5 of them.
 *
 * Changes from the original, each where it would crash or depend on history: an unrepresentable count (no
 * solution, say two TNT spots in a line) gives no results instead of an exception; the largest TNT total and
 * distance used by the weighted order are taken per search, not kept across all searches; the trace starts from a
 * copy of the pearl (the original moves its stored pearl by the offset on every trace); an offset outside the TNT
 * square counts as none, as the original's setter keeps it out. Exposure (TNT behind blocks) and collisions are not
 * modelled, as in the original. Pure math and JSON, no game classes.
 */
final class PearlFtl {
    private PearlFtl() {}

    /** The original's direction flags: a side is one bit, a corner two. */
    static final int NORTH = 1, SOUTH = 2, EAST = 4, WEST = 8;
    static final int NORTH_WEST = NORTH | WEST, NORTH_EAST = NORTH | EAST, SOUTH_WEST = SOUTH | WEST, SOUTH_EAST = SOUTH | EAST;
    static final int[] SIDES = {NORTH, SOUTH, EAST, WEST};
    static final int[] CORNERS = {NORTH_WEST, NORTH_EAST, SOUTH_WEST, SOUTH_EAST};

    /** The original's default cannon (Data.Reset): a pearl over a 1 block TNT square. */
    static final double CORNER = 0.884999990463257, TNT_Y = 170.5, PEARL_Y = 170.34722638929412, PEARL_VY = 0.2716278719434352;

    /** A cannon, as the original's CannonSettings; mutable for the edit screen. */
    static final class Cannon {
        String name = "Default";
        /** Most TNT on each side; 0 for no limit. */
        int maxTnt;
        /** Corner the red TNT starts at; blue always starts at the opposite one. */
        int red = SOUTH_EAST;
        Vec northWest = new Vec(-CORNER, TNT_Y, -CORNER), northEast = new Vec(CORNER, TNT_Y, -CORNER),
                southWest = new Vec(-CORNER, TNT_Y, CORNER), southEast = new Vec(CORNER, TNT_Y, CORNER);
        double offsetX, offsetZ;
        Vec pearl = new Vec(0, PEARL_Y, 0), motion = new Vec(0, PEARL_VY, 0);
        /** TNT per dispenser group, for the combination shown with a result; may be empty. */
        List<Integer> redGroups = new ArrayList<>(), blueGroups = new ArrayList<>();

        int blue() { return opposite(red); }

        Vec corner(int c) {
            return switch (c) {
                case NORTH_WEST -> northWest;
                case NORTH_EAST -> northEast;
                case SOUTH_WEST -> southWest;
                case SOUTH_EAST -> southEast;
                default -> new Vec(0, 0, 0);
            };
        }

        void corner(int c, Vec v) {
            switch (c) {
                case NORTH_WEST -> northWest = v;
                case NORTH_EAST -> northEast = v;
                case SOUTH_WEST -> southWest = v;
                case SOUTH_EAST -> southEast = v;
                default -> { }
            }
        }

        /** The original's PearlOffset setter: only an offset strictly inside the south-east to north-west square. */
        boolean offsetInside() {
            return offsetX < southEast.x() && offsetZ < southEast.z() && offsetX > northWest.x() && offsetZ > northWest.z();
        }

        /** Where the pearl starts: its position plus the offset (none when outside the square). */
        Vec start() {
            return offsetInside() ? pearl.add(new Vec(offsetX, 0, offsetZ)) : pearl;
        }

        Cannon copy() {
            var c = new Cannon();
            c.name = name; c.maxTnt = maxTnt; c.red = red;
            c.northWest = northWest; c.northEast = northEast; c.southWest = southWest; c.southEast = southEast;
            c.offsetX = offsetX; c.offsetZ = offsetZ; c.pearl = pearl; c.motion = motion;
            c.redGroups = new ArrayList<>(redGroups);
            c.blueGroups = new ArrayList<>(blueGroups);
            return c;
        }
    }

    /** One TNT choice that lands within the allowed distance: the pearl's state after its ticks. */
    record Result(double distance, int tick, int red, int blue, int total, Vec position, Vec motion) {}

    /** A search: the firing direction and its angle, the results in search order, and the weighted order's scales. */
    record Search(int direction, double angle, List<Result> results, int largestTotal, double largestDistance) {}

    /** The pearl at one tick of a trace (tick 0 is right after the explosions). */
    record State(int tick, Vec position, Vec motion) {}

    // ---- directions -------------------------------------------------------------------------------------------

    /** The original's Invert: flips north and south, east and west. */
    static int invert(int d) {
        int out = 0;
        if ((d & 0b0011) > 0) out = ~d & 0b0011;
        if ((d & 0b1100) > 0) out |= ~d & 0b1100;
        return out;
    }

    static int opposite(int corner) { return invert(corner); }

    /**
     * The original's WorldAngle: the Minecraft yaw from one point to another in degrees (0 south, -90 east, 90 west,
     * 180 north), 370 when they coincide in the plane.
     */
    static double angle(double fromX, double fromZ, double toX, double toZ) {
        double x = toX - fromX, z = toZ - fromZ;
        if (x == 0 && z == 0) return 370;
        if (x > 0) {
            if (z > 0) return -(Math.atan(x / z) * 180 / Math.PI);
            if (z == 0) return -90;
            return -(180 - Math.atan(-x / z) * 180 / Math.PI);
        }
        if (x < 0) {
            if (z > 0) return Math.atan(-x / z) * 180 / Math.PI;
            if (z == 0) return 90;
            return 180 - Math.atan(x / z) * 180 / Math.PI;
        }
        return z > 0 ? 0 : 180;
    }

    /** The original's GetDirection: the side a yaw points to; 0 for none (the 370 of coinciding points). */
    static int direction(double angle) {
        if (angle > -135 && angle <= -45) return EAST;
        if (angle > -45 && angle <= 45) return SOUTH;
        if (angle > 45 && angle <= 135) return WEST;
        if ((angle > 135 && angle <= 180) || (angle > -180 && angle <= -135)) return NORTH;
        return 0;
    }

    // ---- vectors and flight -----------------------------------------------------------------------------------

    /** The original's VectorCalculation.CalculateMotion: the push one TNT at tnt gives a pearl at pearl. */
    static Vec motion(Vec pearl, Vec tnt) {
        Vec t = new Vec(tnt.x(), tnt.y() + 0.98F * 0.0625D, tnt.z());
        Vec d = pearl.minus(t);
        double length = (float) Math.sqrt(d.x() * d.x() + d.y() * d.y() + d.z() * d.z());
        double scale = length / 8;
        Vec v = new Vec(d.x(), pearl.y() + (0.85F * 0.25F) - t.y(), d.z());
        double norm = (float) Math.sqrt(v.x() * v.x() + v.y() * v.y() + v.z() * v.z());
        v = new Vec(v.x() / norm, v.y() / norm, v.z() / norm);
        double strength = 1.0D - scale;
        return v.times(strength);
    }

    /**
     * The original's CalculateTNTVector: {red, blue} pushes for one firing direction. The pearl is taken at the
     * offset (the corners' frame) at its own height.
     */
    static Vec[] vectors(Cannon c, int direction) {
        Vec at = c.offsetInside() ? new Vec(c.offsetX, c.pearl.y(), c.offsetZ) : new Vec(0, c.pearl.y(), 0);
        int red = c.red, blue = c.blue();
        if ((direction & blue) == 0) {
            // Blue already stands behind the pearl; red moves to the other corner on that side.
            int moved = (~(direction | blue) & 0b1111) | invert(direction);
            return new Vec[] {motion(at, c.corner(moved)), motion(at, c.corner(blue))};
        }
        int moved = (~(direction | red) & 0b1111) | invert(direction);
        return new Vec[] {motion(at, c.corner(red)), motion(at, c.corner(moved))};
    }

    /** The pearl after the explosions and the given ticks: {position, motion}. */
    private static Vec[] fly(Vec start, Vec motion, int ticks) {
        Vec p = start, v = motion;
        for (int i = 0; i < ticks; i++) {
            p = p.add(v);
            v = v.times(0.99);
            v = new Vec(v.x(), v.y() - 0.03, v.z());
        }
        return new Vec[] {p, v};
    }

    /** .NET's Convert.ToInt32 for a double: half to even; null where it would throw (NaN, infinite, out of range). */
    static Integer round(double v) {
        if (!Double.isFinite(v)) return null;
        double r = Math.rint(v);
        if (r > Integer.MAX_VALUE || r < Integer.MIN_VALUE) return null;
        return (int) r;
    }

    /**
     * The original's CalculateTNTAmount: every TNT choice that lands within maxDistance on both axes of the target,
     * within the cannon's limit and with no negative count, for 1 to maxTicks ticks. Null when the target is the
     * pearl itself or the counts cannot be represented (no solution).
     */
    static Search search(Cannon c, double targetX, double targetZ, int maxTicks, double maxDistance) {
        Vec start = c.start();
        double dx = targetX - start.x(), dz = targetZ - start.z();
        if (dx == 0 && dz == 0) return null;
        double angle = angle(start.x(), start.z(), targetX, targetZ);
        int direction = direction(angle);
        Vec[] v = vectors(c, direction);
        Vec red = v[0], blue = v[1];
        double trueRed = (dz * blue.x() - dx * blue.z()) / (red.z() * blue.x() - blue.z() * red.x());
        double trueBlue = (dx - trueRed * red.x()) / blue.x();
        var out = new ArrayList<Result>();
        int largestTotal = 0;
        double largestDistance = 0, divider = 0;
        for (int tick = 1; tick <= maxTicks; tick++) {
            divider += Math.pow(0.99, tick - 1);
            Integer r0 = round(trueRed / divider), b0 = round(trueBlue / divider);
            if (r0 == null || b0 == null) return null;
            for (int r = -5; r <= 5; r++) {
                for (int b = -5; b <= 5; b++) {
                    int nr = r0 + r, nb = b0 + b;
                    Vec motion = c.motion.add(red.times(nr).add(blue.times(nb)));
                    Vec[] end = fly(start, motion, tick);
                    Vec p = end[0];
                    if (Math.abs(p.x() - targetX) > maxDistance || Math.abs(p.z() - targetZ) > maxDistance) continue;
                    double ex = targetX - p.x(), ez = targetZ - p.z();
                    var result = new Result(Math.sqrt(ex * ex + ez * ez), tick, nr, nb, nr + nb, p, end[1]);
                    if ((c.maxTnt <= 0 || (nb <= c.maxTnt && nr <= c.maxTnt)) && nb >= 0 && nr >= 0) out.add(result);
                    largestTotal = Math.max(largestTotal, result.total());
                    largestDistance = Math.max(largestDistance, result.distance());
                }
            }
        }
        return new Search(direction, angle, out, largestTotal, largestDistance);
    }

    /** The original's CalculatePearlTrace: the pearl from the explosions (tick 0) to the given ticks. */
    static List<State> trace(Cannon c, int redCount, int blueCount, int ticks, int direction) {
        Vec[] v = vectors(c, direction);
        Vec p = c.start(), m = c.motion.add(v[0].times(redCount).add(v[1].times(blueCount)));
        var out = new ArrayList<State>(ticks + 1);
        out.add(new State(0, p, m));
        for (int i = 1; i <= ticks; i++) {
            p = p.add(m);
            m = m.times(0.99);
            m = new Vec(m.x(), m.y() - 0.03, m.z());
            out.add(new State(i, p, m));
        }
        return out;
    }

    /**
     * The original's CalculateTNTConfiguration for one colour: groups taken largest first while they fit. Returns
     * the groups used and, last, what is left over (0 when the groups make the count exactly).
     */
    static List<Integer> combination(List<Integer> groups, int amount) {
        var sorted = new ArrayList<>(groups);
        sorted.sort(Comparator.reverseOrder());
        var used = new ArrayList<Integer>();
        for (int g : sorted) {
            if (g > 0 && amount >= g) { amount -= g; used.add(g); }
        }
        used.add(amount);
        return used;
    }

    // ---- orders -----------------------------------------------------------------------------------------------

    static final Comparator<Result> BY_DISTANCE = Comparator.comparingDouble(Result::distance);
    static final Comparator<Result> BY_TICK = Comparator.comparingInt(Result::tick).thenComparing(BY_DISTANCE);
    static final Comparator<Result> BY_TOTAL = Comparator.comparingInt(Result::total).thenComparing(BY_DISTANCE);

    /**
     * The original's default order (weighted distance): distance x (101 - weight) / largest distance less
     * total x (weight + 1) x 80 / largest total, smallest first. A weight of 0 to 100 leans from distance to TNT.
     */
    static Comparator<Result> weighted(int weight, Search s) {
        double largestTotal = s.largestTotal() == 0 ? 1 : s.largestTotal();
        double largestDistance = s.largestDistance() == 0 ? 1 : s.largestDistance();
        return Comparator.comparingDouble(r -> r.distance() * (101 - weight) / largestDistance
                - r.total() * (weight + 1) * 80 / largestTotal);
    }

    // ---- settings files ---------------------------------------------------------------------------------------

    /** What a settings file holds: its cannons, the selected one, and the target and weight it was saved with. */
    record Collection(List<Cannon> cannons, String selected, double targetX, double targetZ, int weight) {}

    /** A side or corner from a settings file: a name ("North", "SouthEast", "North, West"), any case, or a number. */
    static int parseDirection(JsonElement e) {
        if (e == null || e.isJsonNull()) return 0;
        String s = e.getAsString().strip();
        try {
            return Integer.parseInt(s) & 0b1111;
        } catch (NumberFormatException notNumber) {
            int bits = 0;
            for (String part : s.split(",")) {
                bits |= switch (part.strip().toLowerCase(Locale.ROOT).replace(" ", "")) {
                    case "north", "n" -> NORTH;
                    case "south", "s" -> SOUTH;
                    case "east", "e" -> EAST;
                    case "west", "w" -> WEST;
                    case "northwest", "nw" -> NORTH_WEST;
                    case "northeast", "ne" -> NORTH_EAST;
                    case "southwest", "sw" -> SOUTH_WEST;
                    case "southeast", "se" -> SOUTH_EAST;
                    default -> 0;
                };
            }
            return bits;
        }
    }

    /** The name a settings file uses for a side or corner. */
    static String directionName(int d) {
        return switch (d) {
            case NORTH -> "North";
            case SOUTH -> "South";
            case EAST -> "East";
            case WEST -> "West";
            case NORTH_WEST -> "NorthWest";
            case NORTH_EAST -> "NorthEast";
            case SOUTH_WEST -> "SouthWest";
            case SOUTH_EAST -> "SouthEast";
            default -> "None";
        };
    }

    private static boolean corner(int d) { return (d & 0b0011) != 0 && (d & 0b1100) != 0 && Integer.bitCount(d) == 2; }

    private static Vec vec(JsonObject o, String key) {
        if (!(o.get(key) instanceof JsonObject v)) throw new IllegalArgumentException(key);
        return new Vec(v.get("X").getAsDouble(), v.has("Y") ? v.get("Y").getAsDouble() : 0, v.get("Z").getAsDouble());
    }

    private static List<Integer> ints(JsonObject o, String key) {
        var out = new ArrayList<Integer>();
        if (o.get(key) instanceof JsonArray a) for (var e : a) out.add(e.getAsInt());
        return out;
    }

    /** One cannon from its JSON: the four corners and the pearl are required, the rest falls back to defaults. */
    private static Cannon cannon(JsonObject o, String nameKey, String redKey, JsonObject pearlRoot, JsonObject offsetRoot) {
        var c = new Cannon();
        if (o.has(nameKey) && !o.get(nameKey).isJsonNull()) c.name = o.get(nameKey).getAsString();
        if (o.has("MaxTNT")) c.maxTnt = o.get("MaxTNT").getAsInt();
        int red = parseDirection(o.get(redKey));
        if (corner(red)) c.red = red;
        c.northWest = vec(o, "NorthWestTNT");
        c.northEast = vec(o, "NorthEastTNT");
        c.southWest = vec(o, "SouthWestTNT");
        c.southEast = vec(o, "SouthEastTNT");
        if (offsetRoot.get("Offset") instanceof JsonObject off) {
            c.offsetX = off.get("X").getAsDouble();
            c.offsetZ = off.get("Z").getAsDouble();
        }
        if (!(pearlRoot.get("Pearl") instanceof JsonObject pearl)) throw new IllegalArgumentException("Pearl");
        c.pearl = vec(pearl, "Position");
        c.motion = vec(pearl, "Motion");
        c.redGroups = ints(o, "RedTNTConfiguration");
        c.blueGroups = ints(o, "BlueTNTConfiguration");
        return c;
    }

    /**
     * Reads a settings file of the original: version 2.71 (a list of cannons) or the older single cannon files
     * (version 2.7 and before, read as "Default"), as its SettingsJsonConverter does.
     * Throws IllegalArgumentException (or Gson's exceptions) for anything that is not such a file.
     */
    static Collection read(String json) {
        JsonElement parsed = JsonParser.parseString(json);
        if (!(parsed instanceof JsonObject root)) throw new IllegalArgumentException("not an object");
        var cannons = new ArrayList<Cannon>();
        String selected = null;
        String version = root.has("Version") && !root.get("Version").isJsonNull() ? root.get("Version").getAsString() : null;
        if (version != null && version.length() <= "2.7".length()) {
            var c = cannon(root, "CannonName", "DefaultRedTNTDirection", root, root);
            c.name = "Default";
            cannons.add(c);
        } else {
            if (!(root.get("CannonSettings") instanceof JsonArray list) || list.isEmpty()) throw new IllegalArgumentException("CannonSettings");
            for (var e : list) {
                if (!(e instanceof JsonObject o)) throw new IllegalArgumentException("CannonSettings");
                cannons.add(cannon(o, "CannonName", "DefaultRedDirection", o, o));
            }
            if (root.has("SelectedCannon") && !root.get("SelectedCannon").isJsonNull()) selected = root.get("SelectedCannon").getAsString();
        }
        double tx = 0, tz = 0;
        if (root.get("Destination") instanceof JsonObject d) {
            tx = d.get("X").getAsDouble();
            tz = d.get("Z").getAsDouble();
        }
        int weight = root.has("TNTWeight") ? root.get("TNTWeight").getAsInt() : 0;
        return new Collection(cannons, selected, tx, tz, weight);
    }

    private static JsonObject vec(Vec v, boolean withY) {
        var o = new JsonObject();
        o.addProperty("X", v.x());
        if (withY) o.addProperty("Y", v.y());
        o.addProperty("Z", v.z());
        return o;
    }

    /** Writes cannons as a version 2.71 settings file, which the original opens as well. */
    static String write(List<Cannon> cannons, String selected, double targetX, double targetZ, int weight) {
        var root = new JsonObject();
        root.addProperty("Version", "2.71");
        root.addProperty("RedTNT", 0);
        root.addProperty("BlueTNT", 0);
        root.addProperty("TNTWeight", weight);
        root.addProperty("SelectedCannon", selected == null ? "" : selected);
        root.addProperty("Direction", "North");
        root.add("Destination", vec(new Vec(targetX, 0, targetZ), false));
        var list = new JsonArray();
        for (var c : cannons) {
            var o = new JsonObject();
            o.addProperty("CannonName", c.name);
            o.addProperty("MaxTNT", c.maxTnt);
            o.addProperty("DefaultRedDirection", directionName(c.red));
            o.addProperty("DefaultBlueDirection", directionName(c.blue()));
            o.add("NorthWestTNT", vec(c.northWest, true));
            o.add("NorthEastTNT", vec(c.northEast, true));
            o.add("SouthWestTNT", vec(c.southWest, true));
            o.add("SouthEastTNT", vec(c.southEast, true));
            o.add("Offset", vec(new Vec(c.offsetX, 0, c.offsetZ), false));
            var pearl = new JsonObject();
            pearl.add("Motion", vec(c.motion, true));
            pearl.add("Position", vec(c.pearl, true));
            o.add("Pearl", pearl);
            var red = new JsonArray();
            c.redGroups.forEach(red::add);
            var blue = new JsonArray();
            c.blueGroups.forEach(blue::add);
            o.add("RedTNTConfiguration", red);
            o.add("BlueTNTConfiguration", blue);
            list.add(o);
        }
        root.add("CannonSettings", list);
        return new GsonBuilder().setPrettyPrinting().create().toJson(root);
    }
}
