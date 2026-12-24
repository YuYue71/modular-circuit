package tw.yuyue.modularcircuit.api;

import java.util.List;

/** Register once before loading settings. Keep ids and setting objects stable. */
public sealed interface Feature permits ActionFeature, ContinuousFeature {
    String id();
    /** Rendering belongs to visual. Changes to vanilla gameplay belong to fixes. */
    String category();
    /** Secondary section for features registered under other. */
    default String subcategory() { return "system"; }
    /** Nested shortcuts retain their own configuration and key conflict checks. */
    default boolean listed() { return true; }
    default String parentId() { return ""; }
    default String defaultKey() { return ""; }
    /** First mode is the default. Return a stable, nonempty subset for this feature. */
    default List<String> triggerModes() {
        if (this instanceof ToggleFeature) return List.of("toggle", "hold", "inverse", "double");
        if (this instanceof HoldFeature) return List.of("hold");
        if (this instanceof ScreenProvider) return List.of("press", "toggle", "hold", "release", "double");
        return List.of("press", "release", "double");
    }
    default boolean requiresWorld() { return false; }
    default List<Setting<?>> settings() { return List.of(); }
}
