package tw.yuyue.modularcircuit.play;

import java.util.*;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.BedBlock;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockWithEntity;
import net.minecraft.block.Blocks;
import net.minecraft.block.RespawnAnchorBlock;
import net.minecraft.block.ShapeContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.*;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.boss.dragon.EnderDragonEntity;
import net.minecraft.entity.decoration.EndCrystalEntity;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.mob.BlazeEntity;
import net.minecraft.entity.mob.FlyingEntity;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.mob.VexEntity;
import net.minecraft.entity.passive.BatEntity;
import net.minecraft.entity.passive.PassiveEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.*;
import net.minecraft.nbt.NbtElement;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.Util;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.*;
import net.minecraft.world.Difficulty;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.explosion.Explosion;
import tw.yuyue.modularcircuit.analysis.Aim;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.control.Control;
import tw.yuyue.modularcircuit.mixin.InteractionAccessor;
import tw.yuyue.modularcircuit.net.Hooks;
import tw.yuyue.modularcircuit.sequence.Sequences;
import tw.yuyue.modularcircuit.visual.Draw;
import static tw.yuyue.modularcircuit.api.Setting.*;

/**
 * Combat features (1.7, reworked for 2.0): Hitboxes, Kill aura, Criticals, Aim assist and the Crystal,
 * Bed and Anchor auras.
 *
 * Everything runs on the client alone and nothing asks the server for permission, so a server's own rules and
 * anti-cheat still apply. The features send only packets a vanilla client sends, shaped to pass the vanilla
 * server's checks; the vanilla rule each step relies on is named where it matters.
 * The player always wins: attack, use, an open screen or a running macro pauses automation. Explosive auras
 * refuse any explosion whose estimated self damage exceeds the limit or, together with explosions still on
 * their way, would leave the player at one health point or less.
 *
 * Depends on: Act, Pace, Control, Protection (Interaction guard), Aim, Draw, Sequences, Hooks.clientHitbox;
 * mixins BuildHooksMixin (before an attack), CombatHooksMixin (after an attack, before a release or an item use),
 * InteractionAccessor (slot sync), GroundMixin (hitbox margin).
 */
public final class Combat {
    private Combat() {}
    static Hitboxes hitboxes;
    static Criticals criticals;
    static AimAssist aimbot;

    /**
     * Vanilla server reach (ServerPlayNetworkHandler): onPlayerInteractBlock ignores a click more than 6 blocks
     * from the eyes to the block centre, onPlayerInteractEntity an attack 6 or more from the eyes to the entity box.
     */
    static final double SERVER_REACH = 6;
    /** Distance kept from that limit, so rounding or a position update still on its way cannot cross it. */
    static final double REACH_MARGIN = .1;
    /** How long a click or attack refused by Interaction guard keeps the automation from trying again. */
    static final long REFUSED_MS = 5000;

    public static void register(FeatureRegistrar r) {
        r.register(new Hitboxes());
        r.register(new KillAura());
        r.register(new Criticals());
        r.register(new AimAssist());
        r.register(new CrystalAura());
        r.register(new BedAura());
        r.register(new AnchorAura());
        Hooks.clientHitbox = e -> {
            var h = hitboxes;
            var player = MinecraftClient.getInstance().player;
            if (h == null || player == null || e == player || !(e instanceof LivingEntity)) return 0;
            // The server ignores an attack on an entity whose real box is 6 or more from the eyes
            // (onPlayerInteractEntity). Only targets inside that limit get the wider box, so whatever the crosshair
            // picks through it can still be hit.
            double limit = SERVER_REACH - REACH_MARGIN;
            if (e.getBoundingBox().squaredMagnitude(player.getEyePos()) >= limit * limit) return 0;
            return h.targets.test(e) ? h.margin.get() : 0;
        };
    }

    /** BuildHooksMixin: before any attack is sent, manual or automatic. Criticals hops first. */
    public static void beforeAttack(Entity target) {
        var c = criticals;
        if (c != null) c.apply(target);
    }

    /** CombatHooksMixin: after an attack was sent. Criticals lands again. */
    public static void afterAttack() {
        var c = criticals;
        if (c != null) c.land();
    }

    /** CombatHooksMixin: before the client releases the item in use. Aim assist sends the facing it set first. */
    public static void beforeRelease(PlayerEntity player) {
        var a = aimbot;
        var client = MinecraftClient.getInstance();
        if (a != null && a.aiming && player == client.player) syncLook(client.player);
    }

    /**
     * CombatHooksMixin: before the client uses an item, at the head of interactItem, which sends the facing with the
     * use packet. Aim assist turns first for what leaves at once: a charged crossbow and thrown items.
     */
    public static void beforeUse(PlayerEntity player, Hand hand) {
        var a = aimbot;
        var client = MinecraftClient.getInstance();
        if (a != null && player == client.player) a.aimForUse(client, client.player, hand);
    }

    // ---- shared rules -------------------------------------------------------------------------------------

    /**
     * Whether automation must leave the inputs alone this tick: attack or use held, a screen open, a macro
     * running, or spectator mode, where an attack only moves the camera to the target (ServerPlayerEntity.attack).
     */
    static boolean paused(MinecraftClient client) {
        var o = client.options;
        return o.attackKey.isPressed() || o.useKey.isPressed() || client.currentScreen != null || Sequences.active()
                || client.player == null || client.player.isSpectator();
    }

    /** Reach for automatic clicks and attacks: the player's own, never past the vanilla server limit. */
    static double reach() { return Math.min(Act.reach(), SERVER_REACH - REACH_MARGIN); }

    /** Whether the server takes a click on this block, measured from the eyes to its centre as onPlayerInteractBlock does. */
    static boolean canClick(BlockPos pos) {
        var player = Act.mc().player;
        double r = reach();
        return player != null && player.getEyePos().squaredDistanceTo(Vec3d.ofCenter(pos)) <= r * r;
    }

    /** Whether the server takes an attack on this entity, measured from the eyes to its box as onPlayerInteractEntity does. */
    static boolean canHit(Entity e) {
        var player = Act.mc().player;
        double r = reach();
        return player != null && e.getBoundingBox().squaredMagnitude(player.getEyePos()) < r * r;
    }

    static Vec3d closest(Box box, Vec3d from) {
        return new Vec3d(MathHelper.clamp(from.x, box.minX, box.maxX), MathHelper.clamp(from.y, box.minY, box.maxY), MathHelper.clamp(from.z, box.minZ, box.maxZ));
    }

    static void face(ClientPlayerEntity player, Vec3d at) {
        float[] look = Act.look(player, at);
        player.setYaw(look[0]);
        player.setPitch(look[1]);
    }

    /**
     * Sends the current facing now rather than with the next tick's movement. The server uses the last facing it
     * received to aim arrows (BowItem.onStoppedUsing), turn beds (BedBlock.getPlacementState) and push targets of
     * sprint or Knockback hits (PlayerEntity.attack); vanilla sends it the same way before using an item
     * (ClientPlayerInteractionManager.interactItem).
     */
    static void syncLook(ClientPlayerEntity player) {
        player.networkHandler.sendPacket(new PlayerMoveC2SPacket.LookAndOnGround(player.getYaw(), player.getPitch(), player.isOnGround()));
    }

