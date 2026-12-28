package tw.yuyue.origo.visual;

import net.minecraft.block.*;
import tw.yuyue.origo.analysis.SignalAnalysis;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.BlockView;

/**
 * Client-visible values. -2 omits a reading, -1 means the server owns the missing data.
 * Public for the block data editor's read-only readings (delay, pistonStages, receives, received); the rest serves
 * this package's overlays, signal path, scope and block highlight.
 * Depends on: SignalAnalysis (levels), the mc.timing.* lang keys (timing text). Client thread only.
 */
public final class Readings {
    private static final Direction[] SIDES = Direction.values();

    private Readings() {}

    private static String time(int ticks, String units) {
        String rt = (ticks % 2 == 0 ? Integer.toString(ticks / 2) : ticks / 2 + ".5") + "RT";
        return switch (units) {
            case "gt" -> ticks + "GT";
            case "rt" -> rt;
            default -> ticks + "GT/" + rt;
        };
    }

    private static String phase(String key, int ticks, String units) {
        return I18n.translate("mc.timing." + key) + " " + time(ticks, units);
    }

    // An uninterrupted piston advances twice by 0.5, then finalizes on its third block entity tick.
    // The triggering block event may share the first tick. This is not elapsed input latency.
    static String pistonTime(boolean extending, String units) {
        return phase(extending ? "extend" : "retract", 3, units);
    }

    public static String pistonStages(String units) {
        return phase("move", 2, units) + " + " + phase("finish", 1, units);
    }

    // Nominal timings only. In particular, a pulse, a polling interval and a delay are different.
    /** Units are "gt", "rt" or anything else for both; blank for a block without a timing. */
    public static String delay(BlockState state, String units) {
        Block b = state.getBlock();
        if (b instanceof RepeaterBlock) return time(state.get(RepeaterBlock.DELAY) * 2, units);
        if (b instanceof ComparatorBlock || b instanceof RedstoneTorchBlock) return time(2, units);
        if (b instanceof ObserverBlock) return phase("delay", 2, units) + " " + phase("pulse", 2, units);
        if (b instanceof PistonBlock) return pistonTime(!state.get(PistonBlock.EXTENDED), units);
        if (b == Blocks.MOVING_PISTON) return phase("action", 3, units);
        if (b == Blocks.REDSTONE_LAMP) return phase("on", 0, units) + " " + phase("off", 4, units);
        if (b instanceof DispenserBlock || b == Blocks.CRAFTER) return time(4, units);
        if (b == Blocks.HOPPER) return phase("lock", 0, units) + " " + phase("cooldown", 8, units);
        if (b == Blocks.TNT) return phase("ignite", 0, units) + " " + phase("fuse", 80, units);
        if (b == Blocks.NOTE_BLOCK || b == Blocks.BELL)
            return phase("trigger", 0, units) + " " + I18n.translate("mc.timing.event");
        // The sensor's getCooldownTime() actually schedules the end of its active pulse.
        if (b instanceof SculkSensorBlock sensor)
            return phase("pulse", sensor.getCooldownTime(), units) + " " + phase("cooldown", 10, units);
        if (b instanceof ButtonBlock) return phase("pulse", state.isIn(BlockTags.WOODEN_BUTTONS) ? 30 : 20, units);
        if (b == Blocks.LIGHTNING_ROD) return phase("pulse", 8, units);
        if (b == Blocks.LECTERN) return phase("pulse", 2, units);
        if (b == Blocks.TARGET) return phase("projectile", 20, units) + " " + phase("other", 8, units);
        if (b instanceof WeightedPressurePlateBlock || b == Blocks.TRIPWIRE_HOOK || b == Blocks.TRIPWIRE)
            return phase("check", 10, units);
        if (b instanceof PressurePlateBlock || b == Blocks.DETECTOR_RAIL || b == Blocks.DAYLIGHT_DETECTOR)
            return phase("check", 20, units);
        if (b == Blocks.JUKEBOX) return I18n.translate("mc.timing.song") + " + " + time(20, units);
        if (b instanceof AbstractRailBlock || b == Blocks.REDSTONE_WIRE || b == Blocks.LEVER || b == Blocks.REDSTONE_BLOCK
                || b == Blocks.TRAPPED_CHEST || inferred(state)) return time(0, units);
        return "";
    }

