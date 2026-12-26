package tw.yuyue.modularcircuit.analysis;

import java.util.*;

/**
 * Block-update reach of the vanilla 1.20.4 redstone components, as pure rules over offsets from the component
 * (the origin), so they are unit-testable without Minecraft. Three kinds of cells:
 * NC, positions that receive a neighbor-changed update (Block.neighborUpdate, the "block update");
 * PP, positions that receive a shape update (getStateForNeighborUpdate, also called post-placement);
 * IN, positions the component reads its power or trigger from (quasi-connectivity included).
 *
 * The generic part comes from World.setBlockState(pos, state, flags): with NOTIFY_NEIGHBORS (1) it calls
 * ServerWorld.updateNeighbors, that is NeighborUpdater.updateNeighbors, an NC to the six neighbors, and
 * World.updateComparators when the new state has a comparator output; without FORCE_STATE (16) it calls the
 * old state's prepare, the new state's updateNeighbors (a PP to the six neighbors) and the new state's prepare,
 * whatever NOTIFY_LISTENERS (2) says. Each rule below cites the component code that adds to that.
 * On the server, WorldChunk.setBlockState also runs onStateReplaced and onBlockAdded for every state change, so
 * those hooks count even when only a property changed.
 *
 * World-dependent parts (wire diagonals, a comparator reading through a block, the comparators that
 * World.updateComparators reaches) ask a Probe; the caller finds longer structures itself (tripwire partners,
 * rail chains, blocks a piston moves) and passes the result in. Update order and repeated updates of the same
 * position are not modeled, only which positions are reached.
 * Depends on: java.util only. Used by: visual.UpdateRangeView.
 */
public final class UpdateRanges {
    private UpdateRanges() {}

    /** Cell kinds, combinable as bits. */
    public static final int NC = 1, PP = 2, IN = 4;

    /** The six directions in vanilla Direction order (DOWN, UP, NORTH, SOUTH, WEST, EAST), so ordinal() matches. */
    public enum Side {
        DOWN(0, -1, 0), UP(0, 1, 0), NORTH(0, 0, -1), SOUTH(0, 0, 1), WEST(-1, 0, 0), EAST(1, 0, 0);
        public final int x, y, z;
        Side(int x, int y, int z) { this.x = x; this.y = y; this.z = z; }
        public Side opposite() { return values()[ordinal() ^ 1]; }
        /** Direction.rotateYClockwise seen from above: north, east, south, west. Horizontal sides only. */
        public Side clockwise() {
            return switch (this) {
                case NORTH -> EAST;
                case EAST -> SOUTH;
                case SOUTH -> WEST;
                case WEST -> NORTH;
                default -> throw new IllegalStateException("vertical " + this);
            };
        }
        public Side counterClockwise() { return clockwise().opposite(); }
        public boolean horizontal() { return y == 0; }
    }

    /** What a rule may ask about the blocks around the component, by offset from it. */
    public interface Probe {
        /** The block there is redstone wire. */
        boolean wire(int x, int y, int z);
        /** BlockState.isSolidBlock there: a full conductor. */
        boolean solid(int x, int y, int z);
        /** The block there is a comparator. */
        boolean comparator(int x, int y, int z);
        /** BlockState.hasComparatorOutput there. */
        boolean measurable(int x, int y, int z);
    }

    /** Cells by kind, keyed by packed offset, in insertion order. Not thread-safe; build, then read. */
    public static final class Pattern {
        private final Map<Long, Integer> cells = new LinkedHashMap<>();
        private boolean notifies, comparators;

        public Pattern add(int kind, int x, int y, int z) {
            cells.merge(key(x, y, z), kind, (a, b) -> a | b);
            return this;
        }

        /** NeighborUpdater.updateNeighbors: the six neighbors of (x,y,z), skipping one side (null for none). */
        public Pattern around(int kind, int x, int y, int z, Side except) {
            for (Side s : Side.values()) if (s != except) add(kind, x + s.x, y + s.y, z + s.z);
            return this;
        }

        public Pattern around(int kind, int x, int y, int z) { return around(kind, x, y, z, null); }

        public Pattern around(int kind, Side at) { return around(kind, at.x, at.y, at.z, null); }

        /** The state change itself notifies neighbors, so vanilla also updates comparators if the state measures. */
        Pattern notifying() { notifies = true; return this; }

