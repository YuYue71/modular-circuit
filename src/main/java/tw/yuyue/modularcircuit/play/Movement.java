package tw.yuyue.modularcircuit.play;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.MovementType;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.ElytraItem;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.ClientCommandC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.util.math.Vec3d;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.control.Control;
import tw.yuyue.modularcircuit.net.Hooks;
import static tw.yuyue.modularcircuit.api.Setting.*;

/**
 * 1.5.1 movement features, client-side only since 2.0, and the 2.0 No fall damage switch.
 * The server never sees what these do to the player's motion, so they follow what a vanilla server accepts:
 * client flight on a dedicated server needs allow-flight=true, or vanilla kicks the player for floating
 * (ServerPlayNetworkHandler.tick); singleplayer allows it. Fall damage that comes from motion the server did not
 * see is kept off through Safety while a feature moves the player, and server corrections pause them (Safety).
 * Depends on: Safety, Glide, Control, Protection.tell, Hooks (TridentItemMixin reads them).
 */
public final class Movement {
    private Movement() {}
    static TridentBoost boost;
    static DryRiptide dry;
    static Velocity velocity;
    static ElytraCruise cruise;
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger("Modular Circuit");

    public static void register(FeatureRegistrar r) {
        r.register(new Flight());
        r.register(new ElytraCruise());
        r.register(new TridentBoost());
        r.register(new DryRiptide());
        r.register(new Velocity());
        r.register(new NoFall());
        Hooks.clientDryRiptide = p -> dry != null && p == MinecraftClient.getInstance().player;
        Hooks.clientTridentBoost = p -> boost != null && p == MinecraftClient.getInstance().player ? boost.factor.get() : 1;
        Hooks.clientRiptideReleased = p -> {
            if (p != MinecraftClient.getInstance().player) return;
            var d = dry;
            boolean dryLaunch = d != null && !p.isTouchingWaterOrRain();
            // A launch this mod made stronger lands harder than vanilla: protect until the player is down. A launch
            // without water gets no protection (user decision); it is no stronger than one in rain.
            if (boost != null && boost.factor.get() != 1) Safety.untilLanding();
            // The cooldown is milliseconds; the item cooldown counts game ticks, rounded up so it never ends early.
            if (dryLaunch && d.cooldown.get() > 0) p.getItemCooldownManager().set(Items.TRIDENT, (d.cooldown.get() + 49) / 50);
        };
    }

    /**
     * The hover replacement for LivingEntity.travel (HoverMixin). Returns true when it moved the entity, so travel is
     * skipped; false leaves vanilla's physics alone, for every entity but the local player, whenever no hover session
     * runs and for the tick in which the session is over (ElytraCruise.act ends it at the end of that tick).
     */
    public static boolean hoverTravel(LivingEntity self, Vec3d input) {
        var c = cruise;
        if (c == null || c.session == null || self != c.session || c.hoverState(c.session).ends()) return false;
        var player = c.session;
        Vec3d v = c.hoverVelocity(player, input);
        player.fallDistance = 0;
        player.setVelocity(v);
        // A long move is split so each collision sweep covers a small box (Entity.move collects every block shape in it).
        int steps = Hover.steps(v.length());
        for (int i = 0; i < steps; i++) player.move(MovementType.SELF, v.multiply(1.0 / steps));
        player.updateLimbs(false);
        return true;
    }

    /** Features currently moving the player on the client; Safety counts setbacks only while one runs. */
    private static final Set<String> MOVING = new HashSet<>();
    static boolean moving() { return !MOVING.isEmpty(); }

