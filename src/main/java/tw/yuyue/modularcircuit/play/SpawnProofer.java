package tw.yuyue.modularcircuit.play;

import java.util.*;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnRestriction;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.state.property.Properties;
import net.minecraft.util.Util;
import net.minecraft.util.math.*;
import net.minecraft.world.LightType;
import net.minecraft.world.SpawnHelper;
import net.minecraft.world.World;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.control.Control;
import tw.yuyue.modularcircuit.visual.Draw;
import static tw.yuyue.modularcircuit.api.Setting.*;

/**
 * Spawn proofer (2.0): marks floors where monsters can spawn and, after its confirm key, lights or covers them
 * with the chosen material from the hotbar.
 *
 * The marks follow vanilla 1.20.4 natural spawning (SpawnHelper.spawnEntitiesInChunk -> SpawnHelper.canSpawn):
 * - SpawnHelper.canSpawn(ON_GROUND, ...): the floor must pass AbstractBlockState.allowsSpawning (by default a full
 *   top face and luminance below 14; never on glass, bedrock or, for monsters, leaves), and the spawn block and
 *   the one above must pass SpawnHelper.isClearForSpawn (no full cube, no redstone power source such as a button
 *   or pressure plate, no fluid, nothing in #prevent_mob_spawning_inside, which holds the rails).
 * - World.isSpaceEmpty of the mob's box standing on the floor: any collision there, a carpet or a slab, stops it.
 * - HostileEntity.isSpawnDark: block light above the dimension's monster_spawn_block_light_limit stops monsters
 *   that check light. The limit is 0 in the Overworld and the End and 15 (no limit) in the Nether, where most
 *   monsters ignore light anyway (ZombifiedPiglinEntity.canSpawn, GhastEntity.canSpawn, MagmaCubeEntity).
 * A light therefore only has to raise block light and is spaced by its brightness, while every other material
 * has to sit on each spot. Nothing goes into or next to a redstone component (Act.circuit); buttons and pressure
 * plates also power the floor when pressed or stepped on, so that floor and the block below it must be clear too.
 * Depends on: Act, Control, Pace, Draw, SiteWork (paused, place, BURST). Client thread only.
 */
final class SpawnProofer implements ToggleFeature, WorldRenderer {
    private static final int MAX_SPOTS = 512;
    /** A light placed moments ago whose glow the client light engine has not applied yet. */
    private record Lit(BlockPos pos, int level, long at) {}

    private final Setting<String> material = choice("material", "light",
            "light", "cover", "carpet", "slab", "button", "pressure_plate", "transparent");
    private final Setting<Integer> radius = integer("radius", 8, 2, 24);
    private final Setting<String> items = string("items", "", 512).advanced();
    private final Setting<Integer> interval = millis("interval_ms", 50, 10, 1000).perTick("per_tick");
    private final Pace pace = new Pace();
    /** Spots to light or cover (red, yellow while placing) and spawnable spots left to the player (grey). */
    private final List<BlockPos> spots = new ArrayList<>(), manual = new ArrayList<>();
    /** Light mode: free floors near the player, lit or dark, where a light may go. */
    private final List<BlockPos> sites = new ArrayList<>();
    /** Spots whose floor or the block under it touches redstone: no button or pressure plate there. */
    private final Set<BlockPos> powerRisk = new HashSet<>();
    private final List<Lit> pending = new ArrayList<>();
    /** Covers placed in the last two seconds; one that is gone again at the next scan was refused by the server. */
    private final Map<BlockPos, Long> placed = new HashMap<>();
    private final Set<BlockPos> refused = new HashSet<>();
    /** Spots where a placement just failed, skipped for a second so a refused click is not sent every tick. */
    private final Map<BlockPos, Long> backoff = new HashMap<>();
    /** The world the remembered positions belong to. */
    private World seen;
    private String scannedFor = "";
    private boolean active, placing;
    private int scan;

    final ActionFeature confirm = new ActionFeature() {
        public String id() { return "spawn_proofer_place"; }
        public String category() { return "other"; }
        public String subcategory() { return "building"; }
        public boolean listed() { return false; }
        public String parentId() { return "spawn_proofer"; }
        public boolean requiresWorld() { return true; }
        public void execute() { toggle(); }
    };

    public String id() { return "spawn_proofer"; }
    public String category() { return "other"; }
    public String subcategory() { return "building"; }
    public boolean requiresWorld() { return true; }
    public List<Setting<?>> settings() { return List.of(material, radius, items, interval); }
    public void onEnable() { active = true; scan = 0; }
    public void onDisable() { active = false; stop(); forget(); seen = null; }

