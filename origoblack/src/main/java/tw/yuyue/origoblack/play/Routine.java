package tw.yuyue.origoblack.play;

import java.util.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import tw.yuyue.origo.api.*;
import tw.yuyue.origo.play.Act;
import tw.yuyue.origo.play.LocalServer;
import static tw.yuyue.origo.api.Setting.*;

/**
 * Routine features moved from Origo's 1.6.2 routine features (2.0 release): Auto Log and Potion Saver.
 * Auto Log marks its disconnect on purpose, so Origo's Auto Reconnect never reconnects after it. Effect timers run on
 * the server, so Potion Saver works only on the integrated server (HostPerks).
 * Depends on: Origo's Act, LocalServer, Routine.leaveOnPurpose; HostPerks.
 */
public final class Routine {
    private Routine() {}

    public static void register(FeatureRegistrar r) {
        r.register(new AutoLog());
        r.register(new PotionSaver());
    }

    // ---- auto log -----------------------------------------------------------------------------------------

    /** Leaves a multiplayer server when health drops low or a listed player comes near. Never in singleplayer. */
    static final class AutoLog implements ToggleFeature {
        private final Setting<Integer> health = integer("health", 6, 0, 19);
        private final Setting<Boolean> players = bool("players_near", false);
        private final Setting<Integer> range = integer("range", 24, 4, 128);
        private final Setting<String> ignore = string("ignore", "", 512);
        private final Setting<Boolean> totem = bool("no_totem_only", false);
        public String id() { return "auto_log"; }
        public String category() { return "other"; }
        public String subcategory() { return "system"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(health, totem, players, range, ignore); }
        public void tick() {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            if (player == null || client.isIntegratedServerRunning() || client.getNetworkHandler() == null || player.isCreative()) return;
            String why = null;
            boolean hasTotem = player.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING) || player.getMainHandStack().isOf(Items.TOTEM_OF_UNDYING);
            if (health.get() > 0 && player.getHealth() <= health.get() && !(totem.get() && hasTotem))
                why = I18n.translate("mc.ui.auto_log_health", String.format(Locale.ROOT, "%.1f", player.getHealth()));
            if (why == null && players.get()) {
                var skip = new HashSet<String>();
                for (String n : ignore.get().split(",")) if (!n.isBlank()) skip.add(n.trim().toLowerCase(Locale.ROOT));
                for (PlayerEntity other : client.world.getPlayers()) {
                    if (other == player || skip.contains(other.getGameProfile().getName().toLowerCase(Locale.ROOT))) continue;
                    if (other.squaredDistanceTo(player) <= range.get() * range.get()) {
                        why = I18n.translate("mc.ui.auto_log_player", other.getGameProfile().getName());
                        break;
                    }
                }
            }
            if (why == null) return;
            tw.yuyue.origo.play.Routine.leaveOnPurpose();
            client.getNetworkHandler().getConnection().disconnect(Text.translatable("mc.ui.auto_log_reason", why));
        }
    }

    // ---- potion saver -------------------------------------------------------------------------------------

    /**
     * Keeps the timers of beneficial effects from running down while the player stands still (HostPerks.saved
     * decides which: not harmful, beacon or infinite ones). Effects tick on the server every tick whatever the
     * client sends, so this only works on the integrated server (singleplayer or a hosted LAN world) through
     * HostPerks; on other servers it says so once and does nothing.
     */
    static final class PotionSaver implements ToggleFeature {
        private boolean warned;
        public String id() { return "potion_saver"; }
        public String category() { return "other"; }
        public String subcategory() { return "survival"; }
        public boolean requiresWorld() { return true; }
        public void tick() {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            if (player == null) { HostPerks.saveEffects(false); return; }
            if (!LocalServer.available()) {
                if (!warned) { warned = true; Act.tell("mc.ui.singleplayer_only"); }
                HostPerks.saveEffects(false);
                return;
            }
            warned = false;
            boolean still = player.isOnGround() && player.getVelocity().horizontalLengthSquared() < 1e-6
                    && !player.handSwinging && !player.isUsingItem() && client.options.forwardKey.isPressed() == false
                    && !client.options.backKey.isPressed() && !client.options.leftKey.isPressed() && !client.options.rightKey.isPressed()
                    && !client.options.jumpKey.isPressed();
            HostPerks.saveEffects(still);
        }
        public void onDisable() { warned = false; HostPerks.saveEffects(false); }
    }
}
