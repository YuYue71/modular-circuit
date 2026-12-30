package tw.yuyue.origo.gui;

import java.util.*;
import tw.yuyue.origo.api.Feature;

/**
 * Presentation map for the settings screen: a few broad tabs, each a flat list.
 * The tabs follow a classification the user drew up with the players of the private servers the mod serves
 * (user decision): visual information, assist features, vanilla fixes, tools and general. An add-on mod appends tabs of
 * its own after these (addTab, through OrigoHost.tab). Related features
 * stay adjacent through ORDER, separated only by a small gap, with no nested folding. Ids, saved settings and hotkeys
 * stay on the features, so moving a feature between tabs changes nothing a player saved; this only decides where a
 * feature is shown. A feature missing here falls back to its own category(), so third-party features still appear.
 * Depends on: api.Feature. Used by: OrigoScreen, SettingRows.
 */
public final class Catalog {
    private Catalog() {}

    /** The built-in tabs, always shown. */
    private static final List<String> BUILT_IN = List.of("visual", "assist", "fixes", "tools", "general");

    /**
     * Tab order: the built-in tabs, then each add-on tab in the order addTab got them. Changed only at start, while
     * add-ons register (client thread, before any screen opens); read-only views elsewhere.
     */
    private static final List<String> TABS = new ArrayList<>(BUILT_IN);
    public static final List<String> CATEGORIES = Collections.unmodifiableList(TABS);

    /** Whether a tab is one of the built-in ones, which show even when empty; an add-on tab shows only with features. */
    public static boolean builtIn(String tab) { return BUILT_IN.contains(tab); }

    /**
     * Adds an add-on tab after the existing ones, with its display order (runs of feature ids, as ORDER). Its title is
     * the translation mc.category.<id>, which the add-on ships. An id already taken changes nothing.
     */
    public static void addTab(String id, List<List<String>> order) {
        if (TABS.contains(id)) return;
        TABS.add(id);
        ORDER.put(id, order);
        place(id, order);
    }

    /**
     * Display order per tab; each inner list is a run of related features drawn without a gap. Children (parentId)
     * show under their parent wherever they are listed; they are listed after it to keep their own order.
     */
    private static final Map<String, List<List<String>>> ORDER = new LinkedHashMap<>();
    static {
        ORDER.put("visual", List.of(
                List.of("visual_mode", "signal_path", "tick_priority", "piston_preview", "update_range", "qc"),
                List.of("block_data_editor", "entity_data_editor", "item_data_editor"),
                List.of("overlay_legend", "overlay_solo", "block_highlight", "selective_render", "compass", "marker", "marker_place"),
                List.of("light_overlay", "sculk_view", "fluid_view", "structure_scan"),
                List.of("trajectories", "gravity_preview", "explosion_preview", "motion_vectors"),
                List.of("entity_ids", "item_info", "item_highlight", "biome_view")));
        ORDER.put("assist", List.of(
                List.of("mining_trace", "safe_walk", "auto_mount", "liquid_interact", "rotation_lock", "enderman_look"),
                List.of("auto_totem", "offhand_swap", "chest_swap", "auto_elytra"),
                List.of("air_place", "insta_mine", "vein_miner"),
                List.of("liquid_filler", "spawn_proofer", "auto_sign", "book_bot", "auto_nametag"),
                List.of("auto_fish", "notebot"),
                List.of("container_search", "freecam")));
        ORDER.put("fixes", List.of(
                List.of("no_interact", "dry_riptide", "block_sync"),
                List.of("boss_stack", "name_protect", "sound_filter", "no_render", "fullbright", "portals", "note_keep_pitch")));
        ORDER.put("tools", List.of(
                List.of("scope", "event_notify", "event_view", "sequence_replay"),
                List.of("priority_calculator", "general_calculator", "timing_calculator", "container_calculator", "pearl_calculator",
                        "signal_encoder", "comparator_chain", "logic_tools", "truth_table", "karnaugh_map")));
        ORDER.put("general", List.of(
                List.of("quick_panel", "quick_panel_cursor"),
                List.of("command_keys", "command_wheel"),
                List.of("auto_reconnect", "anti_afk"),
                List.of("tick_monitor", "connection_diag", "perf_monitor"),
                List.of("elytra_experience"),
                List.of("overlay_style")));
    }

    private static final Map<String, String> CATEGORY = new HashMap<>();
    /** Position in the tab and the run it belongs to, for sorting and gaps. */
    private static final Map<String, int[]> POSITION = new HashMap<>();
    static {
        for (var tab : ORDER.entrySet()) place(tab.getKey(), tab.getValue());
    }

    /** Records the tab, position and run of every feature listed in one tab's order. */
    private static void place(String tab, List<List<String>> order) {
        int index = 0, run = 0;
        for (var ids : order) {
            for (String id : ids) { CATEGORY.put(id, tab); POSITION.put(id, new int[] {index++, run}); }
            run++;
        }
    }

    /** Tab of a feature. Children follow their parent. */
    public static String category(Feature f, Map<String, Feature> byId) {
        String parent = f.parentId();
        if (!parent.isEmpty() && byId.containsKey(parent)) return category(byId.get(parent), byId);
        String known = CATEGORY.get(f.id());
        if (known != null) return known;
        // Fallback for features not in ORDER (third-party): category first, then subcategory. Combat and movement
        // features go with the assist features; an add-on that wants a tab of its own lists them through addTab.
        String sub = switch (f.subcategory()) {
            case "combat", "movement" -> "assist";
            case "display" -> "visual";
            case "building", "inventory", "player" -> "assist";
            default -> "";
        };
        return switch (f.category()) {
            case "visual" -> "visual";
            case "tools" -> "tools";
            case "fixes" -> sub.isEmpty() ? "fixes" : sub;
            case "features" -> sub.isEmpty() ? "assist" : sub;
            default -> sub.isEmpty() ? "general" : sub;
        };
    }

    /** Sort key inside a tab; unknown features go last in registration order. */
    public static int order(Feature f) { int[] p = POSITION.get(f.id()); return p == null ? Integer.MAX_VALUE : p[0]; }

    /** Run index inside a tab; a change of run between two rows draws a small gap. -1 when unknown. */
    public static int run(Feature f) { int[] p = POSITION.get(f.id()); return p == null ? -1 : p[1]; }

    /** Section of a setting in the settings screen. Feature-specific layouts first, then the setting's own. */
    public static String section(Feature f, tw.yuyue.origo.api.Setting<?> s) {
        if (f.id().equals("signal_path")) return switch (s.id()) {
            case "direction", "live", "observers", "values", "arrows", "loops" -> "general";
            case "budget" -> "advanced";
            case "opacity", "xray", "background", "local_opacity", "local_xray", "local_background" -> "appearance";
            default -> "timing";
        };
        return s.section();
    }
}