    /** Puts an item that passes into a hand, preferring one already held; returns that hand, or null when there is none. */
    static Hand take(Predicate<ItemStack> item) {
        var player = Act.mc().player;
        if (player == null) return null;
        if (item.test(player.getMainHandStack())) return Hand.MAIN_HAND;
        if (item.test(player.getOffHandStack())) return Hand.OFF_HAND;
        int slot = Act.hotbar(item);
        if (slot < 0) return null;
        Act.select(slot);
        return Hand.MAIN_HAND;
    }

    /** Whether the off hand or the hotbar (which includes the main hand) holds an item that passes. */
    static boolean has(Predicate<ItemStack> item) {
        var player = Act.mc().player;
        return player != null && (item.test(player.getOffHandStack()) || Act.hotbar(item) >= 0);
    }

    /**
     * Selects a hotbar slot again and tells the server at once instead of on the next tick. The server's
     * PlayerEntity.tick resets the attack cooldown whenever it sees another item in the main hand, so a slot
     * borrowed for a placement must be returned before the server ticks.
     */
    static void restore(int slot) {
        Act.select(slot);
        var im = Act.mc().interactionManager;
        if (im != null) ((InteractionAccessor) im).modularCircuit$syncSlot();
    }

    /** A click on the top face of pos at height above its bottom; onPlayerInteractBlock wants the point within a block of its centre. */
    static BlockHitResult top(BlockPos pos, double height) {
        return new BlockHitResult(Vec3d.of(pos).add(.5, height, .5), Direction.UP, pos, false);
    }

    /** Clicks a block with hand like MinecraftClient.doItemUse, swinging when the client's own prediction says so. */
    static ActionResult use(BlockHitResult hit, Hand hand) {
        var client = Act.mc();
        var result = client.interactionManager.interactBlock(client.player, hand, hit);
        if (result.shouldSwingHand()) {
            client.player.swingHand(hand);
            // The server resets the attack cooldown on every swing (ServerPlayerEntity.swingHand); the client does
            // not, so mirror it here and Kill aura and the attack indicator see the cooldown the server counts.
            client.player.resetLastAttackedTicks();
        }
        return result;
    }

    /**
     * How long the server's answer to an action can take before the action may be tried again: the measured round
     * trip with half again for jitter, plus 150 ms for the server tick that sends the result and the client tick
     * that reads it.
     */
    static long answerMs() {
        var client = Act.mc();
        var handler = client.getNetworkHandler();
        var entry = handler == null || client.player == null ? null : handler.getPlayerListEntry(client.player.getUuid());
        long ping = entry == null ? 200 : Math.max(0, entry.getLatency());
        return Math.min(2000, ping * 3 / 2 + 150);
    }

    /** Which entities a combat feature may pick: players, hostiles, other mobs; names in ignore are skipped. */
    static final class Targets {
        final Setting<Boolean> players, hostiles, passives;
        final Setting<String> ignore;
        Targets(boolean players, boolean hostiles, boolean passives) {
            this.players = bool("players", players);
            this.hostiles = bool("hostiles", hostiles);
            this.passives = bool("passives", passives);
            this.ignore = string("ignore", "", 512);
        }
        List<Setting<?>> settings() { return List.of(players, hostiles, passives, ignore); }

        boolean test(Entity e) {
            var self = MinecraftClient.getInstance().player;
            if (!(e instanceof LivingEntity living) || e == self || !living.isAlive() || living.isInvulnerable()) return false;
            if (e instanceof PlayerEntity p) {
                if (!players.get() || p.isCreative() || p.isSpectator()) return false;
                for (String n : ignore.get().split(",")) if (!n.isBlank() && n.trim().equalsIgnoreCase(p.getGameProfile().getName())) return false;
                return true;
            }
            if (e instanceof Monster) return hostiles.get();
            if (e instanceof PassiveEntity || e instanceof MobEntity) return passives.get();
            return false;
        }

        /** Nearest allowed entity within range of the eyes that also passes extra, or null. */
        LivingEntity nearest(double range, Predicate<Entity> extra) {
            var client = MinecraftClient.getInstance();
            var self = client.player;
            if (self == null || client.world == null) return null;
            LivingEntity best = null;
            double bestDist = range * range;
            for (var e : client.world.getOtherEntities(self, self.getBoundingBox().expand(range), c -> test(c) && extra.test(c))) {
                double d = self.getEyePos().squaredDistanceTo(closest(e.getBoundingBox(), self.getEyePos()));
                if (d <= bestDist) { bestDist = d; best = (LivingEntity) e; }
            }
            return best;
        }

        LivingEntity nearest(double range) { return nearest(range, e -> true); }

        /**
         * Allowed entities whose box is closer than range to the eyes, nearest first, at most limit of them. The
         * distance is the server's own: onPlayerInteractEntity compares the squared distance from the eyes to the box.
         */
        List<LivingEntity> within(double range, Predicate<Entity> extra, int limit) {
            var client = MinecraftClient.getInstance();
            var self = client.player;
            if (self == null || client.world == null) return List.of();
            Vec3d eye = self.getEyePos();
            double limit2 = range * range;
            var found = new ArrayList<LivingEntity>();
            for (var e : client.world.getOtherEntities(self, self.getBoundingBox().expand(range), c -> test(c) && extra.test(c)))
                if (e.getBoundingBox().squaredMagnitude(eye) < limit2) found.add((LivingEntity) e);
            found.sort(Comparator.comparingDouble(e -> e.getBoundingBox().squaredMagnitude(eye)));
            return found.size() > limit ? new ArrayList<>(found.subList(0, limit)) : found;
        }
    }

    /** Common base of the combat features: Combat tab, world only, gives its inputs back when turned off. */
    abstract static class CombatFeature implements ToggleFeature {
        public String category() { return "other"; }
        public String subcategory() { return "combat"; }
        public boolean requiresWorld() { return true; }
        public void onDisable() { Control.release(id()); }
    }

    // ---- hitboxes -----------------------------------------------------------------------------------------

    /**
     * Outlines targets and widens their hitbox for the crosshair only (Hooks.clientHitbox, GroundMixin); the server
     * still measures the real box. The outline shows the box the crosshair uses.
     */
    static final class Hitboxes extends CombatFeature implements WorldRenderer {
        final Setting<Double> margin = decimal("margin", .3, 0, 1);
        final Targets targets = new Targets(true, true, false);
        private final Setting<Boolean> outline = bool("outline", true);
        public String id() { return "hitboxes"; }
        public List<Setting<?>> settings() {
            var out = new ArrayList<Setting<?>>(List.of(margin, outline));
            out.addAll(targets.settings());
            return out;
        }
        public void onEnable() { hitboxes = this; }
        public void onDisable() { super.onDisable(); if (hitboxes == this) hitboxes = null; }
        public void renderWorld(WorldRenderContext ctx) {
            var client = MinecraftClient.getInstance();
            if (!outline.get() || client.player == null) return;
            var boxes = new ArrayList<Box>();
            for (var e : client.world.getOtherEntities(client.player, client.player.getBoundingBox().expand(16), targets::test))
                boxes.add(e.getBoundingBox().expand(Hooks.clientHitbox.applyAsDouble(e)));
            Draw.outlines(ctx, boxes, 0xFFAFA4, false, id());
        }
    }

    // ---- kill aura ----------------------------------------------------------------------------------------