    public void tick() {
        var client = MinecraftClient.getInstance();
        var world = client.world;
        var player = client.player;
        if (player == null || world == null) return;
        if (world != seen) { forget(); seen = world; stop(); }
        if (scan-- <= 0 || !material.get().equals(scannedFor)) { scan = 10; scan(world, player); }
        if (!placing) return;
        if (lightless(world)) { stop(); Act.tell("mc.ui.spawn_proofer_light_useless"); return; }
        if (SiteWork.paused(client)) { Control.release(id()); return; }
        var usable = usable(false);
        if (Act.hotbar(usable) < 0) { stop(); Act.tell("mc.ui.spawn_proofer_empty"); return; }
        int done = spots.isEmpty() ? 0 : material.get().equals("light") ? light(world, player, usable) : cover(world, usable);
        if (done == 0) Control.release(id());
    }

    /** The confirm key: starts placing after the preview, or stops. Refuses what cannot work instead of starting. */
    private void toggle() {
        if (placing) { stop(); Act.tell("mc.ui.spawn_proofer_stop", spots.size()); return; }
        var world = MinecraftClient.getInstance().world;
        if (!active || world == null) { Act.tell("mc.ui.spawn_proofer_off"); return; }
        if (lightless(world)) { Act.tell("mc.ui.spawn_proofer_light_useless"); return; }
        if (Act.hotbar(usable(false)) < 0) { Act.tell("mc.ui.spawn_proofer_empty"); return; }
        placing = true;
        pace.reset();
        Act.tell("mc.ui.spawn_proofer_start", spots.size());
    }

    private void stop() { placing = false; Control.release(id()); }

    /** Drops everything tied to one world: marks, pending lights and refused floors. */
    private void forget() {
        spots.clear(); manual.clear(); sites.clear(); powerRisk.clear();
        pending.clear(); placed.clear(); refused.clear(); backoff.clear();
        scan = 0;
    }

    /** Light mode where light cannot stop monsters (the Nether's block light limit is 15, meaning none). */
    private boolean lightless(World world) {
        return material.get().equals("light") && world.getDimension().monsterSpawnBlockLightLimit() >= 15;
    }

    // ---- marks --------------------------------------------------------------------------------------------

    /** Rebuilds the marks around the player with the vanilla checks above; at most MAX_SPOTS, nearest first. */
    private void scan(World world, ClientPlayerEntity player) {
        spots.clear(); manual.clear(); sites.clear(); powerRisk.clear();
        String kind = scannedFor = material.get();
        boolean light = kind.equals("light"), powering = kind.equals("button") || kind.equals("pressure_plate");
        int limit = world.getDimension().monsterSpawnBlockLightLimit();
        double near = (Act.reach() + 3) * (Act.reach() + 3);
        expire(world, Util.getMeasuringTimeMs());
        int r = radius.get();
        for (var floor : BlockPos.iterateOutwards(player.getBlockPos(), r, 4, r)) {
            BlockPos spot = floor.up();
            if (!spawnable(world, spot)) continue;
            if (placed.containsKey(spot)) refused.add(spot); // our cover is gone again: the server refused it
            boolean free = !refused.contains(spot) && world.getBlockState(spot).isReplaceable() && !nearComponent(world, spot);
            if (light) {
                if (free && player.getEyePos().squaredDistanceTo(Vec3d.ofCenter(spot)) <= near) sites.add(spot);
                if (limit < 15 && (world.getLightLevel(LightType.BLOCK, spot) > limit || glows(spot, limit))) continue;
                spots.add(spot);
            } else {
                // A pressed button or a stepped-on plate strongly powers the floor, which powers its neighbours and
                // quasi-connects pistons, droppers and dispensers one block lower.
                if (nearComponent(world, floor) || nearComponent(world, floor.down())) {
                    powerRisk.add(spot);
                    if (powering) free = false;
                }
                (free ? spots : manual).add(spot);
            }
            if (spots.size() + manual.size() >= MAX_SPOTS) break;
        }
    }

