package tw.yuyue.origo.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.nio.file.Path;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import tw.yuyue.origo.api.*;

/** All mutations and callbacks run on the client thread. */
public final class FeatureManager implements FeatureRegistrar {
    public static final String DEFAULT_MENU = "Y,C";
    /** 2.2: a single key. Y + C still opens the menu: Shortcut lets Y act on release when Y + C was not pressed. */
    public static final String DEFAULT_MASTER = "Y";
    private Runnable screenOpened = () -> {};
    public void setScreenListener(Runnable listener) { screenOpened = Objects.requireNonNull(listener); }
    private final ConfigStore store;
    private final Map<String, Feature> registry = new LinkedHashMap<>();
    private final Map<String, String> keys = new HashMap<>();
    private final Map<String, String> modes = new HashMap<>();
    /** Enabled command macro keys, read live from CommandKeys. */
    private Supplier<List<String>> commandKeys = List::of;
    private int inputEpoch;
    public int inputEpoch() { return inputEpoch; }
    public void invalidateInput() { inputEpoch++; releaseAll(); }
    public void setCommandKeys(Supplier<List<String>> keys) { commandKeys = Objects.requireNonNull(keys); }
    public boolean usedByCommand(String key) {
        return !key.isBlank() && commandKeys.get().stream().anyMatch(other -> sameKeys(key, other));
    }

    private static Set<String> keySet(String key) {
        return new HashSet<>(Arrays.asList(key.toUpperCase(Locale.ROOT).split(",")));
    }

    public static boolean sameKeys(String a, String b) {
        if (a.isBlank() || b.isBlank()) return false;
        return keySet(a).equals(keySet(b));
    }

    /** Whether another shortcut uses this key. A withheld feature (addWithhold) counts as absent. */
    public boolean conflict(Feature except, String key) {
        return sameKeys(menuKey,key) || sameKeys(masterKey,key) || usedByCommand(key)
                || registry.values().stream().anyMatch(other -> other != except && !withheld(other) && sameKeys(key(other),key));
    }

    /**
     * Whether another configured shortcut holds every key of this one and more, as Y + C does for Y. Order is
     * ignored, so a few unreachable chords also count; they only delay this key to its release.
     */
    public boolean extended(String key) {
        if (key.isBlank()) return false;
        Set<String> own = keySet(key);
        Predicate<String> longer = other -> {
            if (other.isBlank()) return false;
            Set<String> keys = keySet(other);
            return keys.size() > own.size() && keys.containsAll(own);
        };
        return longer.test(menuKey) || longer.test(masterKey) || commandKeys.get().stream().anyMatch(longer)
                || registry.values().stream().anyMatch(f -> !withheld(f) && longer.test(key(f)));
    }

    public String mode(Feature f) { return modes.get(f.id()); }
    public void setMode(Feature f, String value) {
        if (!f.triggerModes().contains(value)) throw new IllegalArgumentException(value);
        release(f);
        modes.put(f.id(),value);
        changed();
    }
    public void hold(Feature f) {
        if (allowed(f) && f instanceof ContinuousFeature && held.add(f.id())) sync(f);
    }

    private final Set<String> enabled = new HashSet<>();
    private final Set<String> held = new HashSet<>();
    private final Map<String, ContinuousFeature> running = new LinkedHashMap<>();
    private String menuKey = DEFAULT_MENU;
    private String masterKey = DEFAULT_MASTER;
    private boolean master = true;
    private boolean inWorld;
    private JsonObject data;
    private int saveDelay;
    private BiConsumer<String, Exception> error = (id, e) -> e.printStackTrace();

    public FeatureManager(Path file) { store = new ConfigStore(file); }
    public void setErrorHandler(BiConsumer<String, Exception> handler) { error = Objects.requireNonNull(handler); }
    public List<Feature> features() { return List.copyOf(registry.values()); }
    public boolean master() { return master; }
    public String menuKey() { return menuKey; }
    public String masterKey() { return masterKey; }
    public String key(Feature f) { return keys.get(f.id()); }
    public boolean enabled(Feature f) { return enabled.contains(f.id()); }
    public boolean active(Feature f) { return running.containsKey(f.id()); }

