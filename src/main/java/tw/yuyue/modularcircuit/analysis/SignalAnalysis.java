package tw.yuyue.modularcircuit.analysis;

import java.util.*;
import net.minecraft.block.*;
import net.minecraft.block.entity.ComparatorBlockEntity;
import net.minecraft.block.entity.DecoratedPotBlockEntity;
import net.minecraft.block.enums.ChestType;
import net.minecraft.block.enums.SculkSensorPhase;
import net.minecraft.entity.vehicle.AbstractMinecartEntity;
import net.minecraft.entity.vehicle.VehicleInventory;
import net.minecraft.inventory.LootableInventory;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.block.enums.ComparatorMode;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.decoration.ItemFrameEntity;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;

/** Client thread API. Analog levels are nonnegative or -1 for unavailable data. */
public final class SignalAnalysis {
    private SignalAnalysis() {}

    /** Left and right are relative to the output direction. estimated refers to output only. */
    public record ComparatorReading(int rear, int left, int right, int output, boolean estimated, boolean subtract) {}
    private record Sample(BlockState state, int output, int analog) {}
    private static final Direction[] SIDES = Direction.values();
    private static final int LIMIT = 1024;
    private static final Set<BlockPos> requests = new LinkedHashSet<>();
    private static final Set<BlockPos> visiting = new HashSet<>();
    private static final Map<BlockPos, ComparatorReading> cache = new HashMap<>();
    private static Map<BlockPos, Sample> samples = Map.of();
    private static ClientWorld current;
    private static boolean pending;
    private static int age, generation;

    public static void clear() {
        LecternReadings.clear();
        current = null;
        requests.clear();
        visiting.clear();
        cache.clear();
        samples = Map.of();
        pending = false;
        generation++;
    }

    public static void observeUse(ClientWorld world, BlockPos pos) {
        if (world == current) LecternReadings.use(world, pos);
    }

    public static boolean estimatedLectern(ClientWorld world, BlockPos pos) {
        return world == current && MinecraftClient.getInstance().getServer() == null
                && world.getBlockState(pos).isOf(Blocks.LECTERN)
                && world.getBlockState(pos).get(LecternBlock.HAS_BOOK);
    }

    private static Sample request(ClientWorld world, BlockPos pos, BlockState state) {
        if (world != current || MinecraftClient.getInstance().getServer() == null) return null;
        if (requests.size() < LIMIT) requests.add(pos.toImmutable());
        var sample = samples.get(pos);
        return sample != null && sample.state == state ? sample : null;
    }

    // Reading inventory fullness may generate loot. Never do so merely to draw a label.
    private static boolean safe(ServerWorld world, BlockPos pos, BlockState s) {
        if (s.hasBlockEntity()) {
            var entity = world.getBlockEntity(pos);
            if (entity == null || entity instanceof LootableInventory loot && loot.getLootTableId() != null) return false;
        }
        if (s.getBlock() instanceof ChestBlock && s.get(ChestBlock.CHEST_TYPE) != ChestType.SINGLE) {
            var other = pos.offset(ChestBlock.getFacing(s));
            if (!world.isChunkLoaded(other) || !(world.getBlockEntity(other) instanceof LootableInventory loot)
                    || loot.getLootTableId() != null) return false;
        }
        if (s.isOf(Blocks.DETECTOR_RAIL)) {
            for (var cart : world.getEntitiesByClass(AbstractMinecartEntity.class, new Box(pos), c -> true))
                if (cart instanceof VehicleInventory inv && inv.getLootTableId() != null) return false;
        }
        return true;
    }

    /** One bounded read per batch. Never access server block entities from a rendering callback. */
    public static void tick(MinecraftClient client) {
        if (current != client.world) {
            clear();
            current = client.world;
        }
        cache.clear();
        LecternReadings.tick(client);
        if (++age > 3) samples = Map.of();
        var server = client.getServer();
        if (current == null || server == null || pending || requests.isEmpty()) return;
        var dimension = current.getRegistryKey();
        var positions = List.copyOf(requests);
        requests.clear();
        int token = generation;
        pending = true;
        server.execute(() -> {
            var result = new HashMap<BlockPos, Sample>();
            var world = server.getWorld(dimension);
            if (world != null) for (var pos : positions) {
                if (!world.isChunkLoaded(pos)) continue;
                var s = world.getBlockState(pos);
                int output = -1;
                if (s.isOf(Blocks.COMPARATOR) && world.getBlockEntity(pos) instanceof ComparatorBlockEntity entity)
                    output = entity.getOutputSignal();
                else if (s.isOf(Blocks.TRAPPED_CHEST) || s.isOf(Blocks.JUKEBOX))
                    output = s.getWeakRedstonePower(world, pos, Direction.UP);
                int analog = s.hasComparatorOutput() && safe(world, pos, s) ? s.getComparatorOutput(world, pos) : -1;
                result.put(pos, new Sample(s, output, analog));
            }
            client.execute(() -> {
                if (token != generation) return;
                pending = false;
                samples = result;
                age = 0;
                cache.clear();
            });
        });
    }

