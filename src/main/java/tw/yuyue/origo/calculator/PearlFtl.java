package tw.yuyue.origo.calculator;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import tw.yuyue.origo.calculator.PearlCannon.Vec;
import tw.yuyue.origo.calculator.PearlSolver.Result;

/**
 * General FTL pearl cannon model of the pearl cannon calculator: a cannon with a TNT spot at each corner of the
 * pearl's cell, fired to one of the four sides, and its settings files.
 *
 * Ported in part from PearlCalculatorCore (https://github.com/LegendsOfSky/PearlCalculatorCore, PearlCalculatorLib:
 * General, VectorCalculation, World, Settings), the calculator many FTL cannon builders ship their settings for,
 * published under the MIT license. Its notice:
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
 * What is kept from the original: the cannon (a TNT spot at each corner of the pearl's cell, fired to one of four
 * sides), its direction flags and yaw, which corner each colour fires from for a side, the dispenser groups and the
 * result orders, and its settings files (version 2.71 with a list of cannons, and the single cannon files of 2.7 and
 * before). The red and blue TNT each start at one corner, opposite each other; to fire a side, the one already
 * behind the pearl stays and the other is moved (by slime blocks in the build) to the remaining corner on that side.
 * The four corners are given relative to the pearl's x and z, with an absolute y; the pearl stands at its absolute
 * position plus a small offset inside its cell (none when the offset lies outside the TNT square, as the original's
 * setter keeps it out).
 * The physics and the TNT search are no longer the original's: they follow the game's own 1.20.4 code in PearlSolver.
 *
 * Added for Pearl Calculator RS (PCRS, https://pcrs.lolicon.best/) cannons, from the field names its files use (its
 * code is not published): vector cannons (Mode "Vector3D", a VerticalTNT spot in the corners' frame and its own
 * MaxVerticalTNT), the cannon Y (the whole block the muzzle stands at; the cannon is used that many blocks higher or
 * lower than it was recorded) and the bit template (SideMode, RedValues, DirectionMasks, IsRedArrowCenter, see
 * PearlBits). PCRS files hold one cannon in the single cannon layout without a version, or the snake_case fields of
 * its calculator; both are read, and writePcrs writes the first.
 *
 * Risk: settings files come from other players; reading throws IllegalArgumentException (or Gson's exceptions) for
 * anything that is not one, and callers turn that into a message. Unknown fields are ignored, so files of newer
 * versions still read. Pure JSON and math, no game classes.
 * Depends on: PearlCannon.Vec, PearlSolver (orders and PCRS start position), Gson.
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

    /** A cannon, as the original's CannonSettings with the PCRS additions; mutable for the edit screen. */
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
        /** A vector cannon aims in 3D with a third, vertical TNT spot (corners' frame) and its own limit (0: none). */
        boolean vector;
        Vec vertical = new Vec(0, TNT_Y - 1, 0);
        int maxVertical;
        /** The whole block the muzzle stands at, or null for where the cannon was recorded (no shift). */
        Integer cannonY;
        /** Bit template: the group sizes (empty: none), the side for each code 00 01 10 11 (0: unset), swapped rows. */
        List<Integer> bitValues = new ArrayList<>();
        int[] bitMasks = new int[4];
        boolean bitSwapped;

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

        /** Where the pearl starts as recorded: its position plus the offset (none when outside the square). */
        Vec start() {
            return offsetInside() ? pearl.add(new Vec(offsetX, 0, offsetZ)) : pearl;
        }

        /** The block the cannon was recorded at: the whole part of the pearl's y. */
        int recordedY() { return (int) Math.floor(pearl.y()); }

        /** Blocks the cannon stands higher than recorded (the cannon Y minus the recorded one). */
        int shift() { return cannonY == null ? 0 : cannonY - recordedY(); }

        Cannon copy() {
            var c = new Cannon();
            c.name = name; c.maxTnt = maxTnt; c.red = red;
            c.northWest = northWest; c.northEast = northEast; c.southWest = southWest; c.southEast = southEast;
            c.offsetX = offsetX; c.offsetZ = offsetZ; c.pearl = pearl; c.motion = motion;
            c.redGroups = new ArrayList<>(redGroups);
            c.blueGroups = new ArrayList<>(blueGroups);
            c.vector = vector; c.vertical = vertical; c.maxVertical = maxVertical; c.cannonY = cannonY;
            c.bitValues = new ArrayList<>(bitValues);
            c.bitMasks = bitMasks.clone();
            c.bitSwapped = bitSwapped;
            return c;
        }
    }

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

    /**
     * The original's corner choice of CalculateTNTVector: {red corner, blue corner} for firing to a side. The colour
     * already behind the pearl stays; the other moves to the remaining corner on that side.
     */
    static int[] corners(Cannon c, int direction) {
        int red = c.red, blue = c.blue();
        if ((direction & blue) == 0) return new int[] {(~(direction | blue) & 0b1111) | invert(direction), blue};
        return new int[] {red, (~(direction | red) & 0b1111) | invert(direction)};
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
     * The largest values are taken over the results given.
     */
    static Comparator<Result> weighted(int weight, List<Result> results) {
        int total = 0;
        double distance = 0;
        for (Result r : results) { total = Math.max(total, r.total()); distance = Math.max(distance, r.distance()); }
        double largestTotal = total == 0 ? 1 : total, largestDistance = distance == 0 ? 1 : distance;
        return Comparator.comparingDouble(r -> r.distance() * (101 - weight) / largestDistance
                - r.total() * (weight + 1) * 80 / largestTotal);
    }

    // ---- settings files ---------------------------------------------------------------------------------------

    /**
     * What a settings file holds: its cannons, the selected one, and the target, weight and Y-plane intercept it was
     * saved with (targetY NaN when it had none).
     */
    record Collection(List<Cannon> cannons, String selected, double targetX, double targetY, double targetZ, int weight, boolean intercept) {}

    /** A side or corner from a settings file: a name ("North", "SouthEast", "North, West"), any case, or a number. */
    static int parseDirection(JsonElement e) {
        if (e == null || e.isJsonNull()) return 0;
        String s = e.getAsString().strip();
        try {
            return Integer.parseInt(s) & 0b1111;
        } catch (NumberFormatException notNumber) {
            int bits = 0;
            for (String part : s.split(",")) {
                bits |= switch (part.strip().toLowerCase(Locale.ROOT).replace(" ", "").replace("_", "")) {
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

    private static boolean side(int d) { return Integer.bitCount(d) == 1; }

    /** JSON exponents can overflow even when the token itself is a valid number. */
    private static double finite(JsonElement value) {
        double n = value.getAsDouble();
        if (!Double.isFinite(n)) throw new IllegalArgumentException("Non-finite cannon value");
        return n;
    }

    /** Reject truncated counts and wrapped integer limits before merging imported cannons. */
    private static int integer(double n) {
        if (n != (int) n) throw new IllegalArgumentException("Invalid cannon integer");
        return (int) n;
    }

    /** A number under either spelling of its key, or null. */
    private static Double number(JsonObject o, String a, String b) {
        JsonElement e = o.has(a) ? o.get(a) : o.get(b);
        return e == null || e.isJsonNull() ? null : finite(e);
    }

    /** A vector {X, Y, Z} (PascalCase, or x y z of PCRS's calculator); y may be missing (0). */
    private static Vec vec(JsonObject o, String key) {
        if (!(o.get(key) instanceof JsonObject v)) throw new IllegalArgumentException(key);
        Double x = number(v, "X", "x"), y = number(v, "Y", "y"), z = number(v, "Z", "z");
        if (x == null || z == null) throw new IllegalArgumentException(key);
        return new Vec(x, y == null ? 0 : y, z);
    }

    private static List<Integer> ints(JsonObject o, String key) {
        var out = new ArrayList<Integer>();
        if (o.get(key) instanceof JsonArray a) for (var e : a) out.add(integer(finite(e)));
        return out;
    }

    private static String text(JsonObject o, String a, String b) {
        JsonElement e = o.has(a) ? o.get(a) : o.get(b);
        return e == null || e.isJsonNull() ? null : e.getAsString();
    }

    /** One cannon in the original's layout: the four corners and the pearl are required, the rest has defaults. */
    private static Cannon cannon(JsonObject o, String nameKey, String redKey) {
        var c = new Cannon();
        if (o.has(nameKey) && !o.get(nameKey).isJsonNull()) c.name = o.get(nameKey).getAsString();
        if (o.has("MaxTNT")) c.maxTnt = integer(finite(o.get("MaxTNT")));
        int red = parseDirection(o.get(redKey));
        if (corner(red)) c.red = red;
        c.northWest = vec(o, "NorthWestTNT");
        c.northEast = vec(o, "NorthEastTNT");
        c.southWest = vec(o, "SouthWestTNT");
        c.southEast = vec(o, "SouthEastTNT");
        if (o.get("Offset") instanceof JsonObject off) {
            c.offsetX = finite(off.get("X"));
            c.offsetZ = finite(off.get("Z"));
        }
        if (!(o.get("Pearl") instanceof JsonObject pearl)) throw new IllegalArgumentException("Pearl");
        c.pearl = vec(pearl, "Position");
        c.motion = vec(pearl, "Motion");
        c.redGroups = ints(o, "RedTNTConfiguration");
        c.blueGroups = ints(o, "BlueTNTConfiguration");
        extras(o, c);
        return c;
    }

    /** One cannon from the snake_case fields of PCRS's calculator (CannonConfig). */
    private static Cannon snake(JsonObject o) {
        var c = new Cannon();
        c.name = "PCRS";
        Double max = number(o, "max_tnt", "max_tnt");
        if (max != null) c.maxTnt = integer(max);
        int red = parseDirection(o.get("default_red_tnt_position"));
        if (corner(red)) c.red = red;
        c.northWest = vec(o, "north_west_tnt");
        c.northEast = vec(o, "north_east_tnt");
        c.southWest = vec(o, "south_west_tnt");
        c.southEast = vec(o, "south_east_tnt");
        Double px = number(o, "pearl_x_position", "pearl_x_position"), py = number(o, "pearl_y_position", "pearl_y_position"),
                pz = number(o, "pearl_z_position", "pearl_z_position");
        if (py == null) throw new IllegalArgumentException("pearl_y_position");
        c.pearl = new Vec(px == null ? 0 : px, py, pz == null ? 0 : pz);
        Double mx = number(o, "pearl_x_motion", "pearl_x_motion"), my = number(o, "pearl_y_motion", "pearl_y_motion"),
                mz = number(o, "pearl_z_motion", "pearl_z_motion");
        c.motion = new Vec(mx == null ? 0 : mx, my == null ? 0 : my, mz == null ? 0 : mz);
        extras(o, c);
        return c;
    }

    /**
     * The PCRS additions and this calculator's cannon Y on a cannon object, under either spelling: the mode, the
     * vertical TNT and its limit, and the bit template. An Accumulation (stacking) cannon is read as a standard one;
     * this calculator does not model stacking.
     */
    private static void extras(JsonObject o, Cannon c) {
        String mode = text(o, "Mode", "mode");
        c.vector = "Vector3D".equalsIgnoreCase(mode);
        if (o.has("VerticalTNT") || o.has("vertical_tnt")) c.vertical = vec(o, o.has("VerticalTNT") ? "VerticalTNT" : "vertical_tnt");
        Double maxVertical = number(o, "MaxVerticalTNT", "max_vertical_tnt");
        if (maxVertical != null) c.maxVertical = integer(maxVertical);
        Double y = number(o, "CannonY", "CannonY");
        if (y != null) c.cannonY = integer(Math.floor(y));
        var values = ints(o, "RedValues");
        Double count = number(o, "SideMode", "SideMode");
        if (count != null && count >= 0 && count < values.size()) values = new ArrayList<>(values.subList(0, integer(count)));
        c.bitValues = values;
        c.bitMasks = new int[4];
        if (o.get("DirectionMasks") instanceof JsonObject masks) {
            for (int i = 0; i < 4; i++) {
                int d = parseDirection(masks.get(PearlBits.CODES[i]));
                if (side(d)) c.bitMasks[i] = d;
            }
        }
        c.bitSwapped = o.has("IsRedArrowCenter") && !o.get("IsRedArrowCenter").isJsonNull() && o.get("IsRedArrowCenter").getAsBoolean();
    }

    /**
     * Reads a settings file: the original's version 2.71 (a list of cannons), its single cannon files (2.7 and
     * before, read as "Default"), a PCRS file (the single cannon layout without a version, read as "PCRS"), or the
     * snake_case fields of PCRS's calculator, at the top or under "config" (with its bit template under
     * "bitTemplate"). Throws IllegalArgumentException (or Gson's exceptions) for anything else.
     */
    static Collection read(String json) {
        JsonElement parsed = JsonParser.parseString(json);
        if (!(parsed instanceof JsonObject root)) throw new IllegalArgumentException("not an object");
        var cannons = new ArrayList<Cannon>();
        String selected = null;
        String version = root.has("Version") && !root.get("Version").isJsonNull() ? root.get("Version").getAsString() : null;
        JsonObject snake = root.has("north_west_tnt") ? root
                : root.get("config") instanceof JsonObject inner && inner.has("north_west_tnt") ? inner : null;
        if (root.has("CannonSettings")) {
            if (!(root.get("CannonSettings") instanceof JsonArray list) || list.isEmpty()) throw new IllegalArgumentException("CannonSettings");
            for (var e : list) {
                if (!(e instanceof JsonObject o)) throw new IllegalArgumentException("CannonSettings");
                cannons.add(cannon(o, "CannonName", "DefaultRedDirection"));
            }
            if (root.has("SelectedCannon") && !root.get("SelectedCannon").isJsonNull()) selected = root.get("SelectedCannon").getAsString();
        } else if (root.has("NorthWestTNT")) {
            var c = cannon(root, "CannonName", "DefaultRedTNTDirection");
            c.name = version != null ? "Default" : "PCRS";
            cannons.add(c);
        } else if (snake != null) {
            var c = snake(snake);
            // The bit template of PCRS's saved state sits beside the settings, in its PascalCase fields.
            if (root.get("bitTemplate") instanceof JsonObject bits) {
                var b = new Cannon();
                extras(bits, b);
                c.bitValues = b.bitValues; c.bitMasks = b.bitMasks; c.bitSwapped = b.bitSwapped;
            }
            cannons.add(c);
        } else {
            throw new IllegalArgumentException("CannonSettings");
        }
        double tx = 0, tz = 0, ty = Double.NaN;
        if (root.get("Destination") instanceof JsonObject d) {
            tx = finite(d.get("X"));
            tz = finite(d.get("Z"));
        }
        if (root.has("DestinationY") && !root.get("DestinationY").isJsonNull()) ty = finite(root.get("DestinationY"));
        int weight = root.has("TNTWeight") ? integer(finite(root.get("TNTWeight"))) : 0;
        boolean intercept = root.has("PlaneIntercept") && root.get("PlaneIntercept").getAsBoolean();
        return new Collection(cannons, selected, tx, ty, tz, weight, intercept);
    }

    private static JsonObject vec(Vec v, boolean withY) {
        var o = new JsonObject();
        o.addProperty("X", v.x());
        if (withY) o.addProperty("Y", v.y());
        o.addProperty("Z", v.z());
        return o;
    }

    /** The PCRS fields of a cannon: mode, vertical TNT and its limit, bit template. */
    private static void writeExtras(JsonObject o, Cannon c, Vec shift) {
        o.addProperty("Mode", c.vector ? "Vector3D" : "Standard");
        o.add("VerticalTNT", vec(c.vertical.minus(shift), true));
        o.addProperty("MaxVerticalTNT", c.maxVertical);
        o.addProperty("SideMode", c.bitValues.size());
        var values = new JsonArray();
        c.bitValues.forEach(values::add);
        o.add("RedValues", values);
        var masks = new JsonObject();
        for (int i = 0; i < 4; i++) if (c.bitMasks[i] != 0) masks.addProperty(PearlBits.CODES[i], directionName(c.bitMasks[i]));
        o.add("DirectionMasks", masks);
        o.addProperty("IsRedArrowCenter", c.bitSwapped);
    }

    /**
     * Writes cannons as a version 2.71 settings file, which the original opens as well (it ignores the added fields:
     * the PCRS ones, CannonY, DestinationY and PlaneIntercept). targetY NaN writes no DestinationY.
     */
    static String write(List<Cannon> cannons, String selected, double targetX, double targetY, double targetZ, int weight, boolean intercept) {
        var root = new JsonObject();
        root.addProperty("Version", "2.71");
        root.addProperty("RedTNT", 0);
        root.addProperty("BlueTNT", 0);
        root.addProperty("TNTWeight", weight);
        root.addProperty("SelectedCannon", selected == null ? "" : selected);
        root.addProperty("Direction", "North");
        root.add("Destination", vec(new Vec(targetX, 0, targetZ), false));
        if (Double.isFinite(targetY)) root.addProperty("DestinationY", targetY);
        root.addProperty("PlaneIntercept", intercept);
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
            if (c.cannonY != null) o.addProperty("CannonY", c.cannonY);
            writeExtras(o, c, new Vec(0, 0, 0));
            list.add(o);
        }
        root.add("CannonSettings", list);
        return new GsonBuilder().setPrettyPrinting().create().toJson(root);
    }

    /**
     * Writes one cannon as a PCRS file (the single cannon layout with its fields). PCRS has no pearl offset, so the
     * offset moves into the pearl and the TNT spots move against it: the same cannon, pushes unchanged.
     */
    static String writePcrs(Cannon c) {
        // PCRS has no CannonY. Move every TNT with the pearl to preserve relative explosion geometry.
        Vec shift = new Vec(c.offsetInside() ? c.offsetX : 0, -(double) c.shift(), c.offsetInside() ? c.offsetZ : 0);
        var o = new JsonObject();
        o.add("NorthEastTNT", vec(c.northEast.minus(shift), true));
        o.add("NorthWestTNT", vec(c.northWest.minus(shift), true));
        o.add("SouthEastTNT", vec(c.southEast.minus(shift), true));
        o.add("SouthWestTNT", vec(c.southWest.minus(shift), true));
        var pearl = new JsonObject();
        pearl.add("Position", vec(PearlSolver.start(c), true));
        pearl.add("Motion", vec(c.motion, true));
        o.add("Pearl", pearl);
        o.addProperty("MaxTNT", c.maxTnt);
        o.addProperty("DefaultRedTNTDirection", directionName(c.red));
        o.addProperty("DefaultBlueTNTDirection", directionName(c.blue()));
        writeExtras(o, c, shift);
        return new GsonBuilder().setPrettyPrinting().create().toJson(o);
    }

    // ---- pasted coordinates -----------------------------------------------------------------------------------

    private static final java.util.regex.Pattern NUMBER = java.util.regex.Pattern.compile("[-+]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][-+]?\\d+)?");

    /**
     * The x, y and z of pasted text: what F3+C copies ("/execute in minecraft:overworld run tp @s x y z yaw pitch"),
     * or any text whose first three numbers are the coordinates. Null when fewer than three numbers are found.
     */
    static double[] coordinates(String text) {
        if (text == null) return null;
        String s = text;
        int at = s.indexOf("tp @s");
        if (at >= 0) s = s.substring(at + "tp @s".length());
        var m = NUMBER.matcher(s);
        double[] out = new double[3];
        for (int i = 0; i < 3; i++) {
            if (!m.find()) return null;
            out[i] = Double.parseDouble(m.group());
            if (!Double.isFinite(out[i])) return null;
        }
        return out;
    }
}
