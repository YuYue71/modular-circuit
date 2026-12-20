package tw.yuyue.modularcircuit.api;

public non-sealed interface ToggleFeature extends ContinuousFeature {
    default boolean defaultEnabled() { return false; }
}