    @Override
    public void register(Feature f) {
        if (data != null) throw new IllegalStateException("Register features before load");
        if (!f.id().matches("[a-z0-9_]+") || !f.category().matches("[a-z0-9_]+")
                || registry.containsKey(f.id())) throw new IllegalArgumentException(f.id());
        Set<String> names = new HashSet<>();
        for (Setting<?> s : f.settings()) {
            if (!names.add(s.id())) throw new IllegalArgumentException(f.id() + "." + s.id());
        }
        var choices = f.triggerModes();
        if (choices.isEmpty() || !Set.of("press","release","hold","inverse","toggle","double").containsAll(choices))
            throw new IllegalArgumentException("Invalid trigger modes for " + f.id());
        modes.put(f.id(),choices.get(0));
        registry.put(f.id(), f);
        keys.put(f.id(), f.defaultKey());
        if (f instanceof ToggleFeature t && t.defaultEnabled()) enabled.add(f.id());
    }

    // ---- quick panels (2.2): up to PANELS panels of pinned features, each with its own place and fold -------------
    /** Number of quick panels and the most features one panel holds (user decisions, 2.2). */
    public static final int PANELS = 6, PANEL_SIZE = 20;
    private final List<List<String>> pins = new ArrayList<>();
    private final int[] panelX = new int[PANELS], panelY = new int[PANELS];
    private final boolean[] panelCollapsed = new boolean[PANELS];
    {
        for (int i = 0; i < PANELS; i++) pins.add(new ArrayList<>());
        Arrays.fill(panelX, -1);
        Arrays.fill(panelY, -1);
    }

    /**
     * Pinned feature ids of one panel in order, stored in general.quickPanels. An id is in one panel at most. Ids of
     * features not registered now (a removed feature, a third-party one not loaded) stay in the list so they come
     * back with it, but are never shown and do not count toward PANEL_SIZE.
     */
    public List<String> pins(int panel) { return Collections.unmodifiableList(pins.get(panel)); }
    /** The panel holding this feature, or -1. */
    public int panelOf(Feature f) {
        for (int i = 0; i < PANELS; i++) if (pins.get(i).contains(f.id())) return i;
        return -1;
    }
    public boolean pinned(Feature f) { return panelOf(f) >= 0; }
    /** Registered, pinnable features in a panel: what it shows and what PANEL_SIZE limits. */
    public int pinCount(int panel) {
        int n = 0;
        for (String id : pins.get(panel)) { Feature f = registry.get(id); if (f != null && pinnable(f)) n++; }
        return n;
    }
    /**
     * Pins a feature at the end of a panel, moving it out of another panel, or unpins it with panel -1. Refused for
     * a feature that cannot be pinned and for a full panel.
     */
    public void setPinned(Feature f, int panel) {
        int now = panelOf(f);
        if (panel == now || panel >= PANELS) return;
        if (panel >= 0 && (!pinnable(f) || pinCount(panel) >= PANEL_SIZE)) return;
        if (now >= 0) pins.get(now).remove(f.id());
        if (panel >= 0) pins.get(panel).add(f.id());
        changed();
    }
    /** Hold features need a held key, and the quick panel (and its cursor key) cannot sit on itself. */
    public static boolean pinnable(Feature f) { return !(f instanceof HoldFeature) && !f.id().startsWith("quick_panel"); }
    /** Moves a pinned id to index (clamped) in a panel, also from another panel unless that one is full. */
    public void movePin(String id, int panel, int index) {
        int from = -1;
        for (int i = 0; i < PANELS; i++) if (pins.get(i).contains(id)) from = i;
        if (from < 0 || panel < 0 || panel >= PANELS) return;
        Feature f = registry.get(id);
        if (from != panel && f != null && pinCount(panel) >= PANEL_SIZE) return;
        pins.get(from).remove(id);
        var list = pins.get(panel);
        list.add(Math.max(0, Math.min(index, list.size())), id);
        changed();
    }
    /** A panel's top left corner in GUI pixels, or -1 for its default place. */
    public int panelX(int panel) { return panelX[panel]; }
    public int panelY(int panel) { return panelY[panel]; }
    public boolean panelCollapsed(int panel) { return panelCollapsed[panel]; }
    public void setPanel(int panel, int x, int y, boolean collapsed) {
        if (x == panelX[panel] && y == panelY[panel] && collapsed == panelCollapsed[panel]) return;
        panelX[panel] = x; panelY[panel] = y; panelCollapsed[panel] = collapsed;
        changed();
    }

