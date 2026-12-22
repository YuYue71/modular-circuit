package tw.yuyue.modularcircuit.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.nio.file.Path;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;
import tw.yuyue.modularcircuit.api.*;

/** All mutations and callbacks run on the client thread. */
public final class FeatureManager implements FeatureRegistrar {
    public static final String DEFAULT_MENU = "Y,C";
    public static final String DEFAULT_MASTER = "Y,X";
    private Runnable screenOpened = () -> {};
    public void setScreenListener(Runnable listener) { screenOpened = Objects.requireNonNull(listener); }
    private final ConfigStore store;
    private final Map<String, Feature> registry = new LinkedHashMap<>();
    private final Map<String, String> keys = new HashMap<>();
    private final Map<String, String> modes = new HashMap<>();
    private Predicate<String> commandKey = key -> false;
    private int inputEpoch;
    public int inputEpoch() { return inputEpoch; }
    public void invalidateInput() { inputEpoch++; releaseAll(); }
    public void setCommandKeys(Predicate<String> check) { commandKey = check; }
    public boolean usedByCommand(String key) { return !key.isBlank() && commandKey.test(key); }

    public static boolean sameKeys(String a, String b) {
        if (a.isBlank() || b.isBlank()) return false;
        return new HashSet<>(Arrays.asList(a.toUpperCase(Locale.ROOT).split(",")))
                .equals(new HashSet<>(Arrays.asList(b.toUpperCase(Locale.ROOT).split(","))));
    }

    public boolean conflict(Feature except, String key) {
        return sameKeys(menuKey,key) || sameKeys(masterKey,key) || usedByCommand(key)
                || registry.values().stream().anyMatch(other -> other != except && sameKeys(key(other),key));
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
        return master && (!f.requiresWorld() || inWorld);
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

    public <T> void dispatch(Class<T> type, Consumer<T> callback) {
        if (running.isEmpty()) return;
        for (ContinuousFeature c : List.copyOf(running.values())) {
            if (!active(c) || !type.isInstance(c)) continue;
            try { callback.accept(type.cast(c)); }
            catch (RuntimeException e) { fail(c, e); }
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

    public void load() {
        if (data != null) throw new IllegalStateException("Already loaded");
        data = store.load(e -> error.accept("config", e));
        JsonObject general = child(data, "general");
        master = bool(general, "master", true);
        menuKey = text(general, "openMenu", DEFAULT_MENU);
        masterKey = text(general, "masterKey", DEFAULT_MASTER);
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