    /** Consumers have no signal output. Show their estimated incoming power separately. */
    static boolean inferred(BlockState state) {
        Block b = state.getBlock();
        return b instanceof PistonBlock || b instanceof DispenserBlock || b instanceof BulbBlock
                || b instanceof DoorBlock || b instanceof TrapdoorBlock || b instanceof FenceGateBlock
                || b instanceof PoweredRailBlock || b == Blocks.REDSTONE_LAMP || b == Blocks.NOTE_BLOCK
                || b == Blocks.HOPPER || b == Blocks.CRAFTER || b == Blocks.TNT || b == Blocks.BELL;
    }

    /** Whether received() reads this block: a mechanism, or a solid block that a neighbor can power. */
    public static boolean receives(BlockView world, BlockPos pos, BlockState state) {
        return inferred(state) || state.isSolidBlock(world, pos);
    }

    /**
     * A solid block can receive more from dust than it can pass back to dust. Keep those maxima separate.
     * A mechanism only uses level. A negative maximum means a missing input could still change it.
     */
    public record Received(int level, int strongLevel, boolean device) {
        /** Show a second number only when a single strong or weak label would be misleading. */
        public boolean split() {
            return !device && level > 0 && strongLevel != 0 && strongLevel != level;
        }
    }

    /** A known 15 settles this maximum even when another neighbor is unavailable. */
    static int peak(int a, int b) {
        if (a == 15 || b == 15) return 15;
        return a < 0 || b < 0 ? -1 : Math.max(a, b);
    }

    /**
     * Read direct neighbors only. A mechanism takes emitted power (excluding a piston's front).
     * For a conductor, dust contributes to the total but cannot feed other dust through this block.
     * An unloaded neighbor may be a non-dust source, so its strong contribution is unknown too.
     */
    public static Received received(ClientWorld world, BlockPos pos, BlockState state) {
        boolean piston = state.getBlock() instanceof PistonBlock, device = inferred(state);
        int level = 0, strongLevel = 0;
        for (Direction side : SIDES) {
            if (piston && side == state.get(PistonBlock.FACING)) continue;
            var source = pos.offset(side);
            int value = device ? emitted(world, source, side) : strong(world, source, side);
            level = peak(level, value);
            if (!device && (value < 0 || value > 0 && !world.getBlockState(source).isOf(Blocks.REDSTONE_WIRE)))
                strongLevel = peak(strongLevel, value);
            // A dust input of 15 does not settle the strong level. Keep checking the other neighbors.
            if (device ? level == 15 : strongLevel == 15) break;
        }
        return new Received(level, strongLevel, device);
    }

    static int signal(ClientWorld world, BlockPos pos, BlockState state) {
        if (inferred(state)) return input(world, pos);
        if (!state.emitsRedstonePower()) return -2;
        if (state.contains(Properties.POWER)) return state.get(Properties.POWER);
        if (state.isOf(Blocks.COMPARATOR)) return SignalAnalysis.comparator(world, pos).output();
        if (state.isOf(Blocks.TRAPPED_CHEST) || state.isOf(Blocks.JUKEBOX))
            return SignalAnalysis.weak(world, pos, Direction.UP);
        int output = 0;
        for (Direction dir : SIDES) {
            output = Math.max(output, state.getWeakRedstonePower(world, pos, dir));
            if (output == 15) break;
        }
        return output;
    }

    static int analog(ClientWorld world, BlockPos pos, BlockState state) {
        return SignalAnalysis.analog(world, pos, state);
    }

    static int max(int a, int b) {
        return SignalAnalysis.max(a, b);
    }

    static int weak(ClientWorld world, BlockPos source, Direction dir) {
        return SignalAnalysis.weak(world, source, dir);
    }

    static int strong(ClientWorld world, BlockPos source, Direction dir) {
        return SignalAnalysis.strong(world, source, dir);
    }

    static int emitted(ClientWorld world, BlockPos source, Direction dir) {
        return SignalAnalysis.emitted(world, source, dir);
    }

    static int input(ClientWorld world, BlockPos pos) {
        return SignalAnalysis.input(world, pos);
    }
}