    /** Places the player gave the data editors' panels by dragging them, stored in general.editorPlaces. */
    private final Map<String, int[]> places = new HashMap<>();
    @Override public int[] place(String panel) {
        int[] at = places.get(panel);
        return at == null ? null : at.clone();
    }
    @Override public void setPlace(String panel, int[] at) {
        if (at == null ? places.remove(panel) == null : Arrays.equals(places.put(panel, new int[] {at[0], at[1]}), at)) return;
        changed();
    }

    /** Heights the player gave the data editors' panels by pulling their bottom edge, stored in general.editorHeights. */
    private final Map<String, Integer> heights = new HashMap<>();
    @Override public int height(String panel) { return heights.getOrDefault(panel, 0); }
    @Override public void setHeight(String panel, int height) {
        Integer before = height <= 0 ? heights.remove(panel) : heights.put(panel, height);
        if (before == null ? height <= 0 : before == height) return;
        changed();
    }

    /** Reads one panel's ids, skipping malformed ones and ids already in an earlier panel. */
    private void readPins(JsonElement list, int panel) {
        if (!(list instanceof JsonArray array)) return;
        for (JsonElement e : array) {
            if (!(e instanceof JsonPrimitive id) || !id.isString() || !id.getAsString().matches("[a-z0-9_]+")) continue;
            String value = id.getAsString();
            boolean taken = false;
            for (var other : pins) taken |= other.contains(value);
            if (!taken) pins.get(panel).add(value);
        }
    }

    private void readPanel(JsonObject panel, int index) {
        Double px = number(panel, "x"), py = number(panel, "y");
        panelX[index] = px == null ? -1 : px.intValue();
        panelY[index] = py == null ? -1 : py.intValue();
        panelCollapsed[index] = bool(panel, "collapsed", false);
    }

    private boolean uiBlur = true;
    /** Frosted backdrop of the settings screens, stored in general.uiBlur. */
    public boolean uiBlur() { return uiBlur; }
    public void setUiBlur(boolean on) { uiBlur = on; changed(); }

    /** Default interface brightness: dark grey (30 since 2.3, 50 in 2.2). 0 is the near-black of the first 2.2 restyle, which hid in caves. */
    public static final int UI_BRIGHTNESS = 30;
    /**
     * Interface look (2.2), stored in general.uiBrightness, uiAccent and uiRainbow. Kept as settings so the settings
     * screen shows them with the shared rows; Theme reads them once a frame, so a change shows at once.
     */
    private final Setting<Integer> uiBrightness = Setting.integer("brightness", UI_BRIGHTNESS, 0, 100);
    private final Setting<String> uiAccent = Setting.color("accent", "#E6E8EE");
    private final Setting<Boolean> uiRainbow = Setting.bool("rainbow", false);
    public List<Setting<?>> uiSettings() { return List.of(uiBrightness, uiAccent, uiRainbow); }

    public int uiBrightness() { return uiBrightness.get(); }
    public String uiAccent() { return uiAccent.get(); }
    public boolean uiRainbow() { return uiRainbow.get(); }

    /** Reads one interface setting, keeping its default when the stored value is missing or invalid. */
    private static void read(JsonObject obj, String key, Setting<?> setting) {
        if (obj.get(key) instanceof JsonPrimitive p) setting.parse(p.getAsString());
    }

    public void setMenuKey(String key) { menuKey = key; changed(); }
    public void setMasterKey(String key) { masterKey = key; changed(); }
    public void setKey(Feature f, String key) {
        release(f);
        keys.put(f.id(), key);
        changed();
    }

    public void setMaster(boolean state) {
        inputEpoch++;
        master = state;
        held.clear();
        registry.values().forEach(this::sync);
        changed();
    }