        /** The component calls World.updateComparators itself on this change. */
        Pattern measured() { comparators = true; return this; }

        /** Whether the component's own setBlockState carries NOTIFY_NEIGHBORS. */
        public boolean notifies() { return notifies; }

        /** Whether the component calls World.updateComparators regardless of its comparator output. */
        public boolean comparators() { return comparators; }

        public int kinds(int x, int y, int z) { return cells.getOrDefault(key(x, y, z), 0); }

        public int count(int kind) {
            int n = 0;
            for (int k : cells.values()) if ((k & kind) != 0) n++;
            return n;
        }

        /** Packed offset to kind bits; read-only view. */
        public Map<Long, Integer> cells() { return Collections.unmodifiableMap(cells); }

        /** Inclusive bounds of the cells of one kind as {minX, minY, minZ, maxX, maxY, maxZ}, or null when none. */
        public int[] bounds(int kind) {
            int[] b = null;
            for (var e : cells.entrySet()) {
                if ((e.getValue() & kind) == 0) continue;
                long k = e.getKey();
                int x = x(k), y = y(k), z = z(k);
                if (b == null) b = new int[] {x, y, z, x, y, z};
                else {
                    b[0] = Math.min(b[0], x); b[1] = Math.min(b[1], y); b[2] = Math.min(b[2], z);
                    b[3] = Math.max(b[3], x); b[4] = Math.max(b[4], y); b[5] = Math.max(b[5], z);
                }
            }
            return b;
        }

        /** Largest coordinate distance of any cell from the origin. */
        public int reach() {
            int r = 0;
            for (long k : cells.keySet()) r = Math.max(r, Math.max(Math.abs(x(k)), Math.max(Math.abs(y(k)), Math.abs(z(k)))));
            return r;
        }
    }

    // 21 bits per axis, two's complement: far beyond any reach used here.
    public static long key(int x, int y, int z) {
        return ((long) x & 0x1FFFFF) << 42 | ((long) y & 0x1FFFFF) << 21 | (long) z & 0x1FFFFF;
    }
    public static int x(long key) { return (int) (key << 1 >> 43); }
    public static int y(long key) { return (int) (key << 22 >> 43); }
    public static int z(long key) { return (int) (key << 43 >> 43); }

    // ---- sources and gates -------------------------------------------------------------------------

    /**
     * Redstone wire changing power: RedstoneWireBlock.update sets the power with flags 2 (PP to the six neighbors,
     * plus prepare's diagonal PP) and then calls updateNeighborsAlways on itself and each of its six neighbors,
     * which reaches every position within Manhattan distance 2, itself included.
     * prepare: for each side with a connection other than NONE whose side block is not wire, the wire one block
     * below or above that side block gets a PP.
     * Inputs (getReceivedRedstonePower): the six neighbors, plus a wire diagonally above when the side block is
     * solid and the block above is not, or diagonally below when the side block is not solid.
     * connected: bit (1 << Side.ordinal()) for each horizontal side whose connection is not NONE.
     */
    public static Pattern wire(int connected, Probe probe) {
        var p = new Pattern();
        p.around(PP, 0, 0, 0);
        p.add(NC, 0, 0, 0).around(NC, 0, 0, 0);
        for (Side s : Side.values()) p.around(NC, s);
        p.around(IN, 0, 0, 0);
        boolean coveredAbove = probe.solid(0, 1, 0);
        for (Side s : Side.values()) {
            if (!s.horizontal()) continue;
            boolean sideWire = probe.wire(s.x, 0, s.z), sideSolid = probe.solid(s.x, 0, s.z);
            if ((connected & 1 << s.ordinal()) != 0 && !sideWire) {
                if (probe.wire(s.x, -1, s.z)) p.add(PP, s.x, -1, s.z);
                if (probe.wire(s.x, 1, s.z)) p.add(PP, s.x, 1, s.z);
            }
            if (sideSolid && !coveredAbove) { if (probe.wire(s.x, 1, s.z)) p.add(IN, s.x, 1, s.z); }
            else if (!sideSolid && probe.wire(s.x, -1, s.z)) p.add(IN, s.x, -1, s.z);
        }
        return p;
    }