    /**
     * Attacks the nearest allowed target, or with Group attack every allowed target in range, nearest first, when the
     * attack cooldown has recovered.
     * Range is measured as the server measures it (onPlayerInteractEntity: eyes to the target's box, under 6 blocks).
     * Each attack is the vanilla pair, an interact-entity attack packet then a swing. The server's PlayerEntity.attack
     * resets the cooldown at every attack, so the second and later targets of a group see a cooldown of about half a
     * tick: they take about 20% damage (0.2 + 0.8 * progress squared) and get no critical hit, sweep or sprint knockback.
     */
    static final class KillAura extends CombatFeature implements WorldRenderer {
        /** Most targets one group attack sends; keeps the burst of packets in one tick bounded. */
        private static final int GROUP_LIMIT = 32;
        private final Setting<Double> range = decimal("range", 3.5, 1, SERVER_REACH);
        private final Setting<Double> cooldown = decimal("min_cooldown", .95, .5, 1);
        private final Setting<Boolean> group = bool("group_attack", false);
        private final Setting<Boolean> rotate = bool("rotate", true), weapon = bool("weapon_only", true);
        private final Targets targets = new Targets(false, true, false);
        /** Entity types Interaction guard refused to let it attack, skipped until refusedUntil. */
        private final Set<EntityType<?>> refused = new HashSet<>();
        private long refusedUntil;
        private List<LivingEntity> shown = List.of();
        public String id() { return "kill_aura"; }
        public List<Setting<?>> settings() {
            var out = new ArrayList<Setting<?>>(List.of(range, cooldown, group, rotate, weapon));
            out.addAll(targets.settings());
            return out;
        }
        public void tick() {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            if (Util.getMeasuringTimeMs() >= refusedUntil) refused.clear();
            shown = player == null ? List.of() : targets.within(range.get(), e -> !refused.contains(e.getType()), group.get() ? GROUP_LIMIT : 1);
            if (shown.isEmpty() || client.interactionManager == null || paused(client)) { Control.release(id()); return; }
            var held = player.getMainHandStack().getItem();
            if (weapon.get() && !(held instanceof SwordItem || held instanceof AxeItem || held instanceof TridentItem)) return;
            // PlayerEntity.attack scales damage by the cooldown the server counts; the client counts the same ticks.
            if (player.getAttackCooldownProgress(.5f) < cooldown.get() || player.isUsingItem()) return;
            // Interaction guard would cancel an attack before it is sent (InteractionGuardMixin): skip the type
            // instead of swinging at it every tick.
            var hits = new ArrayList<LivingEntity>();
            for (var e : shown) {
                if (Protection.denyAttack(e)) {
                    refused.add(e.getType());
                    refusedUntil = Util.getMeasuringTimeMs() + REFUSED_MS;
                } else hits.add(e);
            }
            if (hits.isEmpty()) return;
            if (rotate.get()) {
                if (!Control.claim(id(), Control.Input.ROTATION, Control.Input.ATTACK)) return;
                // One facing for the whole group: the server uses it only for knockback direction (PlayerEntity.attack).
                face(player, closest(hits.get(0).getBoundingBox(), player.getEyePos()));
                syncLook(player);
            } else if (!Control.claim(id(), Control.Input.ATTACK)) return;
            for (var e : hits) {
                client.interactionManager.attackEntity(player, e);
                player.swingHand(Hand.MAIN_HAND);
            }
        }
        public void onDisable() { super.onDisable(); shown = List.of(); refused.clear(); }
        public void renderWorld(WorldRenderContext ctx) {
            if (!shown.isEmpty()) Draw.outlines(ctx, shown.stream().map(e -> e.getBoundingBox().expand(.05)).toList(), 0xFF6B6B, false, id());
        }
    }

    // ---- criticals ----------------------------------------------------------------------------------------

    /**
     * Sends a tiny hop before each attack on the ground, so the server records a fall and makes the hit critical
     * (PlayerEntity.attack wants fallDistance above 0 and the player off the ground), then lands right after it.
     */
    static final class Criticals extends CombatFeature {
        /** Hop height: the server records a fall this size, far too small to hurt (LivingEntity.computeFallDamage). */
        private static final double HOP = .0625;
        private final Setting<Boolean> fullOnly = bool("full_cooldown_only", true);
        /** A hop was sent without a landing yet: the server thinks the player is in the air. */
        private boolean airborne;
        public String id() { return "criticals"; }
        public List<Setting<?>> settings() { return List.of(fullOnly); }
        public void onEnable() { criticals = this; }
        /** Fallback landing when the attack after a hop was cancelled (Interaction guard), so afterAttack never ran. */
        public void tick() { land(); }
        public void onDisable() { land(); super.onDisable(); if (criticals == this) criticals = null; }

        void apply(Entity target) {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            if (player == null || client.world == null || client.getNetworkHandler() == null || !(target instanceof LivingEntity)) return;
            // The other conditions PlayerEntity.attack sets for a critical hit; no hop when one fails anyway.
            if (!player.isOnGround() || player.isTouchingWater() || player.isInLava() || player.isClimbing() || player.hasVehicle()
                    || player.hasStatusEffect(StatusEffects.BLINDNESS) || player.isSprinting() || player.isSpectator()) return;
            if (fullOnly.get() && player.getAttackCooldownProgress(.5f) < .9f) return;
            // ServerPlayNetworkHandler.onPlayerMove sets the player back when the raised box would enter a block.
            if (!client.world.isSpaceEmpty(player, player.getBoundingBox().offset(0, HOP, 0))) return;
            double x = player.getX(), y = player.getY(), z = player.getZ();
            var network = client.getNetworkHandler();
            // Rising off the ground counts as a jump on the server (onPlayerMove calls jump): a jump statistic and
            // the hunger of one jump per critical hit.
            network.sendPacket(new PlayerMoveC2SPacket.PositionAndOnGround(x, y + HOP, z, false));
            network.sendPacket(new PlayerMoveC2SPacket.PositionAndOnGround(x, y, z, false));
            airborne = true;
        }

        /**
         * Tells the server the player stands on the ground again. Vanilla sends nothing while a player stands still
         * (ClientPlayerEntity.sendMovementPackets), so the server would keep the hop's airborne state for up to a
         * second and mine five times slower meanwhile (PlayerEntity.getBlockBreakingSpeed).
         */
        void land() {
            if (!airborne) return;
            airborne = false;
            var client = MinecraftClient.getInstance();
            var player = client.player;
            if (player != null && client.getNetworkHandler() != null && player.isOnGround())
                client.getNetworkHandler().sendPacket(new PlayerMoveC2SPacket.OnGroundOnly(true));
        }
    }

    // ---- aim assist ---------------------------------------------------------------------------------------

