package tw.yuyue.modularcircuit.api;

/** Callbacks run on the client thread. Cleanup must also handle partial activation. */
public sealed interface ContinuousFeature extends Feature permits ToggleFeature, HoldFeature {
    default void onEnable() {}
    default void onDisable() {}
    default void tick() {}
}