    public static ComparatorReading comparator(ClientWorld world, BlockPos pos) {
        if (world != current) {
            clear();
            current = world;
        }
        var cached = cache.get(pos);
        if (cached != null) return cached;
        var state = world.getBlockState(pos);
        if (!state.isOf(Blocks.COMPARATOR)) return new ComparatorReading(-1, -1, -1, -1, false, false);
        pos = pos.toImmutable();
        boolean subtract = state.get(ComparatorBlock.MODE) == ComparatorMode.SUBTRACT;
        boolean powered = state.get(Properties.POWERED);
        var sample = request(world, pos, state);
        int exact = !powered ? 0 : sample != null && sample.state == state && sample.output > 0 ? sample.output : -1;
        if (visiting.size() >= 32 || (cache.size() >= LIMIT && !visiting.isEmpty()) || !visiting.add(pos))
            return new ComparatorReading(-1, -1, -1, exact, false, subtract);
        try {
            Direction back = state.get(Properties.HORIZONTAL_FACING);
            int rear = rear(world, pos.offset(back), back);
            int left = side(world, pos, back.rotateYClockwise());
            int right = side(world, pos, back.rotateYCounterclockwise());
            int predicted = calculate(rear, left, right, subtract);
            // A lit gate cannot currently output zero. Inputs can change before its scheduled tick.
            int output = exact >= 0 ? exact : predicted > 0 ? predicted : -1;
            var reading = new ComparatorReading(rear, left, right, output, exact < 0 && output >= 0, subtract);
            if (cache.size() < LIMIT) cache.put(pos, reading);
            return reading;
        } finally {
            visiting.remove(pos);
        }
    }

    public static int calculate(int rear, int left, int right, boolean subtract) {
        int side = max(left, right);
        if (rear == 0) return 0;
        if (rear > 0 && (subtract ? Math.max(left,right) >= rear : Math.max(left,right) > rear)) return 0;
        if (rear < 0 || side < 0) return -1;
        return subtract ? Math.max(0, rear - side) : rear >= side ? rear : 0;
    }

    private static int side(ClientWorld world, BlockPos pos, Direction dir) {
        var source = pos.offset(dir);
        if (!world.isChunkLoaded(source)) return -1;
        var state = world.getBlockState(source);
        if (state.isOf(Blocks.REDSTONE_BLOCK)) return 15;
        if (state.isOf(Blocks.REDSTONE_WIRE)) return state.get(Properties.POWER);
        return state.emitsRedstonePower() ? strong(world, source, dir) : 0;
    }

    private static int rear(ClientWorld world, BlockPos source, Direction dir) {
        if (!world.isChunkLoaded(source)) return -1;
        var state = world.getBlockState(source);
        if (state.hasComparatorOutput()) return analog(world, source, state);
        if (state.isOf(Blocks.REDSTONE_WIRE)) return state.get(Properties.POWER);
        int input = emitted(world, source, dir);
        if (input >= 15 || !state.isSolidBlock(world, source)) return input;
        var beyond = source.offset(dir);
        if (!world.isChunkLoaded(beyond)) return -1;
        var frames = world.getEntitiesByClass(ItemFrameEntity.class, new Box(beyond),
                frame -> frame.getHorizontalFacing() == dir);
        int value = analog(world, beyond, world.getBlockState(beyond));
        if (frames.size() == 1) {
            int frame = frames.get(0).getComparatorPower();
            value = value == -2 ? frame : max(frame, value);
        }
        return value == -2 || input < 0 ? input : value;
    }

    /** Returns -2 when the block has no comparator-readable output. */
    public static int analog(ClientWorld world, BlockPos pos, BlockState state) {
        if (!state.hasComparatorOutput()) return -2;
        // Container inventories, last vibrations and cart contents may be absent or stale.
        if (state.isOf(Blocks.DETECTOR_RAIL) && !state.get(Properties.POWERED)) return 0;
        if (state.isOf(Blocks.JUKEBOX) && !state.get(JukeboxBlock.HAS_RECORD)) return 0;
        if (state.isOf(Blocks.LECTERN) && !state.get(LecternBlock.HAS_BOOK)) return 0;
        if (state.getBlock() instanceof SculkSensorBlock && SculkSensorBlock.getPhase(state) != SculkSensorPhase.ACTIVE)
            return 0;
        if (state.isOf(Blocks.DETECTOR_RAIL) || state.hasBlockEntity() && !(state.getBlock() instanceof BeehiveBlock)) {
            var sample = request(world, pos, state);
            if (sample != null) return sample.analog;
            if (state.isOf(Blocks.LECTERN)) {
                int observed = LecternReadings.observed(pos);
                return observed >= 0 ? observed : inferLectern(world, pos);
            }
            if (state.isOf(Blocks.DECORATED_POT) && world.getBlockEntity(pos) instanceof DecoratedPotBlockEntity pot
                    && pot.getLootTableId() == null) return state.getComparatorOutput(world, pos);
            return -1;
        }
        return state.getComparatorOutput(world, pos);
    }

