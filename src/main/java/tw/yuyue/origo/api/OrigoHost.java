package tw.yuyue.origo.api;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.client.MinecraftClient;

/**
 * What Origo offers an add-on (OrigoAddon.register). Every method is for the client thread.
 * Depends on: Feature, FeatureRegistrar. Implemented by: Origo.
 */
public interface OrigoHost {
    /** Registers the add-on's features as the built-in ones are registered; ids must not clash with Origo's. */
    FeatureRegistrar features();

    /**
     * Adds a settings tab after the built-in ones. id names the tab (title from the translation mc.category.<id>, which
     * the add-on ships); order lists its feature ids in runs, drawn with a small gap between runs. Call during register.
     */
    void tab(String id, List<List<String>> order);

    /**
     * Holds features back while test answers true for them: they pause as the master switch pauses them, their keys do
     * nothing and they leave the menu, its search and the quick panels, while their switches, settings and keys stay.
     * A tab whose features are all held back is hidden. Tests of several calls add up (any true holds a feature back).
     * After a change of what test answers, call regate.
     */
    void withhold(Predicate<Feature> test);

    /** Applies a change of what the withhold tests answer: held keys of held-back features let go and every screen and key binding catches up. */
    void regate();

    /**
     * Runs tick every client tick (end of the tick, before the features tick), also while the master switch is off and
     * without a world: the add-on's own bookkeeping, such as watching the player's permission level.
     */
    void onTick(Consumer<MinecraftClient> tick);

    /** Runs run when the client leaves a world or server, after Origo cleared its own state. */
    void onDisconnect(Runnable run);

    /**
     * Shows Origo's balance values (settings marked Setting.balance(): speeds, strengths, multipliers) while this
     * add-on is installed, each tagged with label after its name in the settings screen. Without such an add-on the
     * features run on those values' defaults, and the values saved meanwhile stay in the file for its return.
     * Call during register, before the configuration loads; the first label wins.
     */
    void unlockTuning(String label);
}