    /**
     * Base of the movement features. They change the player's motion on the client alone, so one server correction
     * pauses the pushing ones briefly and repeated corrections stop all of them (Safety.setback).
     */
    abstract static class ClientMove implements ToggleFeature {
        public String category() { return "fixes"; }
        public boolean requiresWorld() { return true; }
        public void tick() {
            MOVING.add(id());
            // Repeated server corrections: stop moving the player, protect the way down.
            if (Safety.tripped()) { stop(); Safety.untilLanding(); return; }
            if (Safety.holding() && pushes()) return;
            act();
        }
        /** Whether act() writes velocity, which a server correction rejects; such features wait the correction out. */
        boolean pushes() { return true; }
        /** Runs every tick while on, unless the setback backoff holds it. */
        void act() {}
        /** Undoes what act() changed; runs on disable and every tick while tripped. */
        void stop() {}
        public void onDisable() {
            stop();
            MOVING.remove(id());
            Control.release(id());
        }
    }

    /**
     * Creative-style flight on the client (abilities.allowFlying). The server never confirms it and counts every
     * descent as falling, so Safety guards falls while this owns the abilities, and turned off in the air, until the
     * player is down again (the 1.x default of the removed fall_protection setting).
     */
    static final class Flight extends ClientMove {
        private final Setting<Double> speed = decimal("speed", .05, .01, .2);
        private final Setting<Boolean> start = bool("auto_start", true);
        private boolean started, owned, hinted;
        public String id() { return "flight"; }
        public List<Setting<?>> settings() { return List.of(speed, start); }
        boolean pushes() { return false; }
        void act() {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            if (player == null) return;
            var abilities = player.getAbilities();
            // The server never confirms this; reassert after every abilities packet.
            if (!abilities.allowFlying) abilities.allowFlying = true;
            abilities.setFlySpeed(speed.get().floatValue());
            owned = true;
            Safety.hold(id(), true);
            if (!hinted && !client.isInSingleplayer()) { hinted = true; Protection.tell("mc.ui.flight_client"); }
            if (start.get() && !started && !abilities.flying && !player.isFallFlying()) {
                abilities.flying = true;
                player.sendAbilitiesUpdate();
            }
            started = true;
        }
        void stop() {
            var player = MinecraftClient.getInstance().player;
            if (owned && player != null) {
                // Turned off in mid-air: the fall this flight left the player to is still guarded.
                if (!player.isOnGround()) Safety.untilLanding();
                var abilities = player.getAbilities();
                boolean native_ = player.isCreative() || player.isSpectator();
                abilities.allowFlying = native_;
                if (!native_ && abilities.flying) { abilities.flying = false; player.sendAbilitiesUpdate(); }
                abilities.setFlySpeed(.05f);
            }
            owned = false;
            started = false;
            hinted = false;
            Safety.hold(id(), false);
        }
    }

