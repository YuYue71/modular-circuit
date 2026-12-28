package tw.yuyue.modularcircuit.gui;

import java.util.*;
import tw.yuyue.modularcircuit.api.Feature;

/**
 * Presentation map for the settings screen: a few broad tabs, each a flat list.
 * Broad names (redstone, display, features, movement, combat, general) keep every feature where a player
 * would guess it; related features stay adjacent through ORDER, separated only by a small gap, with no nested
 * folding. Ids, saved settings and hotkeys stay on the features; this only decides where a feature is shown.
 * A feature missing here falls back to its own category(), so third-party features still appear.
 * Depends on: api.Feature. Used by: ModularCircuitScreen.
 */
public final class Catalog {
    private Catalog() {}

    /** Tab order. */
    public static final List<String> CATEGORIES = List.of("redstone", "display", "features", "movement", "combat", "general");

    /** Display order per tab; each inner list is a run of related features drawn without a gap. */
    private static final Map<String, List<List<String>>> ORDER = new LinkedHashMap<>();
    static {
        ORDER.put("redstone", List.of(
                List.of("signal_path", "tick_priority", "piston_preview", "update_range"),
                List.of("visual_mode", "signal", "power", "qc", "comparator", "delay"),
                List.of("event_notify", "event_view", "scope"),
                List.of("priority_calculator", "general_calculator", "timing_calculator", "container_calculator", "pearl_calculator",
                        "signal_encoder", "comparator_chain", "logic_tools", "truth_table", "karnaugh_map"),
                List.of("block_data_editor")));
        ORDER.put("display", List.of(
                List.of("overlay_style", "overlay_legend", "overlay_solo"),
                List.of("block_highlight", "selective_render", "compass", "marker", "marker_place"),
                List.of("light_overlay", "sculk_view", "fluid_view", "structure_scan"),
                List.of("trajectories", "gravity_preview", "explosion_preview", "motion_vectors"),
                List.of("entity_ids", "item_info", "item_highlight", "container_search"),
                List.of("fullbright", "no_render", "boss_stack", "name_protect", "sound_filter", "portals"),
                List.of("freecam")));
        ORDER.put("features", List.of(
                List.of("no_interact", "mining_trace", "liquid_interact", "rotation_lock", "enderman_look"),
                List.of("auto_totem", "offhand_swap", "chest_swap", "auto_elytra"),
                List.of("block_sync", "air_place", "scaffold", "fast_use", "reach", "ghost_hand"),
                List.of("speed_mine", "insta_mine", "vein_miner"),
                List.of("liquid_filler", "spawn_proofer", "auto_sign", "book_bot", "auto_nametag"),
                List.of("auto_fish", "notebot", "anti_hunger", "potion_saver")));
        ORDER.put("movement", List.of(
                List.of("flight", "elytra_cruise", "trident_boost", "dry_riptide"),
                List.of("no_fall", "safe_walk", "velocity"),
                List.of("speed", "spider", "step", "auto_mount", "high_jump", "water_walk"),
                List.of("no_slow", "fluid_free", "blink")));
        ORDER.put("combat", List.of(
                List.of("hitboxes", "kill_aura", "criticals"),
                List.of("bow_aimbot"),
                List.of("crystal_aura", "bed_aura", "anchor_aura")));
        ORDER.put("general", List.of(
                List.of("quick_panel"),
                List.of("command_keys", "command_wheel", "sequence_replay"),
                List.of("auto_reconnect", "auto_log", "anti_afk"),
                List.of("tick_monitor", "connection_diag", "perf_monitor", "client_timer")));
    }

    private static final Map<String, String> CATEGORY = new HashMap<>();
    /** Position in the tab and the run it belongs to, for sorting and gaps. */
    private static final Map<String, int[]> POSITION = new HashMap<>();
    static {
        for (var tab : ORDER.entrySet()) {
            int index = 0, run = 0;
            for (var ids : tab.getValue()) {
                for (String id : ids) { CATEGORY.put(id, tab.getKey()); POSITION.put(id, new int[] {index++, run}); }
                run++;
            }
        }
    }

    /** Tab of a feature. Children follow their parent. */
    public static String category(Feature f, Map<String, Feature> byId) {
        String parent = f.parentId();
        if (!parent.isEmpty() && byId.containsKey(parent)) return category(byId.get(parent), byId);
        String known = CATEGORY.get(f.id());
        if (known != null) return known;
        // Fallback for features not in ORDER (third-party): category first, then subcategory.
        String sub = switch (f.subcategory()) {
            case "combat" -> "combat";
            case "movement" -> "movement";
            case "display" -> "display";
            case "building", "inventory", "player" -> "features";
            default -> "";
        };
        return switch (f.category()) {
            case "visual" -> "display";
            case "tools" -> "redstone";
            case "features", "fixes" -> sub.isEmpty() ? "features" : sub;
            default -> sub.isEmpty() ? "general" : sub;
        };
    }

    /** Sort key inside a tab; unknown features go last in registration order. */
    public static int order(Feature f) { int[] p = POSITION.get(f.id()); return p == null ? Integer.MAX_VALUE : p[0]; }

    /** Run index inside a tab; a change of run between two rows draws a small gap. -1 when unknown. */
    public static int run(Feature f) { int[] p = POSITION.get(f.id()); return p == null ? -1 : p[1]; }

    /** Section of a setting in the settings screen. Feature-specific layouts first, then the setting's own. */
    public static String section(Feature f, tw.yuyue.modularcircuit.api.Setting<?> s) {
        if (f.id().equals("signal_path")) return switch (s.id()) {
            case "direction", "live", "observers", "values", "arrows", "loops" -> "general";
            case "budget" -> "advanced";
            case "opacity", "xray", "background", "local_opacity", "local_xray", "local_background" -> "appearance";
            default -> "timing";
        };
        return s.section();
    }
}