    public void setEnabled(Feature f, boolean state) {
        if (!(f instanceof ToggleFeature)) return;
        if (state) enabled.add(f.id());
        else enabled.remove(f.id());
        sync(f);
        changed();
    }

    public boolean modified(Feature f) {
        return !key(f).equals(f.defaultKey()) || !mode(f).equals(f.triggerModes().get(0))
                || (f instanceof ToggleFeature t && enabled(f) != t.defaultEnabled())
                || f.settings().stream().anyMatch(Setting::modified);
    }

    public void reset(Feature f) {
        f.settings().forEach(Setting::reset);
        setKey(f, f.defaultKey());
        setMode(f, f.triggerModes().get(0));
        if (f instanceof ToggleFeature t) setEnabled(f, t.defaultEnabled());
    }

    private boolean allowed(Feature f) {
        return master && (!f.requiresWorld() || inWorld) && !withheld(f);
    }

    /*
     * Withholding (OrigoHost.withhold): an add-on can hold features back, for example below a permission level. A
     * withheld feature is paused as the master switch pauses it, its switches and keys kept, and a key on it does
     * nothing; the menu leaves it out. Tests add up; none is set until an add-on sets one, so tests and other callers
     * see no change. gates counts the changes (regate), so screens and key bindings can tell when to catch up.
     */
    private Predicate<Feature> withhold = f -> false;
    private int gates;
    /** Adds a test that holds features back; any test answering true withholds a feature. Call regate after a change. */
    public void addWithhold(Predicate<Feature> test) { withhold = withhold.or(Objects.requireNonNull(test)); }
    /** Whether a withhold test holds this feature back now. */
    public boolean withheld(Feature f) { return withhold.test(f); }
    /** Number of withhold changes so far; a screen or key map built at another count is out of date. */
    public int gates() { return gates; }
    /** A change of what the withhold tests answer: held keys of withheld features let go, every feature resyncs. */
    public void regate() {
        gates++;
        inputEpoch++;
        held.removeIf(id -> {
            Feature f = registry.get(id);
            return f != null && withheld(f);
        });
        registry.values().forEach(this::sync);
    }

    public void trigger(Feature f) {
        if (!allowed(f)) return;
        if (f instanceof ActionFeature a) {
            try {
                a.execute();
                if (a instanceof ScreenProvider) screenOpened.run();
            }
            catch (RuntimeException e) { error.accept(f.id(), e); }
        } else if (f instanceof HoldFeature) {
            held.add(f.id());
            sync(f);
        } else setEnabled(f, !enabled(f));
    }

    public void release(Feature f) {
        if (held.remove(f.id())) sync(f);
    }

    public void releaseAll() {
        if (!held.isEmpty()) registry.values().forEach(this::release);
    }

    private void stop(Feature f) {
        ContinuousFeature removed = running.remove(f.id());
        if (removed != null) {
            if (f.id().equals("command_keys")) inputEpoch++;
            try { removed.onDisable(); }
            catch (RuntimeException e) { error.accept(f.id(), e); }
        }
    }

    private void fail(Feature f, RuntimeException e) {
        held.remove(f.id());
        enabled.remove(f.id());
        stop(f);
        changed();
        error.accept(f.id(), e);
    }

    private void sync(Feature f) {
        if (!(f instanceof ContinuousFeature c)) return;
        boolean desired = held.contains(f.id()) ? !"inverse".equals(mode(f)) : enabled(f);
        if (!allowed(f) || !desired) stop(f);
        else if (running.putIfAbsent(f.id(), c) == null) {
            try { c.onEnable(); }
            catch (RuntimeException e) { fail(c, e); }
        }
    }

    public void tick(boolean worldPresent) {
        if (inWorld != worldPresent) {
            if (!worldPresent) leaveWorld();
            else {
                inWorld = true;
                registry.values().forEach(this::sync);
            }
        }
        dispatch(ContinuousFeature.class, ContinuousFeature::tick);
        if (saveDelay > 0 && --saveDelay == 0) save();
    }