    /**
     * Steady glide in the look direction. While on it also flares glide touchdowns (Safety.flare) and guards the glide
     * against the server's own wall crash (Safety.guardCrash); 2.1.1: after such a crash the elytra deploys again by
     * itself (Safety.resume). The server runs a glide of its own that this cannot steer; see Glide.
     *
     * Hover (2.0): with the hover setting the elytra still glides on a remote server (others see a glide, the elytra wears
     * as in vanilla), but the client does not fly it: it holds the player in the air. A hover session starts when the local
     * player is fall flying with the hover on (the vanilla deploy, or the hover switched on mid-glide) and is client-side
     * state: it survives the server ending the glide. While it runs HoverMixin replaces LivingEntity.travel for the local
     * player, whatever the fall flying flag shows: the velocity is the pressed input times the hover speed (forward, back,
     * left and right along the yaw, jump up, sneak down; Hover.velocity), with no gravity and no slow fall, and fall
     * distance cleared. The session does not depend on the screen (open screens zero the input, so the player holds
     * still), on Control or on a server correction: when the player cannot steer (another feature owns the movement, a
     * Safety hold) the velocity is zero. It ends when the client really is on the ground, in water or lava, on a ladder,
     * riding, with flying abilities, as spectator, dead, without a usable elytra or at the stop durability, or when the
     * hover or the feature is switched off, and with a new player object (respawn, dimension change); ended in the air,
     * the way down is protected (Safety.untilLanding).
     * The server simulates the glide from the hover point every tick (ServerPlayNetworkHandler.tick, playerTick) and
     * restores the position: left alone it accelerates toward 1.64 blocks per tick along the look direction, flies into
     * walls (flyIntoWall) and stops when its move touches ground (LivingEntity.tickFallFlying, the glide flag clears).
     * So the session (1) predicts that crash every tick (Glide.kineticAhead, tracked by Glide.track, which goes on
     * through ticks without a glide) and reports the ground for the packet before it (Safety.crash): the server ends the
     * glide first and deals no damage; (2) deploys again at the end of the tick, after the move packet, when the client
     * sees no glide and is in the air: one on-ground-false packet so the server's own landing flag is gone, then
     * checkFallFlying and START_FALL_FLYING (Hover.redeploy, never while the glide runs; 2.1.1: not while the estimate
     * says the restarted glide would crash in its first ticks, Glide.crashOnRestart, for at most 40 ticks); (3) while the server's fall count
     * is unknown or high (a teleport, a fall before the deploy) and the player does not steer down, lifts the player for
     * one tick so the count is cleared and the landing reports that follow apply nothing (Safety.settleCount). Safety
     * holds its fall guard for the whole session.
     * Server limits (ServerPlayNetworkHandler.onPlayerMove): the glide limit applies, 300 squared blocks beyond the
     * server's velocity, so on a remote server server_limit keeps each move under 16 blocks; the client also stops at the
     * edge of loaded chunks (ClientPlayerEntity.tick, isPosLoaded), so very high speeds wait for chunks. A server that
     * does not allow flight kicks a player who floats in open air for 80 ticks (ServerPlayNetworkHandler.tick), but a
     * gliding player is not floating, so the re-deploy keeps the hover clear of it except for the ticks in between; no
     * evasion is added.
     * Singleplayer: the integrated server allows flight, so it never counts a player as floating (onPlayerMove: floating
     * needs isFlightEnabled false) and the hover needs no glide there. The session ends every glide the server runs with
     * a harmless landing report (Safety.endGlide) and never re-deploys: the estimate behind the crash prediction is
     * open-loop and drifts with each glide restart near a wall, so the guarded cycle stays only where a server needs it.
     */
    static final class ElytraCruise extends ClientMove {
        private final Setting<Double> speed = decimal("speed", 1.6, .2, 50), climb = decimal("climb", .7, .05, 50);
        /** 2.0: lands safely instead of gliding into the ground when the elytra is about to break. */
        private final Setting<Integer> durability = integer("min_durability", 10, 0, 100);
        /** 2.0: hover instead of gliding; see the class comment. */
        private final Setting<Boolean> hover = bool("hover", false);
        /** Hover speed in blocks per tick; server_limit keeps a remote server's packet limit in force. */
        private final Setting<Double> hoverSpeed = decimal("hover_speed", .5, .05, 50);
        /**
         * Remote servers only: keeps each tick's displacement under what a vanilla server accepts (ServerPlayNetworkHandler.onPlayerMove,
         * "moved too quickly": 300 squared blocks beyond the server velocity while fall flying, 100 otherwise, the 300 check
         * off with the gamerule disableElytraMovementCheck). Off uses the speeds as set. Never applies on an integrated server.
         */
        private final Setting<Boolean> serverLimit = bool("server_limit", true);
        /** 2.1: a double tap of jump while gliding folds the elytra (fold()); the window is the most time between the taps. */
        private final Setting<Boolean> foldTap = bool("double_jump_fold", true);
        private final Setting<Integer> foldWindow = millis("double_jump_ms", 300, 100, 1000);
        /** Ticks fold() keeps trying to end the server's glide after a double tap; 0 when no fold is pending. */
        private static final int FOLD_TICKS = 20;
        private int folding;
        /** Jump key state of the last tick and System.nanoTime of the last tap that counted, 0 when none waits for a second. */
        private boolean jumpWas;
        private long tapNanos;
        /** Id Safety knows the hover's fall guard by. */
        private static final String HOLD = "elytra_cruise_hover";
        private boolean warnedWear, gliding;
        /** The player the hover session belongs to; null when no session runs. Client thread only. */
        private ClientPlayerEntity session;
        /** Whether this tick's hover may move the player; false holds it still. Set by startSession and act(). */
        private boolean steering;
        /** Player age of the last deploy request, so a refused one is not repeated every tick. */
        private int deployedAt;
        /** 2.1.1: ticks a due re-deploy has waited because the restarted glide would crash (Glide.crashOnRestart). */
        private int held;
        private static final int HOLD_TICKS = 40;
        /**
         * Whether this session runs without the server's glide: the integrated server allows flight, so it never kicks for
         * floating (ServerPlayNetworkHandler: floating needs isFlightEnabled false) and the glide could only crash the player.
         */
        private boolean glideFree;
        public String id() { return "elytra_cruise"; }
        public List<Setting<?>> settings() { return List.of(speed, climb, durability, hover, hoverSpeed, serverLimit, foldTap, foldWindow); }
        /**
         * A hover session outlives repeated server corrections (Safety.tripped): stopping it would drop the player out of the
         * air, so it holds still instead (steer() is false while Safety holds) and goes on with the re-deploys and guards.
         */
        public void tick() {
            if (session != null && Safety.tripped()) { act(); return; }
            super.tick();
        }
        /** Steering waits out a server correction by itself; the crash guard and the touchdown flare never wait. */
        boolean pushes() { return false; }
        public void onEnable() { cruise = this; Safety.guardGlides(id(), true); Safety.hoverGuard(true); }
        void act() {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            if (player == null) return;
            watchTaps(client, player);
            if (folding > 0 && fold(player)) return;
            if (session == null && hover.get() && player.isFallFlying() && !player.getAbilities().flying && !worn(player)) startSession(player);
            if (session != null) { tickSession(player); return; }
            if (!player.isFallFlying() || player.getAbilities().flying) {
                // The glide ended in the air (elytra broke, the server stopped it): protect the fall the cruise led to.
                if (gliding && !player.isOnGround() && !player.isTouchingWater()) Safety.untilLanding();
                gliding = false;
                Glide.reset();
                Control.release(id());
                return;
            }
            gliding = true;
            // The estimate of the server's glide only stays true while it is advanced every tick; the guard reports a crash it predicts.
            Glide.track(player);
            Safety.guardCrash(player);
            boolean steer = !worn(player) && client.currentScreen == null && !Safety.holding()
                    && Control.claim(id(), Control.Input.MOVEMENT);
            if (!steer) {
                Control.release(id());
                // Another feature steers: leave its velocity alone.
                if (!Control.free(Control.Input.MOVEMENT, id())) return;
            }
            Vec3d v = steer ? cruise(client, player) : player.getVelocity();
            if (steer) v = limited(v, true);
            if (Safety.flare(player, v)) v = new Vec3d(v.x, Safety.LIFT, v.z);
            if (steer || !v.equals(player.getVelocity())) player.setVelocity(v);
        }

