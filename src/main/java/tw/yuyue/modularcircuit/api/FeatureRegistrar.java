package tw.yuyue.modularcircuit.api;

/**
 * Where features register. Since 2.1 it may also switch a registered toggle feature, for a feature whose screen
 * starts a companion (the note block stage preview, playing after a stage is built); FeatureManager implements both
 * with its own enabled state, other registrars (tests, the harness) ignore them.
 */
@FunctionalInterface
public interface FeatureRegistrar {
    void register(Feature feature);

    /** Turns a toggle feature on or off as its row switch would; nothing for other registrars. */
    default void setEnabled(Feature feature, boolean on) {}

    /** Whether a toggle feature is switched on; false for other registrars. */
    default boolean enabled(Feature feature) { return false; }

    /**
     * The key bound to a feature as the settings store it ("B", "LEFT_CONTROL,B"), for hints that name it; "" or
     * null when unbound and for other registrars.
     */
    default String key(Feature feature) { return ""; }
}