    /**
     * Redstone torch toggling (RedstoneTorchBlock.scheduledTick, flags 3): NC and PP to the six neighbors, and
     * onStateReplaced plus onBlockAdded call updateNeighborsAlways on all six neighbors, so the NC reach is every
     * position within Manhattan distance 2. Input: shouldUnpower reads the block it stands on, or for
     * WallRedstoneTorchBlock the block it hangs on. attached: side toward that block.
     */
    public static Pattern torch(Side attached) {
        var p = new Pattern().notifying();
        p.around(PP, 0, 0, 0).around(NC, 0, 0, 0);
        for (Side s : Side.values()) p.around(NC, s);
        return p.add(IN, attached.x, attached.y, attached.z);
    }

    /**
     * Repeater toggling: AbstractRedstoneGateBlock.scheduledTick sets POWERED with flags 2 (PP to the six
     * neighbors) and onBlockAdded runs updateTarget: an NC to the output block and to its neighbors except the
     * repeater. facing: the FACING property, which points at the input. Inputs: the rear block (getPower) and
     * both sides, where only gates lock it (getSideInputFromGatesOnly).
     */
    public static Pattern repeater(Side facing) {
        var p = gate(facing);
        Side left = facing.counterClockwise(), right = facing.clockwise();
        return p.add(IN, left.x, left.y, left.z).add(IN, right.x, right.y, right.z);
    }

    /**
     * Comparator output change: ComparatorBlock.update sets POWERED with flags 2 when it flips (PP to the six
     * neighbors, plus onBlockAdded's updateTarget) and always calls updateTarget, an NC to the output block and its
     * neighbors except the comparator. A change of strength alone sends no PP. Inputs: the rear block; through a
     * solid rear block without comparator output, the block behind it (containers, item frames); both sides.
     */
    public static Pattern comparator(Side facing, Probe probe) {
        var p = gate(facing);
        if (!probe.measurable(facing.x, facing.y, facing.z) && probe.solid(facing.x, facing.y, facing.z))
            p.add(IN, 2 * facing.x, 2 * facing.y, 2 * facing.z);
        Side left = facing.counterClockwise(), right = facing.clockwise();
        return p.add(IN, left.x, left.y, left.z).add(IN, right.x, right.y, right.z);
    }

    // Shared by both gates: output in front (opposite FACING), rear input behind.
    private static Pattern gate(Side facing) {
        var p = new Pattern();
        p.around(PP, 0, 0, 0);
        Side out = facing.opposite();
        p.add(NC, out.x, out.y, out.z).around(NC, out.x, out.y, out.z, facing);
        return p.add(IN, facing.x, facing.y, facing.z);
    }

    /**
     * Observer pulse: ObserverBlock.scheduledTick sets POWERED with flags 2 (PP to the six neighbors) and
     * updateNeighbors sends an NC to the block behind and to its neighbors except the observer.
     * Input: the watched block in front, whose shape updates schedule the pulse (getStateForNeighborUpdate).
     */
    public static Pattern observer(Side facing) {
        var p = new Pattern();
        p.around(PP, 0, 0, 0);
        Side out = facing.opposite();
        p.add(NC, out.x, out.y, out.z).around(NC, out.x, out.y, out.z, facing);
        return p.add(IN, facing.x, facing.y, facing.z);
    }

    /**
     * Lever and button toggling (LeverBlock.togglePower, ButtonBlock.powerOn and its release): setBlockState flags 3
     * (NC and PP to the six neighbors) and updateNeighbors: updateNeighborsAlways on itself and on the block it is
     * attached to. attached: side toward that block (the opposite of WallMountedBlock.getDirection).
     */
    public static Pattern attachedSwitch(Side attached) {
        var p = new Pattern().notifying();
        p.around(PP, 0, 0, 0).around(NC, 0, 0, 0);
        return p.around(NC, attached);
    }

    /**
     * Pressure plates (AbstractPressurePlateBlock.updatePlateState): the output is set with flags 2 (PP to the six
     * neighbors), then updateNeighbors calls updateNeighborsAlways on the plate and on the block below.
     */
    public static Pattern pressurePlate() {
        var p = new Pattern();
        p.around(PP, 0, 0, 0).around(NC, 0, 0, 0);
        return p.around(NC, Side.DOWN);
    }

