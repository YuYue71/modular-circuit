package tw.yuyue.modularcircuit.play;

import java.util.List;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.item.Items;
import net.minecraft.util.math.Vec3d;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.control.Capabilities;
import tw.yuyue.modularcircuit.control.Control;
import tw.yuyue.modularcircuit.net.Hooks;
import static tw.yuyue.modularcircuit.api.Setting.*;

/**
 * 1.5.1 movement fixes. Three cases, decided per feature:
 * a host with the server component that grants it runs it server-side,
 * a host with the component that refuses it keeps it off,
 * and any other server runs it on the client only. Client-only flight needs allow-flight=true
 * on that server, or vanilla kicks the player for floating.
 */
public final class Movement {
    private Movement() {}
    static TridentBoost boost;
    static DryRiptide dry;
    static Velocity velocity;

    public static void register(FeatureRegistrar r) {
        r.register(new Flight());
        r.register(new ElytraCruise());
        r.register(new TridentBoost());
        r.register(new DryRiptide());
        r.register(new Velocity());
        Hooks.clientDryRiptide = p -> dry != null && p == MinecraftClient.getInstance().player && usable("dry_riptide");
        Hooks.clientTridentBoost = p -> boost != null && p == MinecraftClient.getInstance().player
                && usable("trident_boost") ? boost.factor.get() : 1;
        Hooks.clientRiptideReleased = p -> {
            var d = dry;
            if (d == null || p != MinecraftClient.getInstance().player || p.isTouchingWaterOrRain() || Capabilities.has("dry_riptide")) return;
            if (d.cooldown.get() > 0) p.getItemCooldownManager().set(Items.TRIDENT, d.cooldown.get());
        };
    }

    /** Refused only when the host runs the server component and did not grant this feature. */
    static boolean usable(String id) { return Capabilities.has(id) || !Capabilities.answered(); }


    abstract static class TwoSided implements ToggleFeature {
        private boolean warned;
        public String category() { return "fixes"; }
        public boolean requiresWorld() { return true; }
        double value() { return 0; }
        public void tick() {
            if (Capabilities.answered() && !Capabilities.has(id())) {
                if (!warned) { warned = true; Protection.tell("mc.ui.cap_denied"); }
                stop();
                return;
            }
            warned = false;
            if (Capabilities.has(id())) Capabilities.request(id(), true, value());
            act(!Capabilities.has(id()));
        }
        /** Runs each tick while usable. clientOnly is true without the server component. */
        void act(boolean clientOnly) {}
        void stop() {}
        public void onDisable() { Capabilities.request(id(), false, value()); warned = false; stop(); Control.release(id()); }
    }

    static final class Flight extends TwoSided {
        private final Setting<Double> speed = decimal("speed", .05, .01, .2);
        private final Setting<Boolean> start = bool("auto_start", true);
        private boolean started, owned, hinted;
        public String id() { return "flight"; }
        public List<Setting<?>> settings() { return List.of(speed, start); }
        double value() { return speed.get(); }
        void act(boolean clientOnly) {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            if (player == null) return;
            var abilities = player.getAbilities();
            if (clientOnly) {
                // The server never confirms this; reassert after every abilities packet.
                if (!abilities.allowFlying) abilities.allowFlying = true;
                abilities.setFlySpeed(speed.get().floatValue());
                owned = true;
                if (!hinted && !client.isInSingleplayer()) { hinted = true; Protection.tell("mc.ui.flight_client"); }
            }
            if (!abilities.allowFlying) return;
            if (start.get() && !started && !abilities.flying && !player.isFallFlying()) {
                abilities.flying = true;
                player.sendAbilitiesUpdate();
            }
            started = true;
        }
        void stop() {
            var player = MinecraftClient.getInstance().player;
            if (owned && player != null) {
                var abilities = player.getAbilities();
                boolean native_ = player.isCreative() || player.isSpectator();
                abilities.allowFlying = native_;
                if (!native_ && abilities.flying) { abilities.flying = false; player.sendAbilitiesUpdate(); }
                abilities.setFlySpeed(.05f);
            }
            owned = false;
            started = false;
            hinted = false;
        }
    }

    static final class ElytraCruise extends TwoSided {
        private final Setting<Double> speed = decimal("speed", 1.6, .2, 2.5), climb = decimal("climb", .7, .05, 1);
        public String id() { return "elytra_cruise"; }
        public List<Setting<?>> settings() { return List.of(speed, climb); }
        void act(boolean clientOnly) {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            if (player == null || !player.isFallFlying() || player.getAbilities().flying || client.currentScreen != null) {
                Control.release(id());
                return;
            }
            if (!Control.claim(id(), Control.Input.MOVEMENT)) return;
            var o = client.options;
            double yaw = Math.toRadians(player.getYaw());
            var forward = new Vec3d(-Math.sin(yaw), 0, Math.cos(yaw));
            double s = speed.get() * (o.backKey.isPressed() ? .35 : 1);
            double vy = o.jumpKey.isPressed() ? climb.get() : o.sneakKey.isPressed() ? -climb.get() : 0;
            player.setVelocity(forward.multiply(s).add(0, vy, 0));
        }
        void stop() { Control.release(id()); }
    }

    static final class TridentBoost extends TwoSided {
        final Setting<Double> factor = decimal("factor", 1.5, .5, 3);
        public String id() { return "trident_boost"; }
        public List<Setting<?>> settings() { return List.of(factor); }
        public void onEnable() { boost = this; }
        public void onDisable() { super.onDisable(); if (boost == this) boost = null; }
    }

    static final class DryRiptide extends TwoSided {
        final Setting<Integer> cooldown = integer("cooldown", 10, 0, 200);
        public String id() { return "dry_riptide"; }
        public List<Setting<?>> settings() { return List.of(cooldown); }
        double value() { return cooldown.get(); }
        public void onEnable() { dry = this; }
        public void onDisable() { super.onDisable(); if (dry == this) dry = null; }
    }

    static final class Velocity extends TwoSided {
        private final Setting<Integer> knockback = integer("knockback", 0, 0, 100), explosion = integer("explosion", 0, 0, 100);
        public String id() { return "velocity"; }
        public List<Setting<?>> settings() { return List.of(knockback, explosion); }
        public void onEnable() { velocity = this; }
        public void onDisable() { super.onDisable(); if (velocity == this) velocity = null; }
    }

    /** Fraction of a server velocity change that is kept. 1 keeps vanilla. */
    public static double knockback(Entity entity) {
        var v = velocity;
        return v != null && entity == MinecraftClient.getInstance().player && usable("velocity") ? v.knockback.get() / 100.0 : 1;
    }
    public static double explosion() {
        var v = velocity;
        return v != null && usable("velocity") ? v.explosion.get() / 100.0 : 1;
    }
}