        /**
         * Counts jump taps while the elytra is out (a glide, or a hover session, which in singleplayer holds the player
         * without one). Both taps of a double tap must come while it is out, so the jump and the mid-air tap that
         * deploy the elytra never fold it. Real time (System.nanoTime), not Util time, which Client timer speeds up.
         */
        private void watchTaps(MinecraftClient client, ClientPlayerEntity player) {
            boolean jump = client.options.jumpKey.isPressed();
            boolean pressed = jump && !jumpWas;
            jumpWas = jump;
            if (!foldTap.get() || !pressed || client.currentScreen != null) return;
            if (!player.isFallFlying() && session == null) { tapNanos = 0; return; }
            long now = System.nanoTime();
            if (tapNanos != 0 && now - tapNanos <= foldWindow.get() * 1_000_000L) {
                tapNanos = 0;
                folding = FOLD_TICKS;
            } else tapNanos = now;
        }

        /**
         * One tick of folding the elytra after a double tap; true while the server's glide still runs (the cruise then
         * leaves the velocity to vanilla). Vanilla has no packet that ends a glide, so it is ended the way the crash guard
         * ends one: a landing report the packet bound proves harmless (Safety.endGlide); while the server's fall count is
         * unknown or high, the player first rises for one tick so the server clears it (settleCount, applied here because
         * nothing else steers now). A hover session ends first, so it does not deploy again; ended in the air, the way
         * down is protected until landing (endSession, and act() for a glide that ends in the air).
         * Risk: when three lifts cannot clear the count (a ceiling), no report is sent and the fold gives up after
         * FOLD_TICKS; the player keeps gliding.
         */
        private boolean fold(ClientPlayerEntity player) {
            folding--;
            if (session != null) endSession(player, "folded by a double jump");
            if (!player.isFallFlying() || player.getAbilities().flying) { folding = 0; return false; }
            if (folding == 0) LOG.info("Elytra Cruise fold gave up: the server's fall count stayed unknown or high");
            gliding = true;
            Glide.track(player);
            Safety.guardCrash(player);
            // The fold ends the glide on purpose: a crash report of this tick must not deploy it again (Safety.resume).
            Safety.noResume();
            Safety.endGlide(player);
            if (Safety.takeLift()) {
                var v = player.getVelocity();
                player.setVelocity(v.x, Math.max(v.y, Safety.LIFT), v.z);
            }
            Control.release(id());
            return true;
        }