    /**
     * Whether a monster could spawn standing at spot: SpawnHelper.canSpawn(ON_GROUND, ...) plus the free-box check
     * of the private SpawnHelper.canSpawn. A creeper box (narrow, 1.7 high) and a spider box (wide, 0.9 high)
     * together cover every ground monster. In the Nether a fire immune type is tested, since zombified piglins and
     * magma cubes may spawn on magma blocks (Blocks.MAGMA_BLOCK allows fire immune types only).
     */
    static boolean spawnable(World world, BlockPos spot) {
        EntityType<?> type = world.getDimension().ultrawarm() ? EntityType.ZOMBIFIED_PIGLIN : EntityType.CREEPER;
        if (!SpawnHelper.canSpawn(SpawnRestriction.Location.ON_GROUND, world, spot, type)) return false;
        double x = spot.getX() + .5, y = spot.getY(), z = spot.getZ() + .5;
        return world.isBlockSpaceEmpty(null, EntityType.CREEPER.createSimpleBoundingBox(x, y, z))
                || world.isBlockSpaceEmpty(null, EntityType.SPIDER.createSimpleBoundingBox(x, y, z));
    }

    /** Act.nearCircuit without buttons and pressure plates: they only send power and ignore blocks placed beside them. */
    private static boolean nearComponent(World world, BlockPos pos) {
        if (component(world.getBlockState(pos))) return true;
        for (Direction d : Direction.values()) if (component(world.getBlockState(pos.offset(d)))) return true;
        return false;
    }

    private static boolean component(BlockState s) { return Act.circuit(s) && !powers(s.getBlock()); }

    /** Whether a light placed moments ago will reach spot once the client light engine catches up. */
    private boolean glows(BlockPos spot, int limit) {
        for (var lit : pending) if (lit.pos().getManhattanDistance(spot) <= lit.level() - 1 - limit) return true;
        return false;
    }

    /**
     * Forgets pending lights once the light engine shows them, placed covers after two seconds and failed spots
     * after one. A light that never shows up was refused by the server, so its floor is not tried again until the
     * feature restarts.
     */
    private void expire(World world, long now) {
        pending.removeIf(lit -> {
            if (world.getLightLevel(LightType.BLOCK, lit.pos()) >= lit.level()) return true;
            if (now - lit.at() < 1500) return false;
            if (world.getBlockState(lit.pos()).getLuminance() == 0) refused.add(lit.pos());
            return true;
        });
        placed.values().removeIf(at -> now - at > 2000);
        backoff.values().removeIf(at -> now - at >= 1000);
    }

    // ---- materials ----------------------------------------------------------------------------------------

    /** Hotbar items of the chosen material and item filter; for a powerRisk spot only ones that send no power. */
    private Predicate<ItemStack> usable(boolean powerRisk) {
        String kind = material.get();
        var only = Act.items(items.get());
        return s -> s.getItem() instanceof BlockItem item && matches(kind, item.getBlock())
                && (only.isEmpty() || only.contains(s.getItem())) && !(powerRisk && powers(item.getBlock()));
    }

    /**
     * Whether a block belongs to a material; "cover" is any of carpet, slab, button and pressure plate. A light
     * needs level 2 or more: level 1 lights only its own block (mushrooms, small amethyst buds, dragon eggs), and
     * mushrooms also need darkness to be placed at all.
     */
    static boolean matches(String kind, Block b) {
        return switch (kind) {
            case "light" -> luminance(b) >= 2;
            case "carpet" -> b instanceof CarpetBlock;
            case "slab" -> b instanceof SlabBlock;
            case "button" -> b instanceof ButtonBlock;
            case "pressure_plate" -> b instanceof AbstractPressurePlateBlock;
            case "transparent" -> b instanceof TransparentBlock || b instanceof LeavesBlock;
            default -> b instanceof CarpetBlock || b instanceof SlabBlock || powers(b);
        };
    }

    /** Buttons and pressure plates: SpawnHelper.isClearForSpawn refuses them as redstone power sources. */
    static boolean powers(Block b) { return b instanceof ButtonBlock || b instanceof AbstractPressurePlateBlock; }

    /**
     * Block light of a light source placed on a dry floor, 0 when it cannot serve as one: a waterlogged default
     * (sea pickle) is read dry, and redstone sources (redstone torch), block entities (campfire, beacon) and
     * harmful blocks (magma) are left out.
     */
    static int luminance(Block b) {
        if (b instanceof BlockEntityProvider || b instanceof MagmaBlock) return 0;
        BlockState state = b.getDefaultState();
        if (state.contains(Properties.WATERLOGGED)) state = state.with(Properties.WATERLOGGED, false);
        return state.emitsRedstonePower() ? 0 : state.getLuminance();
    }

    // ---- placing ------------------------------------------------------------------------------------------

