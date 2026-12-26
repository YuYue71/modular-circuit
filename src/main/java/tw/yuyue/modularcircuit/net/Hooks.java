package tw.yuyue.modularcircuit.net;

import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;

/**
 * Bridges from mixins on common classes (Entity, LivingEntity, TridentItem) to the client features.
 * The mixins apply to the integrated server's copies of those classes as well, so every hook must answer
 * only for the local client player in the client world and keep vanilla behavior everywhere else.
 * Depends on: nothing; Movement, Ground and Combat install the predicates when they register their features.
 */
public final class Hooks {
    private Hooks() {}
    /** Dry Riptide: the local player may riptide without water or rain. */
    public static volatile Predicate<PlayerEntity> clientDryRiptide = p -> false;
    /** Trident Boost: multiplier for the local player's riptide launch, 1 keeps vanilla. */
    public static volatile ToDoubleFunction<PlayerEntity> clientTridentBoost = p -> 1;
    /** Called after the local player released a riptide trident: launch cooldown and fall protection. */
    public static volatile Consumer<PlayerEntity> clientRiptideReleased = p -> {};

    /** Spider and Step for the local player, read by ClimbMixin and GroundMixin. */
    public static volatile Predicate<PlayerEntity> clientSpider = p -> false;
    public static volatile ToDoubleFunction<Entity> clientStep = e -> 0;
    /** Targeting margin of Hitboxes on the client, 0 keeps vanilla. */
    public static volatile ToDoubleFunction<Entity> clientHitbox = e -> 0;

    /** Whether this player may riptide out of water: only the local player in the client world. */
    public static boolean dryRiptide(PlayerEntity player) {
        return player.getWorld().isClient && clientDryRiptide.test(player);
    }
}
