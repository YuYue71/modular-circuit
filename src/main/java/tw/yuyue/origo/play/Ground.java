package tw.yuyue.origo.play;

import java.util.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.entity.*;
import net.minecraft.entity.attribute.*;
import net.minecraft.entity.passive.*;
import net.minecraft.entity.vehicle.*;
import net.minecraft.util.Hand;
import tw.yuyue.origo.api.*;
import tw.yuyue.origo.control.Control;
import static tw.yuyue.origo.api.Setting.*;

/**
 * 1.5.2 ground movement (2.0 release): Safe Walk and Auto Mount.
 * Depends on: Act, Control. Mixins: LedgeMixin (Safe Walk).
 */
public final class Ground {
    private Ground() {}
    static SafeWalk safeWalk;

    public static void register(FeatureRegistrar r) {
        var walk = new SafeWalk();
        r.register(walk);
        r.register(walk.bypass);
        r.register(new AutoMount());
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
                    || tw.yuyue.origo.sequence.Sequences.active() || !Control.free(Control.Input.USE, id())) return;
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

}