    /**
     * Per-feature cost in nanoseconds, summed per callback type since the last reset. Only collected
     * while profiling is on (the performance monitor), so normal play pays nothing.
     */
    public static volatile boolean profiling;
    private static final Map<String, long[]> COST = new HashMap<>();
    public static synchronized Map<String, long[]> takeCosts() {
        var copy = new HashMap<String, long[]>();
        COST.forEach((k, v) -> copy.put(k, v.clone()));
        COST.clear();
        return copy;
    }

    public <T> void dispatch(Class<T> type, Consumer<T> callback) {
        if (running.isEmpty()) return;
        boolean measure = profiling;
        int slot = type == ContinuousFeature.class ? 0 : type == WorldRenderer.class ? 1 : 2;
        for (ContinuousFeature c : List.copyOf(running.values())) {
            if (!active(c) || !type.isInstance(c)) continue;
            long start = measure ? System.nanoTime() : 0;
            try { callback.accept(type.cast(c)); }
            catch (RuntimeException e) { fail(c, e); }
            if (measure) {
                long spent = System.nanoTime() - start;
                synchronized (FeatureManager.class) { COST.computeIfAbsent(c.id(), k -> new long[3])[slot] += spent; }
            }
        }
    }

    public void leaveWorld() {
        inputEpoch++;
        inWorld = false;
        held.clear();
        registry.values().forEach(this::sync);
    }

    public void shutdown() {
        held.clear();
        registry.values().forEach(this::stop);
        save();
    }

    public void changed() { saveDelay = 10; }

    private static JsonObject child(JsonObject parent, String key) {
        if (!(parent.get(key) instanceof JsonObject)) parent.add(key, new JsonObject());
        return parent.getAsJsonObject(key);
    }

    private static String text(JsonObject obj, String key, String fallback) {
        return obj.get(key) instanceof JsonPrimitive p && p.isString() ? p.getAsString() : fallback;
    }

    private static boolean bool(JsonObject obj, String key, boolean fallback) {
        return obj.get(key) instanceof JsonPrimitive p && p.isBoolean() ? p.getAsBoolean() : fallback;
    }

    // Split the old nested QC preference once. Keep the original object intact for downgrades.
    private void migrateQc(JsonObject entries) {
        if (!registry.containsKey("qc") || entries.has("qc")
                || !(entries.get("power") instanceof JsonObject power)
                || !(power.get("settings") instanceof JsonObject old)) return;
        var qc = child(entries, "qc");
        qc.addProperty("enabled", bool(power, "enabled", false) && bool(old, "qc", true));
        var settings = child(qc, "settings");
        for (String key : List.of("arrows", "numbers", "pointed", "radius", "opacity", "xray"))
            if (old.has(key)) settings.add(key, old.get(key).deepCopy());
    }

    private void migrateOrder(JsonObject entries) {
        if (!registry.containsKey("signal_path") || registry.containsKey("update_order")
                || !(entries.get("update_order") instanceof JsonObject old)) return;
        JsonObject path=child(entries,"signal_path");
        JsonObject settings=child(path,"settings");
        boolean enabled=bool(old,"enabled",false);
        if (enabled) path.addProperty("enabled",true);
        if (!settings.has("local")) settings.addProperty("local",enabled);
        if (text(path,"hotkey","").isBlank() && !text(old,"hotkey","").isBlank()) {
            path.addProperty("hotkey",text(old,"hotkey",""));
            path.addProperty("mode",text(old,"mode","toggle"));
        }
        if (old.get("settings") instanceof JsonObject source) {
            for (String id : List.of("measured","micro","reference","arrows","lifetime","opacity","xray","background")) {
                String key=switch(id) {
                    case "measured","micro","reference" -> id;
                    default -> "local_"+id;
                };
                if (!settings.has(key) && source.has(id)) settings.add(key,source.get(id).deepCopy());
            }
        }
        entries.remove("update_order");
    }

