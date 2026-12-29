package tw.yuyue.origoblack.play;

import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;

/**
 * Bridges from mixins on common classes (Entity, LivingEntity, TridentItem) to OrigoBlack's features.
 * The mixins apply to the integrated server's copies of those classes as well, so every hook must answer
 * only for the local client player in the client world and keep vanilla behavior everywhere else.
 * Depends on: nothing; Movement, Ground and Combat install the functions when they register their features.
 * Read by: TridentBoostMixin, ClimbMixin, GroundMixin.
 */
public final class Hooks {
    private Hooks() {}
    /** Trident Boost: multiplier for the local player's riptide launch, 1 keeps vanilla. */
    public static volatile ToDoubleFunction<PlayerEntity> clientTridentBoost = p -> 1;
    /** Called after the local player released a riptide trident: fall protection of a boosted launch. */
    public static volatile Consumer<PlayerEntity> clientBoostReleased = p -> {};

    /** Spider and Step for the local player, read by ClimbMixin and GroundMixin. */
    public static volatile Predicate<PlayerEntity> clientSpider = p -> false;
    public static volatile ToDoubleFunction<Entity> clientStep = e -> 0;
    /** Targeting margin of Hitboxes on the client, 0 keeps vanilla. */
    public static volatile ToDoubleFunction<Entity> clientHitbox = e -> 0;
}
