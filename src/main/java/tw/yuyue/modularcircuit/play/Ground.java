package tw.yuyue.modularcircuit.play;

import java.util.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.entity.*;
import net.minecraft.entity.attribute.*;
import net.minecraft.entity.passive.*;
import net.minecraft.entity.vehicle.*;
import net.minecraft.util.Hand;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.control.Control;
import tw.yuyue.modularcircuit.net.Hooks;
import static tw.yuyue.modularcircuit.api.Setting.*;

/**
 * 1.5.2 ground movement (2.0 release) and the 2.0 client-side Anti Hunger. Speed, Spider and Step change the
 * player's motion on the client alone (Movement.ClientMove), so a strict server may correct them; Safety then
 * pauses or stops them.
 * Depends on: Movement.ClientMove, Safety, Hooks (common mixins read them), Control. Mixins: GroundMixin, ClimbMixin,
 * LedgeMixin, FovMixin (Speed field of view).
 */
public final class Ground {
    private Ground() {}
    static SafeWalk safeWalk;
    static Spider spider;
    static Step step;
    static Speed speed;

    public static void register(FeatureRegistrar r) {
        var walk = new SafeWalk();
        r.register(walk);
        r.register(walk.bypass);
        r.register(new Speed());
        r.register(new Spider());
        r.register(new Step());
        r.register(new AutoMount());
        r.register(new AntiHunger());
        Hooks.clientSpider = p -> spider != null && p == MinecraftClient.getInstance().player;
        Hooks.clientStep = e -> step != null && e == MinecraftClient.getInstance().player ? step.height.get() : 0;
    }

    /** Whether the player should stop at block edges like sneaking does. Read by LedgeMixin. */
    public static boolean clipAtLedge() {
        var w = safeWalk;
        var player = MinecraftClient.getInstance().player;
        return w != null && !w.bypassed && player != null && player.isOnGround() && !player.getAbilities().flying
                && !player.isFallFlying() && !player.isTouchingWater();
    }

    static final class SafeWalk implements ToggleFeature {
        boolean bypassed;
        final HoldFeature bypass = new HoldFeature() {
            public String id() { return "safe_walk_bypass"; }
            public String category() { return "fixes"; }
            public boolean listed() { return false; }
            public String parentId() { return "safe_walk"; }
            public boolean requiresWorld() { return true; }
            public void onEnable() { bypassed = true; }
            public void onDisable() { bypassed = false; }
        };
        public String id() { return "safe_walk"; }
        public String category() { return "fixes"; }
        public boolean requiresWorld() { return true; }
        public void onEnable() { safeWalk = this; }
        public void onDisable() { if (safeWalk == this) safeWalk = null; }
    }

    /**
     * Speed's share of the movement speed attribute, for FovMixin's one read in
     * AbstractClientPlayerEntity.getFovMultiplier (it divides the attribute by the walk speed, so the multiplied speed
     * would widen the view up to 255x). Returns the attribute value with this feature's factor taken out unless
     * fov_effect keeps it. Sprint and potions are separate multiply-total modifiers, so they keep their vanilla look.
     */
    public static double fovAttribute(double value, double amount, boolean keep) {
        return keep || amount <= 0 ? value : value / (1 + amount);
    }

    /** The local player's movement speed attribute as getFovMultiplier should read it. */
    public static double fovSpeed(AbstractClientPlayerEntity player, double value) {
        var s = speed;
        if (s == null || player != MinecraftClient.getInstance().player) return value;
        var attr = player.getAttributeInstance(EntityAttributes.GENERIC_MOVEMENT_SPEED);
        var ours = attr == null ? null : attr.getModifier(Speed.ID);
        return ours == null ? value : fovAttribute(value, ours.getValue(), s.fov.get());
    }

    static final class Speed extends Movement.ClientMove {
        private static final UUID ID = UUID.fromString("6c3b7c64-7a9e-4c43-9b2f-1d1c7a2e5a51");
        /**
         * 2.0: up to 255x (was 2.5x). The movement speed attribute allows 1024, so the multiplied base stays valid. A
         * remote vanilla server refuses a packet that moves more than 10 blocks (ServerPlayNetworkHandler.onPlayerMove:
         * 100 squared blocks per packet), which sprinting passes up to about 35x; singleplayer has no such check.
         */
        private final Setting<Double> factor = decimal("factor", 1.3, 1, 255);
        /** Off: the view does not widen with the factor (vanilla widens it with the speed attribute). */
        private final Setting<Boolean> fov = bool("fov_effect", false);
        public String id() { return "speed"; }
        public List<Setting<?>> settings() { return List.of(factor, fov); }
        public void onEnable() { speed = this; }
        public void onDisable() { super.onDisable(); if (speed == this) speed = null; }
        void act() {
            var player = MinecraftClient.getInstance().player;
            if (player == null) return;
            var attr = player.getAttributeInstance(EntityAttributes.GENERIC_MOVEMENT_SPEED);
            if (attr == null) return;
            // The client predicts its own movement from its attributes; server attribute syncs may drop this, so reassert.
            boolean paused = player.hasVehicle() || tw.yuyue.modularcircuit.sequence.Sequences.active();
            var current = attr.getModifier(ID);
            if (paused) { if (current != null) attr.removeModifier(ID); return; }
            if (current == null || current.getValue() != factor.get() - 1) {
                if (current != null) attr.removeModifier(ID);
                attr.addTemporaryModifier(new EntityAttributeModifier(ID, "Modular Circuit speed", factor.get() - 1,
                        EntityAttributeModifier.Operation.MULTIPLY_TOTAL));
            }
        }
        void stop() {
            var player = MinecraftClient.getInstance().player;
            if (player == null) return;
            var attr = player.getAttributeInstance(EntityAttributes.GENERIC_MOVEMENT_SPEED);
            if (attr != null && attr.getModifier(ID) != null) attr.removeModifier(ID);
        }
    }