    /**
     * Aim assist (id bow_aimbot, named Bow aim before 2.0): turns the player toward a target that what they hold can
     * hit, with the exact vanilla flight simulated (Aim). Bow and trident are aimed every tick while drawn; a charged
     * crossbow and the thrown items are aimed in the use itself (beforeUse), so the facing that goes out with the use
     * packet (ClientPlayerInteractionManager.interactItem) is the aimed one. Optionally releases a full draw.
     *
     * Target choice: every allowed entity in range is a candidate, and the first one in order (nearest, or nearest to
     * the crosshair) whose shot can reach it without a block in the way is taken. The old version took the nearest
     * entity and then tested sight to that one only, so with many entities around the nearest was nearly always
     * behind a wall, fence or mob and nothing was aimed at at all. A tick solves at most SOLVES_PER_TICK candidates,
     * a candidate that failed is not tried again for RETRY_TICKS, and a target that works stays locked while it does.
     */
    static final class AimAssist extends CombatFeature implements WorldRenderer {
        /** Candidates solved and checked against blocks in one tick: a few raycast sweeps at most. */
        private static final int SOLVES_PER_TICK = 6;
        /** Ticks before a candidate that could not be hit is tried again. */
        private static final int RETRY_TICKS = 5;
        /** Ticks the client's picture of an entity trails the server's: its position steps over 3 ticks (LivingEntity.lerpPosAndRotation). */
        private static final double INTERPOLATION_LAG = 1.5;
        /** Longest time the target's motion is extended for; erratic movers stray from a straight line after that. */
        private static final double LEAD_LIMIT = 60;
        /** Longest vertical lead of an airborne walker: it lands soon, and where is not known. */
        private static final int FALL_LIMIT = 15;
        /** Samples kept per target and the longest span velocity is taken over, in ticks. */
        private static final int SAMPLES = 8, SPAN = 6;

        private final Setting<Double> range = decimal("range", 48, 8, 128);
        private final Setting<String> priority = choice("priority", "distance", "distance", "crosshair");
        private final Setting<Boolean> release = bool("auto_release", false);
        /** One switch per item; the crossbow's also covers a firework rocket loaded in it. */
        private final Map<Aim.Kind, Setting<Boolean>> items = new LinkedHashMap<>();
        private final Targets targets = new Targets(true, true, false);

        /** What the held item would launch: kind, speed, simulated flight time, and whether it is aimed while drawn. */
        private record Launch(Aim.Kind kind, double speed, int maxTicks, boolean charged) {}
        /** The target a launch can hit, and the aim. */
        private record Lock(LivingEntity target, Aim.Plan aim) {}

        /** Recent centres of one entity, one per tick, to estimate its velocity: many entities' velocity is not synced. */
        private static final class Track {
            final List<Vec3d> samples = new ArrayList<>();
            long last;
            void add(Vec3d p, long tick) {
                if (last != tick - 1) samples.clear();
                if (samples.size() == SAMPLES) samples.remove(0);
                samples.add(p);
                last = tick;
            }
            /** Blocks per tick over the last SPAN ticks, or null without history. Capped, so a teleport does not fling the aim. */
            Vec3d velocity() {
                int n = samples.size();
                if (n < 2) return null;
                int span = Math.min(n - 1, SPAN);
                Vec3d v = samples.get(n - 1).subtract(samples.get(n - 1 - span)).multiply(1.0 / span);
                return v.lengthSquared() > 2.25 ? v.normalize().multiply(1.5) : v;
            }
        }

        private long tick;
        private final Map<Integer, Track> tracks = new HashMap<>();
        /** Candidates that could not be hit, by entity id, with the tick they may be tried again. */
        private final Map<Integer, Long> failed = new HashMap<>();
        private int lockedId = -1;
        private List<LivingEntity> candidates = List.of();
        private long candidatesTick = -1;
        /** Result of this tick's solve for one launch, shared by the tick and the use hook. */
        private Launch cachedFor;
        private long cachedTick = -1;
        private Lock cached;
        private final Map<Long, Boolean> water = new HashMap<>();
        private LivingEntity shown, unreachable;
        /** This tick set the facing; a release before the next tick sends it first (beforeRelease). */
        boolean aiming;

        AimAssist() {
            items.put(Aim.Kind.BOW, bool("bow", true));
            items.put(Aim.Kind.CROSSBOW, bool("crossbow", true));
            items.put(Aim.Kind.TRIDENT, bool("trident", true));
            items.put(Aim.Kind.SNOWBALL, bool("snowball", false));
            items.put(Aim.Kind.EGG, bool("egg", false));
            items.put(Aim.Kind.ENDER_PEARL, bool("ender_pearl", false));
            items.put(Aim.Kind.POTION, bool("potion", false));
            items.put(Aim.Kind.EXPERIENCE_BOTTLE, bool("experience_bottle", false));
        }

        public String id() { return "bow_aimbot"; }
        public List<Setting<?>> settings() {
            var out = new ArrayList<Setting<?>>(List.of(range, priority, release));
            out.addAll(items.values());
            out.addAll(targets.settings());
            return out;
        }
        public void onEnable() { aimbot = this; }
        public void onDisable() {
            super.onDisable();
            forget();
            shown = unreachable = null;
            aiming = false;
            if (aimbot == this) aimbot = null;
        }

        private void forget() {
            tracks.clear();
            failed.clear();
            lockedId = -1;
            candidates = List.of();
            candidatesTick = cachedTick = -1;
            cached = null;
            cachedFor = null;
        }

        private boolean enabled(Aim.Kind kind) { return items.get(kind == Aim.Kind.ROCKET ? Aim.Kind.CROSSBOW : kind).get(); }

        /**
         * What a stack would launch, or null: the item is off, has nothing to launch or is not a projectile item.
         * used is the draw time of an item being used and -1 when it is not; a bow and a trident only count while drawn,
         * since they leave on the release.
         */
        private Launch launchOf(ItemStack stack, int used) {
            Item item = stack.getItem();
            if (item instanceof BowItem) {
                // BowItem.onStoppedUsing shoots nothing below 0.1 pull; the speed is pull * 3.
                float pull = BowItem.getPullProgress(used);
                return used < 0 || pull < .1f || !enabled(Aim.Kind.BOW) ? null : new Launch(Aim.Kind.BOW, pull * Aim.Kind.BOW.speed, 200, true);
            }
            if (item instanceof TridentItem) {
                // TridentItem.onStoppedUsing: with Riptide the player is launched and no trident leaves.
                boolean throwable = net.minecraft.enchantment.EnchantmentHelper.getRiptide(stack) <= 0;
                return used < 0 || !throwable || !enabled(Aim.Kind.TRIDENT) ? null : new Launch(Aim.Kind.TRIDENT, Aim.Kind.TRIDENT.speed, 200, true);
            }
            if (item instanceof CrossbowItem) {
                if (!CrossbowItem.isCharged(stack)) return null;
                if (!CrossbowItem.hasProjectile(stack, Items.FIREWORK_ROCKET)) {
                    return enabled(Aim.Kind.CROSSBOW) ? new Launch(Aim.Kind.CROSSBOW, Aim.Kind.CROSSBOW.speed, 200, false) : null;
                }
                // FireworkRocketEntity: lifeTime is 10 * (1 + Flight) plus a random 0 to 11 ticks; only the sure part counts.
                return enabled(Aim.Kind.ROCKET) ? new Launch(Aim.Kind.ROCKET, Aim.Kind.ROCKET.speed, 10 * (1 + rocketFlight(stack)), false) : null;
            }
            Aim.Kind thrown = item instanceof SnowballItem ? Aim.Kind.SNOWBALL
                    : item instanceof EggItem ? Aim.Kind.EGG
                    : item instanceof EnderPearlItem ? Aim.Kind.ENDER_PEARL
                    : item instanceof ThrowablePotionItem ? Aim.Kind.POTION
                    : item instanceof ExperienceBottleItem ? Aim.Kind.EXPERIENCE_BOTTLE : null;
            return thrown == null || !enabled(thrown) ? null : new Launch(thrown, thrown.speed, 200, false);
        }