        /** Starts the session of a player that glides with the hover on; the estimate of the server's glide goes on through ticks without one. */
        private void startSession(ClientPlayerEntity player) {
            session = player;
            var server = MinecraftClient.getInstance().getServer();
            glideFree = server != null && server.isFlightEnabled();
            gliding = false;
            deployedAt = player.age;
            // A hover switched on mid-glide keeps the live estimate: a fresh one would start near zero while the server
            // still glides at full speed, and the crash guard would underrate every later tick.
            if (!Glide.tracking(player)) Glide.reset();
            Glide.persist(true);
            // The server counts every downward packet of the hover as falling, and glides under it: guard both.
            Safety.hold(HOLD, true);
            // The session deploys its own glides (Hover.redeploy); the crash guard's resume would add a second START.
            Safety.ownDeploys(true);
            steering = steer();
        }

        /** Whether the hover may move the player now: no server correction pending and no other feature owns the movement. */
        private boolean steer() {
            boolean steer = !Safety.holding() && Control.claim(id(), Control.Input.MOVEMENT);
            if (!steer) Control.release(id());
            return steer;
        }

        /** The end-of-tick part of a session: ends it when its rules say so, else decides whether the next travel steers. */
        private void tickSession(ClientPlayerEntity player) {
            if (player != session) { dropSession(); return; } // join, respawn or dimension change made a new player
            if (hoverState(player).ends()) { endSession(player, hoverState(player).reason()); return; }
            steering = steer();
            Glide.track(player);
            if (glideFree) {
                // Each glide the server runs (the deploy, or one a jump starts again) ends with a harmless landing report.
                // Risk: the server's open-loop estimate drifts with every glide restart near a wall (Glide), so the guarded
                // re-deploy cycle stays only where a server needs it against the floating kick.
                Safety.endGlide(player);
                // While the count settles, or a ceiling stopped the lift, the server still glides: guard it as on a server.
                Safety.guardCrash(player);
                return;
            }
            // The guard's landing reports should rest on the packet bound, not on the estimate's glide cap.
            Safety.settleCount(steering && player.input.sneaking && !player.input.jumping);
            Safety.guardCrash(player);
            if (!Hover.redeploy(true, player.isFallFlying(), player.isOnGround(), player.age - deployedAt)) { held = 0; return; }
            // 2.1.1: the server's velocity may still carry it into a wall it did not reach in its air ticks; a glide
            // started now would crash on its first tick, which no guard can answer. Wait while the estimate says so (the
            // air ticks decay it, and a move that reaches the wall clears it), at most HOLD_TICKS, well under the 80 a
            // server allows a floating player.
            if (Glide.crashOnRestart(player) && held < HOLD_TICKS) { held++; return; }
            held = 0;
            deploy(player);
        }

