package tw.yuyue.origo.api;

public non-sealed interface ToggleFeature extends ContinuousFeature {
    default boolean defaultEnabled() { return false; }
}