    static final class Spider extends Movement.ClientMove {
        public String id() { return "spider"; }
        boolean pushes() { return false; }
        public void onEnable() { spider = this; }
        void act() {
            var player = MinecraftClient.getInstance().player;
            // The server never sees the climb: once off the wall, protect the way down until the player lands.
            if (player != null && player.horizontalCollision && !player.isOnGround()) Safety.untilLanding();
        }
        public void onDisable() { super.onDisable(); if (spider == this) spider = null; }
    }

    static final class Step extends Movement.ClientMove {
        /**
         * 2.0: up to 255 blocks (was 2.5). Entity.adjustMovementForCollisions then climbs to the top of any wall
         * without an overhang in one tick; its collision sweep spans the whole height, a few thousand block lookups
         * per blocked tick. A vanilla server rejects one-packet climbs above about 10 blocks as moving too quickly.
         */
        final Setting<Double> height = decimal("height", 1.0, .6, 255);
        public String id() { return "step"; }
        public List<Setting<?>> settings() { return List.of(height); }
        boolean pushes() { return false; }
        public void onEnable() { step = this; }
        public void onDisable() { super.onDisable(); if (step == this) step = null; }
    }

    /** Mounts the nearest allowed vehicle in range; waits after a dismount so leaving is never undone. */
    static final class AutoMount implements ToggleFeature {
        private final Setting<Integer> range = integer("range", 4, 1, 5);
        private final Setting<Boolean> boats = bool("boats", true), minecarts = bool("minecarts", true),
                horses = bool("horses", true), others = bool("others", false);
        /** 2.0: milliseconds. 1.x stored seconds under "cooldown" (its label said ticks, the code waited seconds). */
        private final Setting<Integer> cooldown = millis("cooldown_ms", 5000, 250, 60000).seconds("cooldown");
        /** System.nanoTime before which nothing is mounted. */
        private long until;
        private boolean riding;
        public String id() { return "auto_mount"; }
        public String category() { return "other"; }
        public String subcategory() { return "movement"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(range, boats, minecarts, horses, others, cooldown); }
        public void onEnable() { pause(1000); }
        public void tick() {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            if (player == null || client.interactionManager == null || client.currentScreen != null) return;
            if (player.hasVehicle()) { riding = true; return; }
            if (riding) { riding = false; pause(cooldown.get()); }
            // nanoTime may be negative or wrap, so compare by difference.
            if (System.nanoTime() - until < 0) return;
            if (player.isFallFlying() || player.getAbilities().flying || player.isSneaking()
                    || tw.yuyue.modularcircuit.sequence.Sequences.active() || !Control.free(Control.Input.USE, id())) return;
            Entity best = null;
            double bestDistance = range.get() * range.get();
            for (Entity e : client.world.getEntities()) {
                if (!allowed(e) || e.hasPassengers()) continue;
                double d = player.squaredDistanceTo(e);
                if (d < bestDistance) { bestDistance = d; best = e; }
            }
            if (best == null) return;
            client.interactionManager.interactEntity(player, best, Hand.MAIN_HAND);
            // Give the server time to answer before trying again.
            pause(500);
        }
        private void pause(int ms) { until = System.nanoTime() + ms * 1_000_000L; }
        private boolean allowed(Entity e) {
            if (e instanceof BoatEntity) return boats.get();
            if (e instanceof AbstractMinecartEntity m) return minecarts.get() && m.getMinecartType() == AbstractMinecartEntity.Type.RIDEABLE;
            if (e instanceof AbstractHorseEntity h) return horses.get() && h.isTame() && h.isSaddled();
            if (e instanceof PigEntity p) return others.get() && p.isSaddled();
            if (e instanceof StriderEntity s) return others.get() && s.isSaddled();
            return false;
        }
    }

    /**
     * 2.0 client-side hunger reduction, done by Safety's packet rule. The server charges sprint exhaustion (0.1 per
     * block) and jump exhaustion (0.05, sprinting 0.2) only while it believes the player stands on the ground, so level
     * ground is reported as airborne while this is on. Healing, damage, attacks, mining and swimming cost as usual.
     */
    static final class AntiHunger implements ToggleFeature {
        public String id() { return "anti_hunger"; }
        public String category() { return "other"; }
        public String subcategory() { return "survival"; }
        public boolean requiresWorld() { return true; }
        public void onEnable() { Safety.hunger(true); }
        public void onDisable() { Safety.hunger(false); }
    }
}