        /** Flight duration of the first firework rocket loaded in a crossbow (CrossbowItem keeps them in ChargedProjectiles). */
        private static int rocketFlight(ItemStack crossbow) {
            var nbt = crossbow.getNbt();
            if (nbt == null) return 1;
            var list = nbt.getList("ChargedProjectiles", NbtElement.COMPOUND_TYPE);
            for (int i = 0; i < list.size(); i++) {
                ItemStack s = ItemStack.fromNbt(list.getCompound(i));
                if (s.isOf(Items.FIREWORK_ROCKET)) return Math.max(0, s.getSubNbt("Fireworks") == null ? 0 : s.getSubNbt("Fireworks").getByte("Flight"));
            }
            return 0;
        }

        /** The launch to aim for this tick: what is drawn, else what a use would send from either hand. */
        private Launch current(ClientPlayerEntity player) {
            if (player.isUsingItem()) return launchOf(player.getActiveItem(), player.getItemUseTime());
            for (Hand hand : Hand.values()) {
                Launch l = launchOf(player.getStackInHand(hand), -1);
                if (l != null && !l.charged()) return l;
            }
            return null;
        }

        public void tick() {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            tick++;
            shown = unreachable = null;
            aiming = false;
            Launch launch = player == null || client.world == null ? null : current(player);
            if (launch == null) {
                forget();
                Control.release(id());
                return;
            }
            Lock lock = lock(client, player, launch);
            shown = lock == null ? null : lock.target();
            if (!launch.charged() || lock == null) { Control.release(id()); return; }
            if (!Control.claim(id(), Control.Input.ROTATION)) return;
            player.setYaw(lock.aim().yaw());
            player.setPitch(lock.aim().pitch());
            aiming = true;
            // The server counts the draw from when the use packet reached it, up to a tick behind the client, so
            // wait one tick past the needed draw (a bow's full 20, a trident's 10) for a full power shot.
            // beforeRelease sends the facing first.
            int needed = launch.kind() == Aim.Kind.BOW ? 20 : 10;
            if (release.get() && player.getItemUseTime() > needed && client.interactionManager != null) client.interactionManager.stopUsingItem(player);
        }

        /** The use hook: turns for a charged crossbow or a thrown item just before its use packet is built. */
        void aimForUse(MinecraftClient client, ClientPlayerEntity player, Hand hand) {
            if (client.world == null || player.isUsingItem() || player.isSpectator() || Sequences.active()) return;
            var stack = player.getStackInHand(hand);
            // The server ignores a use while the item cools down (ServerPlayerInteractionManager.interactItem).
            if (player.getItemCooldownManager().isCoolingDown(stack.getItem())) return;
            Launch launch = launchOf(stack, -1);
            if (launch == null || launch.charged()) return;
            Lock lock = lock(client, player, launch);
            if (lock == null || !Control.claim(id(), Control.Input.ROTATION)) return;
            player.setYaw(lock.aim().yaw());
            player.setPitch(lock.aim().pitch());
        }

        /** The target and aim for a launch, shared within a tick, or null when no candidate can be hit. */
        private Lock lock(MinecraftClient client, ClientPlayerEntity player, Launch launch) {
            if (cachedTick == tick && launch.equals(cachedFor)) return cached;
            Lock result = null;
            var list = candidates(client, player);
            var order = new ArrayList<>(list);
            if (priority.get().equals("crosshair")) {
                Vec3d look = player.getRotationVec(1), eye = player.getEyePos();
                order.sort(Comparator.comparingDouble(e -> -look.dotProduct(e.getBoundingBox().getCenter().subtract(eye).normalize())));
            } else if (lockedId >= 0) {
                // Keep a target that still works: moving it to the front costs one solve.
                for (int i = 0; i < order.size(); i++)
                    if (order.get(i).getId() == lockedId) { order.add(0, order.remove(i)); break; }
            }
            int solves = 0;
            for (var e : order) {
                if (failed.getOrDefault(e.getId(), 0L) > tick) continue;
                if (solves++ >= SOLVES_PER_TICK) break;
                var aim = solve(client, player, launch, e);
                if (aim != null) { result = new Lock(e, aim); break; }
                failed.put(e.getId(), tick + RETRY_TICKS);
                if (unreachable == null) unreachable = e;
            }
            lockedId = result == null ? -1 : result.target().getId();
            cachedFor = launch;
            cachedTick = tick;
            cached = result;
            return result;
        }

        /** Allowed entities in range, nearest first; their tracks are updated once per tick, whether or not they get solved. */
        private List<LivingEntity> candidates(MinecraftClient client, ClientPlayerEntity player) {
            if (candidatesTick == tick) return candidates;
            candidatesTick = tick;
            water.clear();
            failed.values().removeIf(until -> until <= tick);
            candidates = targets.within(range.get(), e -> true, Integer.MAX_VALUE);
            var seen = new HashSet<Integer>();
            for (var e : candidates) {
                seen.add(e.getId());
                tracks.computeIfAbsent(e.getId(), id -> new Track()).add(e.getBoundingBox().getCenter(), tick);
            }
            tracks.keySet().retainAll(seen);
            return candidates;
        }

        /**
         * Solves the aim at one entity and checks that the projectile's path meets no block before it. Null when
         * the entity is out of reach, not hittable in the flight time, or shielded by a block.
         */
        private Aim.Plan solve(MinecraftClient client, ClientPlayerEntity player, Launch launch, LivingEntity e) {
            var box = e.getBoundingBox();
            Vec3d center = box.getCenter(), v = tracks.containsKey(e.getId()) ? tracks.get(e.getId()).velocity() : null;
            // Without history, take whatever velocity the server did send.
            if (v == null) v = e.getVelocity();
            final Vec3d velocity = v;
            var handler = client.getNetworkHandler();
            var entry = handler == null ? null : handler.getPlayerListEntry(player.getUuid());
            // What the client shows is INTERPOLATION_LAG behind the server, and the shot arrives one round trip after.
            final double lag = INTERPOLATION_LAG + Math.min(8, entry == null ? 0 : entry.getLatency() / 50.0);
            boolean grounded = e.isOnGround();
            boolean flier = e instanceof FlyingEntity || e instanceof BatEntity || e instanceof Flutterer || e instanceof VexEntity
                    || e instanceof BlazeEntity || e instanceof EnderDragonEntity || e.hasNoGravity() || e.isTouchingWater() || e.isInLava();
            // An airborne walker falls the way LivingEntity.travel moves it: gravity 0.08, then drag 0.98.
            final double[] fall = new double[FALL_LIMIT + 1];
            double vy = velocity.y;
            for (int i = 1; i <= FALL_LIMIT; i++) { vy = (vy - .08) * .98; fall[i] = fall[i - 1] + vy; }
            Aim.Mover mover = t -> {
                double ahead = Math.min(t + lag, LEAD_LIMIT), y;
                if (grounded) y = center.y;
                else if (flier) y = center.y + velocity.y * ahead;
                else {
                    double f = Math.min(ahead, FALL_LIMIT);
                    int i = (int) f;
                    y = center.y + fall[i] + (i < FALL_LIMIT ? (fall[i + 1] - fall[i]) * (f - i) : 0);
                }
                return new Aim.Vec(center.x + velocity.x * ahead, y, center.z + velocity.z * ahead);
            };
            // ProjectileEntity.setVelocity adds the shooter's velocity, and the shooter is the server's player: the
            // server never integrates the client's walking (onPlayerMove only moves the player), so nothing sideways is
            // inherited, but a jump or fall the server tracks (jump(), LivingEntity.travel) gives its vertical speed,
            // which only counts while airborne.
            Aim.Vec inherit = new Aim.Vec(0, player.isOnGround() ? 0 : player.getVelocity().y, 0);
            Vec3d eye = player.getEyePos();
            var world = client.world;
            Aim.Plan plan = Aim.solve(launch.kind(), launch.speed(), launch.maxTicks(), new Aim.Vec(eye.x, eye.y, eye.z), inherit, mover,
                    (box.maxX - box.minX) / 2, (box.maxY - box.minY) / 2, .3,
                    (x, y, z) -> water.computeIfAbsent(BlockPos.asLong(MathHelper.floor(x), MathHelper.floor(y), MathHelper.floor(z)),
                            k -> world.getFluidState(BlockPos.ofFloored(x, y, z)).isIn(FluidTags.WATER)));
            if (plan == null) return null;
            // The projectile ray-casts its path against block collision shapes, ignoring fluids (PersistentProjectileEntity.tick).
            var path = plan.path();
            for (int i = 1; i < path.size(); i++) {
                var a = path.get(i - 1);
                var b = path.get(i);
                var hit = world.raycast(new RaycastContext(new Vec3d(a.x(), a.y(), a.z()), new Vec3d(b.x(), b.y(), b.z()),
                        RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, player));
                if (hit.getType() != HitResult.Type.MISS) return null;
            }
            return plan;
        }

