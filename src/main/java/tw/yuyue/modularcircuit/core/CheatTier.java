package tw.yuyue.modularcircuit.core;

import java.util.Set;

/**
 * Cheat tiers (2.3): how far a feature goes beyond what a vanilla player can do, so a player can see it at a glance
 * and lock a whole tier where a server or a group asks for it.
 * - VANILLA: shows what vanilla already shows or computes from it (redstone tools, calculators, light levels,
 *   tooltips), or only helps the player's own input (guards, macros of commands they could type). Never locked.
 * - INFO: shows what a vanilla player cannot see from where they stand: through walls, far away or from a free view.
 * - ACTION: plays, moves, fights or builds for the player, or changes how their movement and actions work.
 * The tier is the player's own judgement aid, not a server rule: a server may still forbid features of any tier.
 * Children (parentId) take their parent's tier, so a lock covers their keys too. Features missing from the table,
 * such as third-party ones, count as VANILLA.
 * Depends on: nothing. Used by: FeatureManager (locks), ModularCircuitScreen (row tags).
 */
public enum CheatTier {
    VANILLA, INFO, ACTION;

    private static final Set<String> INFO_IDS = Set.of(
            "selective_render", "block_highlight", "entity_ids", "container_search", "structure_scan", "trajectories",
            "fullbright", "no_render", "freecam");

    private static final Set<String> ACTION_IDS = Set.of(
            // features: interaction, building, mining and routines
            "mining_trace", "liquid_interact", "enderman_look", "auto_totem", "offhand_swap", "chest_swap", "auto_elytra",
            "air_place", "scaffold", "fast_use", "reach", "ghost_hand", "speed_mine", "insta_mine", "vein_miner",
            "liquid_filler", "spawn_proofer", "auto_sign", "book_bot", "auto_nametag", "auto_fish", "notebot",
            "anti_hunger", "potion_saver",
            // movement
            "flight", "elytra_cruise", "trident_boost", "dry_riptide", "no_fall", "safe_walk", "velocity", "speed",
            "spider", "step", "auto_mount", "high_jump", "water_walk", "no_slow", "fluid_free", "blink",
            // combat
            "hitboxes", "kill_aura", "criticals", "bow_aimbot", "crystal_aura", "bed_aura", "anchor_aura",
            // general: automation that acts for the player
            "sequence_replay", "auto_log", "anti_afk", "client_timer");

    /** Tier of a feature id from the table; a child passes its parent's id. */
    public static CheatTier of(String id) {
        if (INFO_IDS.contains(id)) return INFO;
        if (ACTION_IDS.contains(id)) return ACTION;
        return VANILLA;
    }
}