    /**
     * Light mode: places lights on the free floors in reach that reach the most dark spots, so each light is used
     * fully. Coverage counts a Manhattan distance below the light level, the most light can travel; spots it does
     * not really reach (walls) turn dark again at the next scan once the light engine has run, and get their own.
     */
    private int light(World world, ClientPlayerEntity player, Predicate<ItemStack> usable) {
        int limit = world.getDimension().monsterSpawnBlockLightLimit();
        long now = Util.getMeasuringTimeMs();
        var tried = new HashSet<BlockPos>();
        int due = -1, done = 0;
        while (true) {
            int slot = Act.hotbar(usable);
            if (slot < 0) break;
            var block = ((BlockItem) player.getInventory().getStack(slot).getItem()).getBlock();
            int level = luminance(block), range = level - 1 - limit;
            BlockPos at = best(world, player, block.getDefaultState(), range, tried);
            if (at == null) break;
            if (due < 0) due = pace.due(interval.get(), SiteWork.BURST);
            if (done >= due) break;
            tried.add(at);
            if (!SiteWork.place(id(), at, usable)) { backoff.put(at, now); continue; }
            pending.add(new Lit(at, level, now));
            spots.removeIf(s -> s.getManhattanDistance(at) <= range);
            sites.remove(at);
            done++;
        }
        return done;
    }

    /**
     * The free floor in reach whose light would reach the most dark spots, the nearer one on ties; null if none
     * helps. Floors where the light would not fit (see fits) are skipped.
     */
    private BlockPos best(World world, ClientPlayerEntity player, BlockState light, int range, Set<BlockPos> tried) {
        BlockPos best = null;
        int most = 0;
        double nearest = Double.MAX_VALUE;
        for (var site : sites) {
            if (tried.contains(site) || backoff.containsKey(site) || !Act.inReach(Vec3d.ofCenter(site))
                    || !world.canPlace(light, site, ShapeContext.absent())) continue;
            int count = 0;
            for (var s : spots) if (s.getManhattanDistance(site) <= range) count++;
            double d = player.getEyePos().squaredDistanceTo(Vec3d.ofCenter(site));
            if (count > most || count == most && count > 0 && d < nearest) { best = site; most = count; nearest = d; }
        }
        return best;
    }

    /** Cover materials: one item on each spot in reach, nearest first. */
    private int cover(World world, Predicate<ItemStack> usable) {
        var reachable = new ArrayList<BlockPos>();
        for (var s : spots) if (!backoff.containsKey(s) && Act.inReach(Vec3d.ofCenter(s))) reachable.add(s);
        if (reachable.isEmpty()) return 0;
        var quiet = usable(true);
        long now = Util.getMeasuringTimeMs();
        int due = pace.due(interval.get(), Math.min(SiteWork.BURST, reachable.size())), done = 0;
        for (var s : reachable) {
            if (done >= due) break;
            if (!spawnable(world, s)) { spots.remove(s); continue; } // covered or changed since the scan
            var use = powerRisk.contains(s) ? quiet : usable;
            if (!fits(world, s, use)) continue;
            if (!SiteWork.place(id(), s, use)) { backoff.put(s, now); continue; }
            spots.remove(s);
            placed.put(s, now);
            done++;
        }
        return done;
    }

    /**
     * Whether the block the hotbar would place fits at pos. Vanilla refuses a block whose collision box overlaps a
     * player or mob (BlockItem.canPlace -> CollisionView.canPlace) but still sends the click, so such spots wait
     * until they are free instead of being clicked every tick.
     */
    private static boolean fits(World world, BlockPos pos, Predicate<ItemStack> usable) {
        var player = Act.mc().player;
        int slot = Act.hotbar(usable);
        if (player == null || slot < 0) return false;
        var block = ((BlockItem) player.getInventory().getStack(slot).getItem()).getBlock();
        return world.canPlace(block.getDefaultState(), pos, ShapeContext.absent());
    }

    public void renderWorld(WorldRenderContext ctx) {
        Draw.outlines(ctx, marks(spots), placing ? 0xFFD25C : 0xFF6B6B, true, id());
        Draw.outlines(ctx, marks(manual), 0x8C93A0, true, id());
    }

    /** A flat tile on the floor of each spot. */
    private static List<Box> marks(List<BlockPos> list) {
        return list.stream().map(p -> new Box(p.getX() + .1, p.getY(), p.getZ() + .1, p.getX() + .9, p.getY() + .05, p.getZ() + .9)).toList();
    }
}