        public void renderWorld(WorldRenderContext ctx) {
            if (shown != null) Draw.outlines(ctx, List.of(shown.getBoundingBox().expand(.05)), 0xE2C28A, true, id());
            // The nearest one that could not be hit, so a target that never gets locked is not a mystery.
            else if (unreachable != null) Draw.outlines(ctx, List.of(unreachable.getBoundingBox().expand(.05)), 0x8A8A8A, true, id());
        }
    }

    // ---- explosives ---------------------------------------------------------------------------------------

    /** An explosion this client set off: when its damage must show in the player's health, and its estimate. */
    private record Blast(long until, float self) {}
    /** Explosions whose self damage the client's health may not show yet, shared by the three auras. */
    private static final List<Blast> BLASTS = new ArrayList<>();

    /** Estimated self damage of recent explosions that the client's health may not show yet. */
    static float inFlight() {
        long now = Util.getMeasuringTimeMs();
        BLASTS.removeIf(b -> b.until() <= now);
        float sum = 0;
        for (var b : BLASTS) sum += b.self();
        return sum;
    }

    /** Remembers an explosion just set off until the server's health update can have arrived. */
    static void blast(float self) { BLASTS.add(new Blast(Util.getMeasuringTimeMs() + answerMs(), self)); }

    /** Estimated damage of an explosion at center to an entity, following vanilla 1.20.4 rules. */
    static float damage(Vec3d center, float power, LivingEntity entity) {
        var world = MinecraftClient.getInstance().world;
        double q = power * 2, w = Math.sqrt(entity.squaredDistanceTo(center)) / q;
        if (w > 1) return 0;
        double impact = (1 - w) * Explosion.getExposure(center, entity);
        float raw = (float) ((impact * impact + impact) / 2 * 7 * q + 1);
        if (entity instanceof PlayerEntity && world != null) {
            var diff = world.getDifficulty();
            if (diff == Difficulty.PEACEFUL) raw = 0;
            else if (diff == Difficulty.EASY) raw = Math.min(raw / 2 + 1, raw);
            else if (diff == Difficulty.HARD) raw *= 1.5f;
        }
        float left = DamageUtil.getDamageLeft(raw, entity.getArmor(), (float) entity.getAttributeValue(EntityAttributes.GENERIC_ARMOR_TOUGHNESS));
        var resist = entity.getStatusEffect(StatusEffects.RESISTANCE);
        if (resist != null) left *= Math.max(0, 1 - .2f * (resist.getAmplifier() + 1));
        if (world != null) {
            int prot = net.minecraft.enchantment.EnchantmentHelper.getProtectionAmount(entity.getArmorItems(), world.getDamageSources().explosion(null, null));
            left = DamageUtil.getInflictedDamage(left, prot);
        }
        return Math.max(0, left);
    }

    /** Shared settings, pacing and safety rules of the three explosive auras. */
    abstract static class Explosive extends CombatFeature implements WorldRenderer {
        final Setting<Double> targetRange = decimal("target_range", 10, 3, 16);
        final Setting<Double> minDamage = decimal("min_damage", 6, 0, 36);
        final Setting<Double> maxSelf = decimal("max_self_damage", 6, 0, 36);
        /**
         * Shortest time between two actions (Pace). Client ticks are 50 ms apart and the server handles one tick's
         * packets in order, so what an interval under 50 ms allows depends on the aura; see CrystalAura and BlockAura.
         */
        final Setting<Integer> delay = millis("delay_ms", 200, 0, 1000).ticks("delay");
        final Targets targets = new Targets(true, false, false);
        final Pace pace = new Pace();
        /** Until when a click or attack refused by Interaction guard keeps the aura idle. */
        private long refusedUntil;
        BlockPos shown;
        abstract float power();
        List<Setting<?>> extra() { return List.of(); }
        /** Forgets actions still waiting for the server's answer. */
        void forget() {}
        public List<Setting<?>> settings() {
            var out = new ArrayList<Setting<?>>(List.of(targetRange, minDamage, maxSelf, delay));
            out.addAll(extra());
            out.addAll(targets.settings());
            return out;
        }

        /**
         * The target to act on this tick, or null after giving the inputs back when the aura must stand by. A slot
         * switch would end any item use (onUpdateSelectedSlot clears the active item), so item use waits too.
         */
        LivingEntity opponent(MinecraftClient client) {
            var player = client.player;
            LivingEntity target = null;
            if (player != null && client.interactionManager != null && client.world != null && works(client) && !paused(client)
                    && !player.isUsingItem() && !blocked(player) && Util.getMeasuringTimeMs() >= refusedUntil)
                target = targets.nearest(targetRange.get());
            if (target == null) { Control.release(id()); shown = null; }
            return target;
        }
        /** Whether this dimension lets the aura's explosion happen at all. */
        boolean works(MinecraftClient client) { return true; }
        /** Further reasons to stand by. */
        boolean blocked(ClientPlayerEntity player) { return false; }
        /** Interaction guard refused one of the aura's clicks or attacks: stay idle for REFUSED_MS. */
        void refuse() { refusedUntil = Util.getMeasuringTimeMs() + REFUSED_MS; }

        /**
         * Self and target damage of an explosion at center, or null when it would hurt the player more than the
         * limit, would leave one health point or less together with explosions still on their way, or is too weak.
         */
        float[] assess(Vec3d center, LivingEntity target) {
            var self = MinecraftClient.getInstance().player;
            if (self == null) return null;
            float own = damage(center, power(), self);
            if (own > maxSelf.get() || own + inFlight() >= self.getHealth() + self.getAbsorptionAmount() - 1) return null;
            float dealt = damage(center, power(), target);
            return dealt >= minDamage.get() ? new float[]{own, dealt} : null;
        }

