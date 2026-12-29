package tw.yuyue.origo.net;

import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.entity.player.PlayerEntity;

/**
 * Bridges from mixins on common classes (TridentItem) to the client features.
 * The mixins apply to the integrated server's copies of those classes as well, so every hook must answer
 * only for the local client player in the client world and keep vanilla behavior everywhere else.
 * Depends on: nothing; Movement installs the functions when it registers Dry Riptide. Read by: TridentItemMixin.
 */
public final class Hooks {
    private Hooks() {}
    /** Dry Riptide: the local player may riptide without water or rain. */
    public static volatile Predicate<PlayerEntity> clientDryRiptide = p -> false;
    /** Called after the local player released a riptide trident: Dry Riptide's launch cooldown. */
    public static volatile Consumer<PlayerEntity> clientRiptideReleased = p -> {};

    /** Whether this player may riptide out of water: only the local player in the client world. */
    public static boolean dryRiptide(PlayerEntity player) {
        return player.getWorld().isClient && clientDryRiptide.test(player);
    }
}