    // Only invert a directly attached, lit comparator in compare mode. Never recurse through
    // emitted(): the dust being measured may itself be in a comparator feedback loop.
    static int inferLectern(ClientWorld world, BlockPos pos) {
        int found = -1;
        for (var dir : Direction.Type.HORIZONTAL) {
            var gate = pos.offset(dir);
            var dust = gate.offset(dir);
            if (!world.isChunkLoaded(gate) || !world.isChunkLoaded(dust)) continue;
            var state = world.getBlockState(gate);
            if (!state.isOf(Blocks.COMPARATOR) || !state.get(Properties.POWERED)
                    || state.get(Properties.HORIZONTAL_FACING) != dir.getOpposite()
                    || state.get(ComparatorBlock.MODE) != ComparatorMode.COMPARE) continue;
            var wire = world.getBlockState(dust);
            if (!wire.isOf(Blocks.REDSTONE_WIRE)) continue;
            int level = wire.get(Properties.POWER);
            if (level == 0 || !isolated(world, dust, gate, level)) continue;
            if (found >= 0 && found != level) return -1;
            found = level;
        }
        return found;
    }

    private static boolean isolated(ClientWorld world, BlockPos dust, BlockPos gate, int level) {
        for (var dir : SIDES) {
            var pos = dust.offset(dir);
            if (!world.isChunkLoaded(pos)) return false;
            var state = world.getBlockState(pos);
            if (dir.getAxis().isHorizontal()) {
                for (var step : List.of(pos.up(), pos.down())) {
                    var adj = world.getBlockState(step);
                    if (adj.isOf(Blocks.REDSTONE_WIRE) && adj.get(Properties.POWER) > level) return false;
                }
            }
            if (pos.equals(gate)) continue;
            if (state.isOf(Blocks.REDSTONE_WIRE)) {
                if (state.get(Properties.POWER) > level) return false;
            } else if (state.emitsRedstonePower()) return false;
            if (state.isSolidBlock(world, pos)) for (var side : SIDES) {
                var source = pos.offset(side);
                if (!world.isChunkLoaded(source)) return false;
                var other = world.getBlockState(source);
                if (!other.isOf(Blocks.REDSTONE_WIRE) && other.emitsRedstonePower()) return false;
            }
        }
        return true;
    }

    public static int max(int a, int b) {
        return a < 0 || b < 0 ? -1 : Math.max(a, b);
    }

    // Vanilla passes the direction from receiver to source, including for directional gates.
    private static int specialOutput(ClientWorld world, BlockPos source, BlockState state) {
        if (state.isOf(Blocks.JUKEBOX) && !state.get(JukeboxBlock.HAS_RECORD)) return 0;
        var sample = request(world, source, state);
        return sample == null ? -1 : sample.output;
    }

    public static int weak(ClientWorld world, BlockPos source, Direction dir) {
        if (!world.isChunkLoaded(source)) return -1;
        BlockState state = world.getBlockState(source);
        if (state.isOf(Blocks.COMPARATOR))
            return state.get(Properties.HORIZONTAL_FACING) == dir ? comparator(world, source).output() : 0;
        if (state.isOf(Blocks.TRAPPED_CHEST) || state.isOf(Blocks.JUKEBOX)) return specialOutput(world, source, state);
        return state.getWeakRedstonePower(world, source, dir);
    }

    public static int strong(ClientWorld world, BlockPos source, Direction dir) {
        if (!world.isChunkLoaded(source)) return -1;
        BlockState state = world.getBlockState(source);
        if (state.isOf(Blocks.COMPARATOR))
            return state.get(Properties.HORIZONTAL_FACING) == dir ? comparator(world, source).output() : 0;
        if (state.isOf(Blocks.TRAPPED_CHEST) && dir == Direction.UP) return specialOutput(world, source, state);
        return state.getStrongRedstonePower(world, source, dir);
    }

    public static int emitted(ClientWorld world, BlockPos source, Direction dir) {
        if (!world.isChunkLoaded(source)) return -1;
        BlockState state = world.getBlockState(source);
        int power = weak(world, source, dir);
        if (state.isSolidBlock(world, source)) {
            // RedstoneView returns the first strong input >= 15 in Direction order.
            int received = 0;
            for (Direction side : SIDES) {
                received = max(received, strong(world, source.offset(side), side));
                if (received < 0 || received >= 15) break;
            }
            power = max(power, received);
        }
        return power;
    }

    public static int input(ClientWorld world, BlockPos pos) {
        int power = 0;
        for (Direction dir : SIDES) {
            // Ordinary receivers saturate. Comparator rear and side reads bypass this.
            int incoming = emitted(world, pos.offset(dir), dir);
            if (incoming >= 15) return 15;
            power = max(power, incoming);
        }
        return power;
    }
}