    /**
     * Tripwire hook changing power (TripwireHookBlock.update from its scheduled tick or the wire, axis updates on):
     * the hook is set with flags 3 and updateNeighborsOnAxis calls updateNeighborsAlways on the hook and on the
     * block behind it; the partner hook partner blocks along facing gets the same. Inputs: the tripwire blocks
     * between the hooks, whose POWERED and DISARMED states it reads. partner: distance to the hook facing back,
     * found within 41 blocks, or 0 for none. wires: distances along facing that hold tripwire.
     */
    public static Pattern tripwireHook(Side facing, int partner, int[] wires) {
        var p = new Pattern().notifying();
        hook(p, 0, 0, 0, facing, partner);
        if (partner > 0) for (int k : wires) if (k > 0 && k < partner) p.add(IN, facing.x * k, facing.y * k, facing.z * k);
        return p;
    }

    /** A hook at (x,y,z) facing facing with an optional partner; the hook half of tripwireHook and tripwire. */
    private static void hook(Pattern p, int x, int y, int z, Side facing, int partner) {
        Side back = facing.opposite();
        p.around(PP, x, y, z).around(NC, x, y, z).around(NC, x + back.x, y + back.y, z + back.z);
        if (partner <= 0) return;
        int px = x + facing.x * partner, py = y + facing.y * partner, pz = z + facing.z * partner;
        p.around(PP, px, py, pz).around(NC, px, py, pz).around(NC, px + facing.x, py + facing.y, pz + facing.z);
    }

    /** A tripwire hook found by TripwireBlock.update: offset, facing and its partner distance (0 for none). */
    public record Hook(int x, int y, int z, Side facing, int partner) {}

    /**
     * Tripwire changing POWERED (TripwireBlock.updatePowered): set with flags 3, then TripwireBlock.update searches
     * south and west through tripwire for a hook facing back and runs TripwireHookBlock.update on it, which also
     * sets its partner. hooks: the hooks found that way.
     */
    public static Pattern tripwire(List<Hook> hooks) {
        var p = new Pattern().notifying();
        p.around(PP, 0, 0, 0).around(NC, 0, 0, 0);
        for (var h : hooks) hook(p, h.x, h.y, h.z, h.facing, h.partner);
        return p;
    }

    /**
     * Daylight detector, target block, redstone block (placed, removed or moved), note block, bell, TNT (primed and
     * removed): plain setBlockState flags 3 (NC and PP to the six neighbors). reads: the
     * block checks World.isReceivingRedstonePower at itself, an input from all six neighbors.
     */
    public static Pattern plain(boolean reads) {
        var p = new Pattern().notifying();
        p.around(PP, 0, 0, 0).around(NC, 0, 0, 0);
        if (reads) p.around(IN, 0, 0, 0);
        return p;
    }

    /**
     * Receivers that change with flags 2 only (redstone lamp, hopper, trapdoor, fence gate, big dripleaf): a PP to the
     * six neighbors and no NC. Input: World.isReceivingRedstonePower at itself.
     */
    public static Pattern quiet() {
        var p = new Pattern();
        return p.around(PP, 0, 0, 0).around(IN, 0, 0, 0);
    }

    /**
     * Doors (DoorBlock.neighborUpdate): the half is set with flags 2 and the other half follows through its
     * getStateForNeighborUpdate (Block.replace with flags 2), so a PP around both halves and no NC.
     * Inputs: World.isReceivingRedstonePower at both halves. other: side toward the other half (UP for the lower).
     */
    public static Pattern door(Side other) {
        var p = new Pattern();
        p.around(PP, 0, 0, 0).around(PP, other).around(IN, 0, 0, 0).around(IN, other);
        return dropSelf(p, other);
    }

    /**
     * Dispenser and dropper (DispenserBlock.neighborUpdate): TRIGGERED set with flags 2, a PP to the six neighbors.
     * Inputs: isReceivingRedstonePower at itself and at the block above (quasi-connectivity).
     */
    public static Pattern dispenser() {
        var p = new Pattern();
        p.around(PP, 0, 0, 0).around(IN, 0, 0, 0).around(IN, 0, 1, 0, Side.DOWN);
        return p;
    }

    /**
     * Lectern page pulse (LecternBlock.setPowered): flags 3 and updateNeighborsAlways on the block below; it has a
     * comparator output, so World.setBlockState also updates comparators.
     */
    public static Pattern lectern() {
        return plain(false).around(NC, Side.DOWN);
    }

