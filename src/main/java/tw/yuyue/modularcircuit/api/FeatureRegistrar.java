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

    /**
     * Where the player moved a panel of a feature (the data editors), as {x, y} of its top left corner in GUI
     * pixels; null for its own place, and always for other registrars.
     */
    default int[] place(String panel) { return null; }

    /** Keeps a panel's place for later sessions; null puts it back in its own place. Nothing for other registrars. */
    default void setPlace(String panel, int[] at) {}

    /** The height the player pulled a panel to, in GUI pixels; 0 for its own height, and always for other registrars. */
    default int height(String panel) { return 0; }

    /** Keeps a panel's height for later sessions; 0 gives it back its own. Nothing for other registrars. */
    default void setHeight(String panel, int height) {}
}
