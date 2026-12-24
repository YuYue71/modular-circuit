package tw.yuyue.modularcircuit.net;

import java.util.function.Predicate;
import net.minecraft.entity.player.PlayerEntity;

/**
 * Common mixins read these hooks so they never reference client-only classes.
 * The client installs its predicates. The server side installs its own.
 */
public final class Hooks {
    private Hooks() {}
    public static volatile Predicate<PlayerEntity> clientDryRiptide = p -> false;
    public static volatile Predicate<PlayerEntity> serverDryRiptide = p -> false;
    public static volatile java.util.function.ToDoubleFunction<PlayerEntity> clientTridentBoost = p -> 1;
    /** Client-only mode cooldown after a dry riptide launch. */
    public static volatile java.util.function.Consumer<PlayerEntity> clientRiptideReleased = p -> {};

    public static boolean dryRiptide(PlayerEntity player) {
        return player.getWorld().isClient ? clientDryRiptide.test(player) : serverDryRiptide.test(player);
    }
}
