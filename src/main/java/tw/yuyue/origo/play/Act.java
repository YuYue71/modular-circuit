package tw.yuyue.origo.play;

import java.util.*;
import java.util.function.Predicate;
import net.minecraft.block.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.*;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.*;
import net.minecraft.world.World;

/**
 * Shared helpers for the 2.0 building, routine and combat features: hotbar selection, legal block
 * placement against a neighbor face or in the air (checked the way a vanilla server checks a block click), reach
 * checks and item lists. Since 2.0 nothing asks the server for permission.
 * Every method runs on the client thread and returns quietly when there is no player.
 * Depends on: nothing beyond Minecraft. Used by: Ground, Building, Mining, SiteWork, Routine, and add-ons.
 */
public final class Act {
    private Act() {}

    public static MinecraftClient mc() { return MinecraftClient.getInstance(); }

    public static void tell(String key, Object... args) {
        var player = mc().player;
        if (player != null) player.sendMessage(Text.translatable(key, args), true);
    }

    /** Parses "a,b,minecraft:c" into item ids; unknown names are dropped. */
    public static Set<Item> items(String list) {
        var out = new LinkedHashSet<Item>();
        for (String part : list.split(",")) {
            var id = Gear.parseId(part);
            if (id != null && Registries.ITEM.containsId(id)) out.add(Registries.ITEM.get(id));
        }
        return out;
    }

    public static Set<Block> blocks(String list) {
        var out = new LinkedHashSet<Block>();
        for (String part : list.split(",")) {
            var id = Gear.parseId(part);
            if (id != null && Registries.BLOCK.containsId(id)) out.add(Registries.BLOCK.get(id));
        }
        return out;
    }

    /** First hotbar slot whose stack passes, or -1. */
    public static int hotbar(Predicate<ItemStack> test) {
        var player = mc().player;
        if (player == null) return -1;
        for (int i = 0; i < 9; i++) if (test.test(player.getInventory().getStack(i))) return i;
        return -1;
    }

    /** Selects a hotbar slot; the interaction manager syncs it before the next action packet. */
    public static void select(int slot) {
        var player = mc().player;
        if (player != null && slot >= 0 && slot < 9) player.getInventory().selectedSlot = slot;
    }

    public static double reach() {
        var im = mc().interactionManager;
        return im == null ? 4.5 : im.getReachDistance();
    }

    public static boolean inReach(Vec3d point) {
        var player = mc().player;
        return player != null && player.getEyePos().squaredDistanceTo(point) <= reach() * reach();
    }

    public static boolean replaceable(BlockPos pos) {
        var world = mc().world;
        return world != null && world.getBlockState(pos).isReplaceable();
    }

    /** Whether a block counts as a redstone component, which automated building must never touch. */
    public static boolean circuit(BlockState s) {
        var b = s.getBlock();
        return s.emitsRedstonePower() || b instanceof RedstoneWireBlock || b instanceof AbstractRedstoneGateBlock
                || b instanceof PistonBlock || b instanceof PistonExtensionBlock || b instanceof ObserverBlock
                || b instanceof DispenserBlock || b instanceof HopperBlock || b instanceof NoteBlock
                || b instanceof RedstoneLampBlock || b instanceof AbstractRailBlock || b instanceof TrapdoorBlock
                || b instanceof DoorBlock || b instanceof FenceGateBlock || b instanceof TntBlock;
    }

    /** Whether pos or any neighbor is a redstone component. */
    public static boolean nearCircuit(BlockPos pos) {
        var world = mc().world;
        if (world == null) return true;
        if (circuit(world.getBlockState(pos))) return true;
        for (Direction d : Direction.values()) if (circuit(world.getBlockState(pos.offset(d)))) return true;
        return false;
    }

    /**
     * ServerPlayNetworkHandler.onPlayerInteractBlock (1.20.4) drops a block click whose clicked block center is more
     * than 6 blocks from the eyes (MAX_BREAK_SQUARED_DISTANCE), whatever the client's own reach says.
     */
    public static final double SERVER_REACH_SQ = 36;