        /** Block positions around the target that the server lets the player click, nearest to the target first. */
        List<BlockPos> around(LivingEntity target, int r) {
            var out = new ArrayList<BlockPos>();
            for (var pos : BlockPos.iterateOutwards(target.getBlockPos(), r, r, r))
                if (canClick(pos)) out.add(pos.toImmutable());
            return out;
        }

        public void renderWorld(WorldRenderContext ctx) {
            if (shown != null) Draw.outlines(ctx, List.of(new Box(shown)), 0xFF6B6B, true, id());
        }
        public void onEnable() { pace.reset(); }
        public void onDisable() { super.onDisable(); shown = null; pace.reset(); forget(); }
    }

    /**
     * Breaks end crystals that hurt a target enough and places new ones on obsidian or bedrock next to it.
     * An attack names the crystal's entity id, so a crystal can only be broken once the server has sent it: a
     * placed crystal breaks a round trip later at the earliest. A tick holds at most one break and one placement,
     * because a second explosion in the same tick adds only what it deals beyond the first to the same target
     * (LivingEntity.damage, for ten ticks after a hit); below 50 ms the two share a tick, the placement after the break.
     * Nothing is tried twice on the same crystal or base before the server can have answered (answerMs).
     */
    static final class CrystalAura extends Explosive {
        private final Setting<Boolean> place = bool("place", true), breakIt = bool("break", true);
        /** Crystals attacked (by entity id) and bases placed on, each with the time a retry is allowed. */
        private final Map<Integer, Long> hit = new HashMap<>();
        private final Map<BlockPos, Long> placed = new HashMap<>();
        public String id() { return "crystal_aura"; }
        float power() { return 6; }
        List<Setting<?>> extra() { return List.of(place, breakIt); }
        void forget() { hit.clear(); placed.clear(); }

        public void tick() {
            var client = MinecraftClient.getInstance();
            var target = opponent(client);
            if (target == null) return;
            settle(client);
            int due = pace.due(delay.get(), 2);
            if (due == 0) return;
            if (!Control.claim(id(), Control.Input.SLOT, Control.Input.USE, Control.Input.ATTACK)) { pace.reset(); return; }
            var player = client.player;
            int done = breakIt.get() && breakBest(client, player, target) ? 1 : 0;
            if (done < due && place.get() && placeBest(client, player, target)) done++;
            // Nothing to do: keep the turn for the next tick and leave the inputs to other features meanwhile.
            if (done == 0) { pace.reset(); Control.release(id()); }
        }

        /** Drops entries the client has seen settle (the placed crystal appeared) or whose answer is overdue. */
        private void settle(MinecraftClient client) {
            long now = Util.getMeasuringTimeMs();
            hit.values().removeIf(until -> until <= now);
            placed.entrySet().removeIf(e -> e.getValue() <= now || !client.world.getEntitiesByClass(EndCrystalEntity.class,
                    new Box(e.getKey().up()), c -> c.getBlockPos().equals(e.getKey().up())).isEmpty());
        }

        /** Attacks the crystal in reach that hurts the target most within the safety rules; true when it did. */
        private boolean breakBest(MinecraftClient client, ClientPlayerEntity player, LivingEntity target) {
            EndCrystalEntity best = null;
            float[] bestDamage = null;
            for (var crystal : client.world.getEntitiesByClass(EndCrystalEntity.class, player.getBoundingBox().expand(SERVER_REACH), Entity::isAlive)) {
                if (hit.containsKey(crystal.getId()) || !canHit(crystal)) continue;
                float[] d = assess(crystal.getPos(), target);
                if (d != null && (bestDamage == null || d[1] > bestDamage[1])) { best = crystal; bestDamage = d; }
            }
            if (best == null) return false;
            // Interaction guard would cancel the attack before it is sent (InteractionGuardMixin).
            if (Protection.denyAttack(best)) { refuse(); return false; }
            client.interactionManager.attackEntity(player, best);
            player.swingHand(Hand.MAIN_HAND);
            hit.put(best.getId(), Util.getMeasuringTimeMs() + answerMs());
            blast(bestDamage[0]);
            shown = best.getBlockPos().down();
            return true;
        }

        /** Places a crystal on the free base nearest the target that passes the safety rules; true when it sent one. */
        private boolean placeBest(MinecraftClient client, ClientPlayerEntity player, LivingEntity target) {
            Predicate<ItemStack> crystal = s -> s.isOf(Items.END_CRYSTAL);
            if (!has(crystal)) return false;
            var world = client.world;
            for (var base : around(target, 3)) {
                var state = world.getBlockState(base);
                if (!state.isOf(Blocks.OBSIDIAN) && !state.isOf(Blocks.BEDROCK)) continue;
                var up = base.up();
                if (placed.containsKey(base) || !world.isAir(up) || !world.getWorldBorder().contains(base)) continue;
                // EndCrystalItem.useOnBlock wants the two blocks above the base free of entities. A crystal attacked
                // already is gone on the server when this click arrives; one placed but not shown yet is there.
                Box room = new Box(up.getX(), up.getY(), up.getZ(), up.getX() + 1, up.getY() + 2, up.getZ() + 1);
                if (!world.getOtherEntities(null, room, e -> !e.isSpectator()
                        && !(e instanceof EndCrystalEntity c && hit.containsKey(c.getId()))).isEmpty() || pending(room)) continue;
                float[] d = assess(Vec3d.ofBottomCenter(up), target);
                if (d == null) continue;
                var click = top(base, 1);
                if (Protection.denyUse(click)) { refuse(); return false; }
                int previous = player.getInventory().selectedSlot;
                Hand hand = take(crystal);
                if (hand == null) return false;
                // The packet goes out even when the client predicts a failure (the attacked crystal is still shown),
                // so the base is remembered either way.
                use(click, hand);
                restore(previous);
                placed.put(base, Util.getMeasuringTimeMs() + answerMs());
                shown = base;
                return true;
            }
            return false;
        }

        /** Whether a crystal placed but not shown yet stands in room: crystals are 2 x 2 x 2 around their base's top centre. */
        private boolean pending(Box room) {
            for (var p : placed.keySet())
                if (room.intersects(p.getX() - .5, p.getY() + 1, p.getZ() - .5, p.getX() + 1.5, p.getY() + 3, p.getZ() + 1.5)) return true;
            return false;
        }
    }

    /**
     * Bed and Anchor aura: each action places the block and sets it off in the same tick, which the server handles
     * in order. At most one action per tick, even below 50 ms, because a second explosion in the same tick adds only
     * what it deals beyond the first to the same target (LivingEntity.damage, for ten ticks after a hit). The next action
     * also waits until the server has shown the last explosion, since until then the client's view of the area
     * (floors, the target's place) is out of date.
     */
    abstract static class BlockAura extends Explosive {
        /** Where the last block was set off, and until when to wait for the server to show its explosion. */
        private BlockPos last;
        private long lastUntil;
        /** Whether a block state is this aura's block, still standing. */
        abstract boolean ours(BlockState state);
        /** Whether the items for one action are at hand. */
        abstract boolean stocked();
        /** Places and sets off a block on the first good spot around the target; true when it did. */
        abstract boolean cycle(MinecraftClient client, ClientPlayerEntity player, LivingEntity target);
        void forget() { last = null; }