        /**
         * Asks the server to glide again (END_CLIENT_TICK, so this tick's move packet is out). The server keeps the on-ground flag of
         * its own landing until the next move packet and refuses the start on it, so one packet with the true state goes first.
         */
        private void deploy(ClientPlayerEntity player) {
            deployedAt = player.age;
            player.networkHandler.sendPacket(new PlayerMoveC2SPacket.OnGroundOnly(false));
            if (player.checkFallFlying()) {
                player.networkHandler.sendPacket(new ClientCommandC2SPacket(player, ClientCommandC2SPacket.Mode.START_FALL_FLYING));
                // The server's next tick is a glide tick again; this tick's estimate advance assumed an air tick.
                Glide.redeployed(player);
            }
        }

        private Hover.State hoverState(ClientPlayerEntity player) {
            var chest = player.getEquippedStack(EquipmentSlot.CHEST);
            return new Hover.State(player.isOnGround(), player.isTouchingWater() || player.isInLava(), player.isClimbing(),
                    player.hasVehicle(), player.getAbilities().flying, player.isSpectator(),
                    chest.isOf(Items.ELYTRA) && ElytraItem.isUsable(chest) && !worn(player), hover.get(), !player.isAlive());
        }

        /** Ends the session; in the air the way down stays protected, as when Flight is switched off there. */
        private void endSession(ClientPlayerEntity player, String reason) {
            LOG.info("Elytra Cruise hover ended: {} (y {}, fall flying {})", reason, player.getY(), player.isFallFlying());
            dropSession();
            if (player.isAlive() && !player.isOnGround() && !player.isTouchingWater() && !player.isInLava()) Safety.untilLanding();
        }

        /** Forgets the session and what it held. */
        private void dropSession() {
            session = null;
            steering = false;
            Glide.persist(false);
            Safety.hold(HOLD, false);
            Safety.ownDeploys(false);
            Control.release(id());
        }

        /**
         * Hover velocity for this tick's travel (HoverMixin). input is LivingEntity.travel's argument (sideways, up,
         * forward); Hover.velocity reads its signs only. Zero when the hover may not steer. A lift Safety asked for (an
         * unknown fall count) is applied here, because the hover sets the whole velocity.
         */
        private Vec3d hoverVelocity(ClientPlayerEntity player, Vec3d input) {
            double[] d = steering
                    ? Hover.velocity(input.x, input.z, player.input.jumping, player.input.sneaking, player.getYaw(), hoverSpeed.get())
                    : new double[] {0, 0, 0};
            double y = d[1];
            if (Safety.takeLift()) y = Math.max(y, Safety.LIFT);
            return limited(new Vec3d(d[0], y, d[2]), true);
        }

        /** v kept under the server's per-tick displacement limit (Hover.limit); unchanged on the integrated server or with server_limit off. */
        private Vec3d limited(Vec3d v, boolean gliding) {
            double max = Hover.limit(serverLimit.get(), !LocalServer.available(), gliding);
            if (max == Double.POSITIVE_INFINITY) return v;
            double[] c = Hover.clamp(new double[] {v.x, v.y, v.z}, max);
            return new Vec3d(c[0], c[1], c[2]);
        }