    /**
     * Trapped chest opened or closed: TrappedChestBlockEntity.onViewerCountUpdate calls updateNeighborsAlways on the
     * chest and the block below; no block state changes, so no PP. A double chest updates both halves.
     * other: side toward the other half, or null for a single chest.
     */
    public static Pattern trappedChest(Side other) {
        var p = new Pattern();
        p.around(NC, 0, 0, 0).around(NC, Side.DOWN);
        if (other != null) p.around(NC, other).around(NC, other.x, other.y - 1, other.z);
        return p;
    }

    /**
     * Sculk sensors (SculkSensorBlock.setActive and setCooldown): flags 3 and updateNeighbors, which calls
     * updateNeighborsAlways on the sensor and the block below. input: for the calibrated sensor the side whose
     * signal selects the frequency (CalibratedSculkSensorBlockEntity reads the opposite of FACING), else null.
     */
    public static Pattern sculkSensor(Side input) {
        var p = plain(false).around(NC, Side.DOWN);
        if (input != null) p.add(IN, input.x, input.y, input.z);
        return p;
    }

    /**
     * Lightning rod (LightningRodBlock.setPowered and its scheduled reset): flags 3 and updateNeighborsAlways on the
     * block it is attached to, the opposite of FACING.
     */
    public static Pattern lightningRod(Side facing) {
        return plain(false).around(NC, facing.opposite());
    }

    /**
     * Jukebox: JukeboxBlockEntity calls updateNeighborsAlways when a disc starts or stops playing, inserting or
     * removing a disc sets HAS_RECORD with flags 2 (PP to the six neighbors), and its markDirty updates comparators.
     */
    public static Pattern jukebox() {
        var p = new Pattern().measured();
        return p.around(PP, 0, 0, 0).around(NC, 0, 0, 0);
    }

    /**
     * Command block: CommandBlock.neighborUpdate reads isReceivingRedstonePower; the block state does not change, and
     * a run ends with World.updateComparators.
     */
    public static Pattern commandBlock() {
        return new Pattern().measured().around(IN, 0, 0, 0);
    }

    // ---- rails ---------------------------------------------------------------------------------------

    /**
     * RailPlacementHelper.computeNeighbors: the two positions a rail shape points at, by RailShape.asString().
     * The constructor does not filter them, so DetectorRailBlock.updateNearbyRails updates both even without rails.
     */
    public static int[][] railEnds(String shape) {
        return switch (shape) {
            case "north_south" -> new int[][] {{0, 0, -1}, {0, 0, 1}};
            case "east_west" -> new int[][] {{-1, 0, 0}, {1, 0, 0}};
            case "ascending_east" -> new int[][] {{-1, 0, 0}, {1, 1, 0}};
            case "ascending_west" -> new int[][] {{-1, 1, 0}, {1, 0, 0}};
            case "ascending_north" -> new int[][] {{0, 1, -1}, {0, 0, 1}};
            case "ascending_south" -> new int[][] {{0, 0, -1}, {0, 1, 1}};
            case "south_east" -> new int[][] {{1, 0, 0}, {0, 0, 1}};
            case "south_west" -> new int[][] {{-1, 0, 0}, {0, 0, 1}};
            case "north_west" -> new int[][] {{-1, 0, 0}, {0, 0, -1}};
            case "north_east" -> new int[][] {{1, 0, 0}, {0, 0, -1}};
            default -> new int[0][];
        };
    }

    /**
     * Detector rail (DetectorRailBlock.updatePoweredStatus): flags 3, an NC to both rail ends (updateNearbyRails),
     * updateNeighborsAlways on itself and the block below, and World.updateComparators on every check.
     */
    public static Pattern detectorRail(String shape) {
        var p = plain(false).measured().around(NC, Side.DOWN);
        for (int[] e : railEnds(shape)) p.add(NC, e[0], e[1], e[2]);
        return p;
    }

    /**
     * Powered and activator rails (PoweredRailBlock.updateBlockState): flags 3, updateNeighborsAlways on the block
     * below and, for a slope, on the block above, which reaches the next rail of the chain. Inputs: the six
     * neighbors; the caller adds the rails of the chain (isPoweredByOtherRails).
     */
    public static Pattern poweredRail(boolean ascending) {
        var p = plain(true).around(NC, Side.DOWN);
        if (ascending) p.around(NC, Side.UP);
        return p;
    }

