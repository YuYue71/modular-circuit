package tw.yuyue.origo.api;

/**
 * The way an add-on mod joins Origo: a class implementing this, listed under the "origo" entrypoint of the add-on's
 * fabric.mod.json. Origo calls register once at start on the client thread, after its own features and before the
 * configuration loads, so the add-on's features read their saved switches, settings and keys like built-in ones.
 * Depends on: OrigoHost. Called by: Origo.onInitializeClient (FabricLoader entrypoints "origo").
 */
public interface OrigoAddon {
    /** Registers the add-on's features, tabs and hooks through host; the host is valid for the whole session. */
    void register(OrigoHost host);
}