    /**
     * Whether a click on this block does nothing by itself, so it reaches the held item: not a redstone component and
     * not a block that opens a screen, holds items or reacts to use on its own (a bed sleeps or explodes, a charged
     * respawn anchor explodes outside the Nether, a cake is eaten). Automation clicks only such blocks.
     */
    public static boolean inert(World world, BlockPos pos, BlockState state) {
        var b = state.getBlock();
        return !(b instanceof BlockWithEntity || circuit(state) || b instanceof BedBlock || b instanceof RespawnAnchorBlock
                || b instanceof CakeBlock || b instanceof CandleCakeBlock || state.createScreenHandlerFactory(world, pos) != null);
    }

    /**
     * The click placeAgainst would send to fill pos: the face of the first solid, inert neighbor whose face is in
     * reach and whose center a vanilla server still accepts. Null when there is none, so callers can choose a
     * different cell before anything is sent.
     */
    public static BlockHitResult clickFor(BlockPos pos) {
        var world = mc().world;
        var player = mc().player;
        if (world == null || player == null || !replaceable(pos)) return null;
        for (Direction d : Direction.values()) {
            BlockPos neighbor = pos.offset(d);
            var state = world.getBlockState(neighbor);
            if (state.isReplaceable() || !inert(world, neighbor, state)) continue;
            Direction face = d.getOpposite();
            Vec3d hit = Vec3d.ofCenter(neighbor).add(face.getOffsetX() * .5, face.getOffsetY() * .5, face.getOffsetZ() * .5);
            if (!inReach(hit) || player.getEyePos().squaredDistanceTo(Vec3d.ofCenter(neighbor)) > SERVER_REACH_SQ) continue;
            return new BlockHitResult(hit, face, neighbor, false);
        }
        return null;
    }

    /**
     * Places the held block into pos by clicking the face of a solid neighbor, the way a player would.
     * Sends one click at most: every click is a packet the server acts on, and a refused placement (an entity in the
     * way, an occupied cell) is refused on every face alike, so trying the other faces only adds packets.
     * Returns false when no neighbor can be clicked or the click was refused.
     */
    public static boolean placeAgainst(BlockPos pos, Hand hand) {
        var client = mc();
        var player = client.player;
        var click = clickFor(pos);
        if (player == null || client.interactionManager == null || click == null) return false;
        var result = client.interactionManager.interactBlock(player, hand, click);
        if (result.isAccepted()) player.swingHand(hand);
        return result.isAccepted();
    }

    /**
     * Places at pos with nothing to click against. The click names the replaceable block at pos itself: a vanilla
     * server places there because ItemPlacementContext lets a replaceable clicked block be replaced (canReplaceExisting),
     * after the ServerPlayNetworkHandler.onPlayerInteractBlock checks repeated here: clicked block center within
     * 6 blocks of the eyes, hit point on that block, and inside the build height (above it the server only answers
     * "build.tooHigh"). No permission or server support is involved.
     */
    public static boolean placeInAir(BlockPos pos, Hand hand) {
        var client = mc();
        var player = client.player;
        var world = client.world;
        if (player == null || world == null || client.interactionManager == null || !replaceable(pos)
                || world.isOutOfHeightLimit(pos)) return false;
        Vec3d hit = Vec3d.ofCenter(pos);
        if (!inReach(hit) || player.getEyePos().squaredDistanceTo(hit) > SERVER_REACH_SQ) return false;
        var result = client.interactionManager.interactBlock(player, hand, new BlockHitResult(hit, Direction.UP, pos, false));
        if (result.isAccepted()) player.swingHand(hand);
        return result.isAccepted();
    }

    /** The face of pos that points toward the player's eyes, used when mining without aiming. */
    public static Direction face(BlockPos pos) {
        var player = mc().player;
        if (player == null) return Direction.UP;
        Vec3d d = player.getEyePos().subtract(Vec3d.ofCenter(pos));
        return Direction.getFacing(d.x, d.y, d.z);
    }

    /** Yaw and pitch that look from the eyes at a point. */
    public static float[] look(ClientPlayerEntity player, Vec3d at) {
        Vec3d d = at.subtract(player.getEyePos());
        double flat = Math.sqrt(d.x * d.x + d.z * d.z);
        float yaw = (float) (Math.toDegrees(Math.atan2(d.z, d.x)) - 90);
        float pitch = (float) -Math.toDegrees(Math.atan2(d.y, flat));
        return new float[]{MathHelper.wrapDegrees(yaw), MathHelper.clamp(pitch, -90, 90)};
    }
}