    /**
     * Plain rails switch a T-junction when powered (RailBlock.updateBlockState): RailPlacementHelper sets the new
     * shape with flags 3. Input: World.isReceivingRedstonePower at itself.
     */
    public static Pattern rail() { return plain(true); }

    // ---- pistons -------------------------------------------------------------------------------------

    /**
     * Pistons, the next move from the current state (PistonBlock.onSyncedBlockEvent and move, then
     * PistonBlockEntity.tick when the moving blocks arrive). facing: FACING; moved: the blocks that move, at their
     * positions before the move; broken: blocks the move destroys.
     * Extension: the base is set with flags 67 (NC and PP); the head position and every destination get a moving
     * block with flags 68 (PP only); vacated positions are set to air with flags 82 and then updateNeighbors(2)
     * (PP); broken blocks, the original positions of moved blocks and the head position get updateNeighborsAlways
     * (NC).
     * Retraction: the base becomes a moving block with flags 20, then World.updateNeighbors and updateNeighbors(2)
     * (NC and PP). pull: a sticky piston pulls moved toward the base, with the same moving, vacating and NC steps;
     * otherwise the head is removed with flags 3 (NC and PP).
     * Arrival: each moving block becomes its block with flags 67 and an NC to itself.
     * Inputs (shouldExtend): every neighbor but the front, and quasi-connectivity: the block above's neighbors.
     */
    public static Pattern piston(Side facing, boolean extend, boolean pull, List<int[]> moved, List<int[]> broken) {
        var p = new Pattern();
        p.around(IN, 0, 0, 0, facing).around(IN, 0, 1, 0, Side.DOWN);
        p.around(NC, 0, 0, 0).around(PP, 0, 0, 0);
        int fx = facing.x, fy = facing.y, fz = facing.z;
        var arrivals = new ArrayList<int[]>();
        if (extend) {
            arrivals.add(new int[] {fx, fy, fz});
            p.around(PP, fx, fy, fz).around(NC, fx, fy, fz);
        } else {
            arrivals.add(new int[] {0, 0, 0});
            if (!pull) p.around(NC, fx, fy, fz).around(PP, fx, fy, fz);
        }
        if (extend || pull) {
            int dx = extend ? fx : -fx, dy = extend ? fy : -fy, dz = extend ? fz : -fz;
            var from = new HashSet<Long>();
            var to = new HashSet<Long>();
            for (int[] m : moved) {
                from.add(key(m[0], m[1], m[2]));
                int[] d = {m[0] + dx, m[1] + dy, m[2] + dz};
                to.add(key(d[0], d[1], d[2]));
                p.around(NC, m[0], m[1], m[2]).around(PP, d[0], d[1], d[2]);
                arrivals.add(d);
            }
            if (extend) to.add(key(fx, fy, fz));
            for (long k : from) if (!to.contains(k)) p.around(PP, x(k), y(k), z(k));
            for (int[] b : broken) p.around(NC, b[0], b[1], b[2]);
        }
        for (int[] a : arrivals) p.add(NC, a[0], a[1], a[2]).around(NC, a[0], a[1], a[2]).around(PP, a[0], a[1], a[2]);
        return p;
    }

    // ---- comparator updates --------------------------------------------------------------------------

    /**
     * World.updateComparators from the component: in each horizontal direction an NC to a comparator right beside
     * it, or behind a solid block beside it.
     */
    public static void comparatorUpdates(Pattern p, Probe probe) {
        for (Side s : Side.values()) {
            if (!s.horizontal()) continue;
            if (probe.comparator(s.x, 0, s.z)) p.add(NC, s.x, 0, s.z);
            else if (probe.solid(s.x, 0, s.z) && probe.comparator(2 * s.x, 0, 2 * s.z)) p.add(NC, 2 * s.x, 0, 2 * s.z);
        }
    }

    // The component's own position is not an input of itself.
    private static Pattern dropSelf(Pattern p, Side other) {
        removeKind(p, IN, 0, 0, 0);
        removeKind(p, IN, other.x, other.y, other.z);
        return p;
    }

    private static void removeKind(Pattern p, int kind, int x, int y, int z) {
        long k = key(x, y, z);
        Integer v = p.cells.get(k);
        if (v == null) return;
        if ((v & ~kind) == 0) p.cells.remove(k);
        else p.cells.put(k, v & ~kind);
    }
}
