package tw.yuyue.modularcircuit.api;

import java.util.List;

/** Register once before loading settings. Keep ids and setting objects stable. */
public sealed interface Feature permits ActionFeature, ContinuousFeature {
    String id();
    String category();
    default String defaultKey() { return ""; }
    default boolean requiresWorld() { return false; }
    default List<Setting<?>> settings() { return List.of(); }
}