    /**
     * 2.0 merged Rapid Fire (bow_spam) into Fast Use: an enabled Rapid Fire turns Fast Use on with the bow toggle on,
     * a disabled one leaves the bow toggle off, its charge time becomes the bow charge time and its keybind carries
     * over when Fast Use has none. The old entry is dropped, as with the other merges.
     */
    private void migrateBowSpam(JsonObject entries) {
        if (!registry.containsKey("fast_use") || registry.containsKey("bow_spam")
                || !(entries.get("bow_spam") instanceof JsonObject old)) return;
        JsonObject use=child(entries,"fast_use");
        JsonObject settings=child(use,"settings");
        boolean enabled=bool(old,"enabled",false);
        if (enabled) use.addProperty("enabled",true);
        if (!settings.has("bow")) settings.addProperty("bow",enabled);
        if (!settings.has("bow_charge_ms") && old.get("settings") instanceof JsonObject previous) {
            // charge_ms is milliseconds, the 1.x charge_ticks is game ticks; the new setting spans 200 to 1000 ms.
            Double ms=number(previous,"charge_ms");
            Double ticks=number(previous,"charge_ticks");
            if (ms==null && ticks!=null) ms=ticks*50;
            if (ms!=null) settings.addProperty("bow_charge_ms",(int) Math.round(Math.max(200,Math.min(1000,ms))));
        }
        if (text(use,"hotkey","").isBlank() && !text(old,"hotkey","").isBlank()) {
            use.addProperty("hotkey",text(old,"hotkey",""));
            use.addProperty("mode",text(old,"mode","toggle"));
        }
        entries.remove("bow_spam");
    }

    /**
     * 4.1.0 saved the Elytra experience's firework gain per flight duration (boost_small, boost_medium, boost_large;
     * shown only with an add-on that unlocks tuning); later versions keep a base and a ratio per level (user request
     * 2026-12-31). The base is the duration 1 gain and the ratio how much more duration 2 gave, so evenly growing
     * values such as 3.4, 6.8 and 13.6 carry over exactly; duration 3 is then derived, not kept. Values still at the
     * old defaults (10, 16, 22) are left to the new defaults (1.33 and 73%: 1.33, 2.3, 4), and boost_percent still at
     * its old default 0.28 is dropped too, since the save writes every value and the new gains are tuned with the new
     * bonus factor 2.44 (0.28 with them would add about 1% a firework); a key missing or not a finite number reads as its
     * old default. The old gain keys stay in the file.
     */
    private void migrateFireworkGain(JsonObject entries) {
        if (!registry.containsKey("elytra_experience") || !(entries.get("elytra_experience") instanceof JsonObject e)
                || !(e.get("settings") instanceof JsonObject settings)
                || settings.has("boost_base") || settings.has("boost_ratio")) return;
        double small = gain(settings, "boost_small", 10), medium = gain(settings, "boost_medium", 16),
                large = gain(settings, "boost_large", 22);
        if (small == 10 && medium == 16 && large == 22) {
            Double percent = number(settings, "boost_percent");
            if (percent != null && percent == 0.28) settings.remove("boost_percent");
            return;
        }
        settings.addProperty("boost_base", Math.max(0, Math.min(200, small)));
        // With a zero duration 1 gain no ratio fits; the ratio keeps its default and the base its zero.
        if (small > 0) settings.addProperty("boost_ratio", Math.max(0, Math.min(1000, (medium / small - 1) * 100)));
    }

    /** A saved firework gain of 4.1.0, or the default it had when the key is missing or not a finite number. */
    private static double gain(JsonObject settings, String key, double fallback) {
        Double v = number(settings, key);
        return v != null && Double.isFinite(v) ? v : fallback;
    }

    /**
     * Speed Mine's boost used to include skipping the 5 tick pause between blocks; the pause is now its own
     * break_cooldown_ms (default 0). A saved boost of false meant the vanilla pause, so it becomes 250 ms.
     */
    private void migrateBreakCooldown(JsonObject entries) {
        if (!registry.containsKey("speed_mine") || !(entries.get("speed_mine") instanceof JsonObject mine)
                || !(mine.get("settings") instanceof JsonObject settings)
                || settings.has("break_cooldown_ms") || !settings.has("boost")) return;
        if (settings.get("boost") instanceof JsonPrimitive p && p.getAsString().equals("false"))
            settings.addProperty("break_cooldown_ms",250);
    }

