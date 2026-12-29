package tw.yuyue.origo.play;

import java.util.List;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.Items;
import tw.yuyue.origo.api.*;
import tw.yuyue.origo.net.Hooks;
import static tw.yuyue.origo.api.Setting.*;

/**
 * Riptide without water (Dry Riptide, vanilla fixes tab): a riptide trident works outside water and rain on the
 * client, as it would in rain; the landing hurts as usual (user decision: no fall protection, the launch is no
 * stronger than one in rain). The server never sees the riptide check, so it accepts what the client moves.
 * Depends on: Hooks (TridentItemMixin reads clientDryRiptide and calls clientRiptideReleased).
 */
public final class Movement {
    private Movement() {}
    /** The running feature, null while it is off; read by the hooks on the client thread. */
    static DryRiptide dry;

    public static void register(FeatureRegistrar r) {
        r.register(new DryRiptide());
        Hooks.clientDryRiptide = p -> dry != null && p == MinecraftClient.getInstance().player;
        Hooks.clientRiptideReleased = p -> {
            var d = dry;
            if (d == null || p != MinecraftClient.getInstance().player || p.isTouchingWaterOrRain()) return;
            // The cooldown is milliseconds; the item cooldown counts game ticks, rounded up so it never ends early.
            if (d.cooldown.get() > 0) p.getItemCooldownManager().set(Items.TRIDENT, (d.cooldown.get() + 49) / 50);
        };
    }

    static final class DryRiptide implements ToggleFeature {
        /** 2.0: milliseconds (was game ticks); applied as the trident's item cooldown, rounded up to whole ticks. */
        final Setting<Integer> cooldown = millis("cooldown_ms", 500, 0, 10000).ticks("cooldown");
        public String id() { return "dry_riptide"; }
        public String category() { return "fixes"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(cooldown); }
        public void onEnable() { dry = this; }
        public void onDisable() { if (dry == this) dry = null; }
    }
}