        public void tick() {
            var client = MinecraftClient.getInstance();
            var target = opponent(client);
            if (target == null) return;
            if (!stocked()) { Control.release(id()); return; }
            if (waiting(client) || !pace.ready(delay.get())) return;
            if (!Control.claim(id(), Control.Input.SLOT, Control.Input.USE)) { pace.reset(); return; }
            // Nothing placed: keep the turn for the next tick and leave the inputs to other features meanwhile.
            if (!cycle(client, client.player, target)) { pace.reset(); Control.release(id()); }
        }

        private boolean waiting(MinecraftClient client) {
            if (last == null) return false;
            if (Util.getMeasuringTimeMs() < lastUntil && ours(client.world.getBlockState(last))) return true;
            last = null;
            return false;
        }

        /** Records a block just set off. */
        void fired(BlockPos pos, float self) {
            blast(self);
            last = pos;
            lastUntil = Util.getMeasuringTimeMs() + answerMs();
            shown = pos;
        }

        /** Whether the top of floor can be clicked to place on it: a full solid face whose block opens, toggles or sets off nothing. */
        static boolean floor(BlockPos floor) {
            var world = Act.mc().world;
            if (world == null || !canClick(floor)) return false;
            var state = world.getBlockState(floor);
            var block = state.getBlock();
            return state.isSideSolidFullSquare(world, floor, Direction.UP) && !(block instanceof BlockWithEntity)
                    && !(block instanceof RespawnAnchorBlock) && !Act.circuit(state) && state.createScreenHandlerFactory(world, floor) == null;
        }
    }

    /** Places a bed next to a target and sets it off at once; only where beds explode (nether and end). */
    static final class BedAura extends BlockAura {
        private static final Predicate<ItemStack> BED = s -> s.getItem() instanceof BedItem;
        public String id() { return "bed_aura"; }
        float power() { return 5; }
        /** BedBlock.onUse explodes only where beds do not work; elsewhere it lets the player sleep. */
        boolean works(MinecraftClient client) { return !client.world.getDimension().bedWorks(); }
        /** Sneaking with an item in hand makes ServerPlayerInteractionManager.interactBlock skip the bed and use the item. */
        boolean blocked(ClientPlayerEntity player) { return player.isSneaking(); }
        boolean ours(BlockState state) { return state.getBlock() instanceof BedBlock; }
        boolean stocked() { return has(BED); }

        boolean cycle(MinecraftClient client, ClientPlayerEntity player, LivingEntity target) {
            var world = client.world;
            Direction facing = player.getHorizontalFacing();
            BlockState shape = Blocks.RED_BED.getDefaultState().with(BedBlock.FACING, facing);
            for (var foot : around(target, 2)) {
                // BedBlock.getPlacementState puts the head on the side the player faces and wants it replaceable;
                // the foot must not collide with an entity (BlockItem.canPlace).
                var head = foot.offset(facing);
                if (!Act.replaceable(foot) || !Act.replaceable(head) || !floor(foot.down())
                        || !world.canPlace(shape, foot, ShapeContext.absent())) continue;
                // BedBlock.onUse removes both halves, then explodes at the head's centre: as if the spot were empty.
                float[] d = assess(Vec3d.ofCenter(head), target);
                if (d == null) continue;
                var place = top(foot.down(), 1);
                if (Protection.denyUse(place)) { refuse(); return false; }
                int previous = player.getInventory().selectedSlot;
                Hand hand = take(BED);
                if (hand == null) return false;
                // The server turns the bed the way it last saw the player face: send the current facing first.
                syncLook(player);
                use(place, hand);
                boolean ok = ours(world.getBlockState(foot));
                if (ok) {
                    var detonate = top(foot, .5);
                    // Interaction guard would cancel this click; the bed then stays where it is.
                    if (Protection.denyUse(detonate)) { refuse(); ok = false; }
                    else {
                        // Same tick: the server places the bed before it reads this click. Clicking with the bed hand
                        // means that if the bed were missing there, the click could only place another bed.
                        use(detonate, hand);
                        fired(foot, d[0]);
                    }
                }
                restore(previous);
                return ok;
            }
            return false;
        }
    }

    /** Places, charges and sets off a respawn anchor next to a target in one tick; only outside the nether. */
    static final class AnchorAura extends BlockAura {
        private static final Predicate<ItemStack> ANCHOR = s -> s.isOf(Items.RESPAWN_ANCHOR), GLOWSTONE = s -> s.isOf(Items.GLOWSTONE);
        public String id() { return "anchor_aura"; }
        float power() { return 5; }
        /** RespawnAnchorBlock.onUse explodes only where anchors do not work; in the nether it sets the spawn point. */
        boolean works(MinecraftClient client) { return !client.world.getDimension().respawnAnchorWorks(); }
        /**
         * Sneaking: see BedAura. With glowstone in the off hand, RespawnAnchorBlock.onUse ignores a main hand click
         * on a charged anchor, so it could not be set off.
         */
        boolean blocked(ClientPlayerEntity player) { return player.isSneaking() || GLOWSTONE.test(player.getOffHandStack()); }
        boolean ours(BlockState state) { return state.isOf(Blocks.RESPAWN_ANCHOR); }
        boolean stocked() { return Act.hotbar(ANCHOR) >= 0 && Act.hotbar(GLOWSTONE) >= 0; }

        boolean cycle(MinecraftClient client, ClientPlayerEntity player, LivingEntity target) {
            var world = client.world;
            for (var pos : around(target, 2)) {
                if (!Act.replaceable(pos) || !floor(pos.down())
                        || !world.canPlace(Blocks.RESPAWN_ANCHOR.getDefaultState(), pos, ShapeContext.absent())) continue;
                // RespawnAnchorBlock.explode removes the anchor, then explodes at its centre: as if the spot were empty.
                float[] d = assess(Vec3d.ofCenter(pos), target);
                if (d == null) continue;
                var place = top(pos.down(), 1);
                if (Protection.denyUse(place)) { refuse(); return false; }
                int anchor = Act.hotbar(ANCHOR), glowstone = Act.hotbar(GLOWSTONE), previous = player.getInventory().selectedSlot;
                if (anchor < 0 || glowstone < 0) return false;
                // Three clicks the server handles in order within one tick: place, charge, set off. Each goes on only
                // when the client's own prediction of the one before succeeded.
                Act.select(anchor);
                use(place, Hand.MAIN_HAND);
                var click = top(pos, 1);
                boolean ok = ours(world.getBlockState(pos));
                // Interaction guard would cancel the next clicks; the empty anchor then stays, harmless.
                if (ok && Protection.denyUse(click)) { refuse(); ok = false; }
                if (ok) {
                    Act.select(glowstone);
                    use(click, Hand.MAIN_HAND);
                    var state = world.getBlockState(pos);
                    ok = ours(state) && state.get(RespawnAnchorBlock.CHARGES) > 0;
                }
                if (ok) {
                    // Any item but glowstone sets a charged anchor off. The anchor slot (or the slot it emptied) is
                    // used, so if the server's anchor were missing or empty the click could only place another,
                    // uncharged anchor.
                    Act.select(anchor);
                    use(click, Hand.MAIN_HAND);
                    fired(pos, d[0]);
                }
                restore(previous);
                return ok;
            }
            return false;
        }
    }
}