    private static Double number(JsonObject obj, String key) {
        if (!(obj.get(key) instanceof JsonPrimitive p)) return null;
        try {
            double v=Double.parseDouble(p.getAsString());
            return Double.isFinite(v) ? v : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public void load() {
        if (data != null) throw new IllegalStateException("Already loaded");
        data = store.load(e -> error.accept("config", e));
        JsonObject general = child(data, "general");
        master = bool(general, "master", true);
        menuKey = text(general, "openMenu", DEFAULT_MENU);
        masterKey = text(general, "masterKey", DEFAULT_MASTER);
        uiBlur = bool(general, "uiBlur", true);
        read(general, "uiBrightness", uiBrightness);
        read(general, "uiAccent", uiAccent);
        read(general, "uiRainbow", uiRainbow);
        if (general.get("quickPanels") instanceof JsonArray panels) {
            for (int i = 0; i < PANELS && i < panels.size(); i++) {
                if (!(panels.get(i) instanceof JsonObject panel)) continue;
                readPins(panel.get("pins"), i);
                readPanel(panel, i);
            }
        } else {
            // Builds of 2.2 before multiple panels kept one list in general.pins and its place in general.quickPanel.
            readPins(general.get("pins"), 0);
            readPanel(child(general, "quickPanel"), 0);
        }
        if (general.get("editorPlaces") instanceof JsonObject saved) {
            for (var e : saved.entrySet()) {
                if (!(e.getValue() instanceof JsonObject at)) continue;
                Double px = number(at, "x"), py = number(at, "y");
                if (px != null && py != null && px >= 0 && py >= 0) places.put(e.getKey(), new int[] {px.intValue(), py.intValue()});
            }
        }
        if (general.get("editorHeights") instanceof JsonObject saved) {
            for (var e : saved.entrySet()) {
                if (e.getValue().isJsonPrimitive() && e.getValue().getAsJsonPrimitive().isNumber() && e.getValue().getAsInt() > 0)
                    heights.put(e.getKey(), e.getValue().getAsInt());
            }
        }
        JsonObject entries = child(data, "features");
        if (registry.containsKey("visual_mode") && entries.get("visual_mode") instanceof JsonObject overlay) {
            var settings=child(overlay,"settings");
            settings.remove("hud_entity_ids");
            settings.remove("line_entity_ids");
            if (settings.has("layout")) {
                var keys=new ArrayList<>(Arrays.asList(text(settings,"layout","").split(",")));
                if (keys.removeIf("entity_ids"::equals)) settings.addProperty("layout",String.join(",",keys));
            }
            String oldView=text(settings,"view","");
            if (Set.of("full","focus","compact","target").contains(oldView)) {
                // Before the toggle was introduced, Full meant bypass the shared renderer.
                overlay.addProperty("enabled",!oldView.equals("full"));
                settings.addProperty("range",oldView.equals("full")?"focus":oldView);
                boolean filtered=settings.entrySet().stream().anyMatch(e->
                        e.getKey().startsWith("hud_") && !bool(settings,e.getKey(),true));
                settings.addProperty("view",filtered?"custom":"smart");
            }
        }
        migrateQc(entries);
        migrateOrder(entries);
        migrateBowSpam(entries);
        migrateBreakCooldown(entries);
        migrateFireworkGain(entries);
        // Old versions serialized the default cap even when the user never edited it.
        if (registry.containsKey("selective_render") && !entries.has("selective_render")
                && entries.get("signal_path") instanceof JsonObject path
                && path.get("settings") instanceof JsonObject previous && previous.get("budget") instanceof JsonPrimitive limit
                && limit.getAsString().equals("256"))
            previous.remove("budget");
        if (registry.containsKey("sequence_replay") && entries.get("sequence_record") instanceof JsonObject old) {
            JsonObject merged=child(entries,"sequence_replay");
            if (text(merged,"hotkey","").isBlank() && !text(old,"hotkey","").isBlank()) {
                merged.addProperty("hotkey",text(old,"hotkey",""));
                merged.addProperty("mode",text(old,"mode","press"));
            }
            JsonObject config=child(merged,"settings");
            if (!config.has("limit") && old.get("settings") instanceof JsonObject previous && previous.has("limit"))
                config.add("limit",previous.get("limit").deepCopy());
            entries.remove("sequence_record");
        }
        for (Feature f : registry.values()) {
            JsonObject entry = child(entries, f.id());
            keys.put(f.id(), text(entry, "hotkey", f.defaultKey()));
            String mode = text(entry, "mode", "");
            if (f.triggerModes().contains(mode)) modes.put(f.id(),mode);
            if (f instanceof ToggleFeature t) {
                if (bool(entry, "enabled", t.defaultEnabled())) enabled.add(f.id());
                else enabled.remove(f.id());
            }
            JsonObject params = child(entry, "settings");
            for (Setting<?> s : f.settings()) {
                JsonElement value = params.get(s.id());
                // Renamed settings keep the value saved under an older id, converted when the unit changed
                // (2.0: game ticks or seconds to milliseconds). The old key stays in the file for downgrades.
                for (String old : s.aliases()) {
                    if (value != null) break;
                    var stored = params.get(old);
                    if (stored != null && stored.isJsonPrimitive()) value = new JsonPrimitive(s.legacy(old, stored.getAsString()));
                    else value = stored;
                }
                if (value != null && (!value.isJsonPrimitive() || !s.parse(value.getAsString()))) {
                    s.reset();
                    error.accept(f.id(), new IllegalArgumentException(s.id()));
                }
            }
        }
        registry.values().forEach(this::sync);
        changed();
    }

    public void save() {
        if (data == null) return;
        saveDelay = 0;
        JsonObject next = data.deepCopy();
        next.addProperty("schemaVersion", 1);
        JsonObject general = child(next, "general");
        general.addProperty("master", master);
        general.addProperty("openMenu", menuKey);
        general.addProperty("masterKey", masterKey);
        general.addProperty("uiBlur", uiBlur);
        // The restriction lock of 3.0 to 3.1 is gone; drop what it saved.
        general.remove("cheatRestrictions");
        general.remove("cheatKey");
        general.addProperty("uiBrightness", uiBrightness.get());
        general.addProperty("uiAccent", uiAccent.get());
        general.addProperty("uiRainbow", uiRainbow.get());
        // The cheat tier locks of 2.3 and 2.4 are gone (user decision: as if they never existed); drop what they saved.
        general.remove("unlockInfo");
        general.remove("unlockAction");
        general.remove("pins");
        general.remove("quickPanel");
        var panels = new JsonArray();
        for (int i = 0; i < PANELS; i++) {
            var panel = new JsonObject();
            var list = new JsonArray();
            for (String id : pins.get(i)) list.add(id);
            panel.add("pins", list);
            panel.addProperty("x", panelX[i]);
            panel.addProperty("y", panelY[i]);
            panel.addProperty("collapsed", panelCollapsed[i]);
            panels.add(panel);
        }
        general.add("quickPanels", panels);
        var saved = new JsonObject();
        for (var e : new TreeMap<>(places).entrySet()) {
            var at = new JsonObject();
            at.addProperty("x", e.getValue()[0]);
            at.addProperty("y", e.getValue()[1]);
            saved.add(e.getKey(), at);
        }
        general.add("editorPlaces", saved);
        var tall = new JsonObject();
        for (var e : new TreeMap<>(heights).entrySet()) tall.addProperty(e.getKey(), e.getValue());
        general.add("editorHeights", tall);
        JsonObject entries = child(next, "features");
        for (Feature f : registry.values()) {
            JsonObject entry = child(entries, f.id());
            entry.addProperty("hotkey", key(f));
            entry.addProperty("mode", mode(f));
            if (f instanceof ToggleFeature) entry.addProperty("enabled", enabled(f));
            JsonObject params = child(entry, "settings");
            for (Setting<?> s : f.settings()) {
                if (s.get() instanceof Number n) params.addProperty(s.id(), n);
                else if (s.get() instanceof Boolean b) params.addProperty(s.id(), b);
                else params.addProperty(s.id(), s.text());
            }
        }
        if (data.equals(next) && store.exists()) return;
        try {
            store.save(next);
            data = next;
        } catch (Exception e) { error.accept("config", e); }
    }
}