        /** Velocity the cruise flies with: speed toward the look yaw, climb or descent from jump and sneak. */
        private Vec3d cruise(MinecraftClient client, ClientPlayerEntity player) {
            var o = client.options;
            double yaw = Math.toRadians(player.getYaw());
            var forward = new Vec3d(-Math.sin(yaw), 0, Math.cos(yaw));
            double s = speed.get() * (o.backKey.isPressed() ? .35 : 1);
            double vy = o.jumpKey.isPressed() ? climb.get() : o.sneakKey.isPressed() ? -climb.get() : 0;
            return forward.multiply(s).add(0, vy, 0);
        }
        /** Whether the elytra is at the stop durability: no more steering, protection until landing, told once. */
        private boolean worn(ClientPlayerEntity player) {
            var chest = player.getEquippedStack(EquipmentSlot.CHEST);
            int left = chest.getMaxDamage() - chest.getDamage();
            if (durability.get() <= 0 || !chest.isOf(Items.ELYTRA) || left > durability.get()) {
                warnedWear = false;
                return false;
            }
            if (!warnedWear) { warnedWear = true; Protection.tell("mc.ui.elytra_worn"); }
            Safety.untilLanding();
            return true;
        }
        void stop() {
            var player = MinecraftClient.getInstance().player;
            if (session != null) {
                if (player == session) endSession(player, "feature stopped");
                else dropSession();
            }
            Control.release(id());
            Glide.reset();
            // Leaving mid-glide: one tick of lift clears what the cruise's descents left on the server, then vanilla.
            if (player != null && player.isFallFlying() && Safety.unsettled()) {
                var v = player.getVelocity();
                player.setVelocity(v.x, Math.max(v.y, Safety.LIFT), v.z);
            }
        }
        public void onDisable() {
            super.onDisable();
            gliding = false;
            if (cruise == this) cruise = null;
            Safety.guardGlides(id(), false);
            Safety.hoverGuard(false);
        }
    }

    static final class TridentBoost extends ClientMove {
        final Setting<Double> factor = decimal("factor", 1.5, .5, 3);
        public String id() { return "trident_boost"; }
        public List<Setting<?>> settings() { return List.of(factor); }
        public void onEnable() { boost = this; }
        public void onDisable() { super.onDisable(); if (boost == this) boost = null; }
    }

    static final class DryRiptide extends ClientMove {
        /** 2.0: milliseconds (was game ticks); applied as the trident's item cooldown, rounded up to whole ticks. */
        final Setting<Integer> cooldown = millis("cooldown_ms", 500, 0, 10000).ticks("cooldown");
        public String id() { return "dry_riptide"; }
        public List<Setting<?>> settings() { return List.of(cooldown); }
        public void onEnable() { dry = this; }
        public void onDisable() { super.onDisable(); if (dry == this) dry = null; }
    }

    static final class Velocity extends ClientMove {
        private final Setting<Integer> knockback = integer("knockback", 0, 0, 100), explosion = integer("explosion", 0, 0, 100);
        public String id() { return "velocity"; }
        public List<Setting<?>> settings() { return List.of(knockback, explosion); }
        public void onEnable() { velocity = this; }
        public void onDisable() { super.onDisable(); if (velocity == this) velocity = null; }
    }

    /** 2.0 No fall damage: Safety guards every fall while this is on; see Safety for how, and for what it cannot cover. With kinetic it also ends a glide that the server's own simulation would crash into a wall. */
    static final class NoFall implements ToggleFeature {
        /**
         * Immunity to the elytra wall crash (flyIntoWall): the server simulates the glide itself, so when its next tick would
         * hurt, the packet reports the ground and the server ends the glide first (Safety.crash). 2.1.1: the elytra deploys
         * again by itself once the server's push into the wall is gone (Safety.resume), at most 3 times in a row.
         */
        private final Setting<Boolean> kinetic = bool("kinetic", true);
        public String id() { return "no_fall"; }
        public List<Setting<?>> settings() { return List.of(kinetic); }
        public String category() { return "fixes"; }
        public boolean requiresWorld() { return true; }
        public void onEnable() { Safety.hold(id(), true); }
        public void tick() {
            var player = MinecraftClient.getInstance().player;
            Safety.kinetic(kinetic.get());
            // The estimate of the server's glide has to advance every tick for the prediction to hold; track ends it when not gliding.
            if (kinetic.get() && player != null) Glide.track(player);
        }
        public void onDisable() { Safety.hold(id(), false); Safety.kinetic(false); Glide.reset(); }
    }

    /** Fraction of a server velocity change that is kept. 1 keeps vanilla. */
    public static double knockback(Entity entity) {
        var v = velocity;
        return v != null && entity == MinecraftClient.getInstance().player ? v.knockback.get() / 100.0 : 1;
    }
    public static double explosion() {
        var v = velocity;
        return v != null ? v.explosion.get() / 100.0 : 1;
    }
}
