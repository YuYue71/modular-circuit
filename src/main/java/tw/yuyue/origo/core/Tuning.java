package tw.yuyue.origo.core;

import java.util.List;
import tw.yuyue.origo.api.Setting;

/**
 * Balance tuning (user decision 2026-12-30): settings marked Setting.balance() are shown and applied only while an
 * add-on unlocks them (OrigoHost.unlockTuning, OrigoBlack). A feature passes its whole list through visible() in
 * settings(), so while locked those values are left out of loading, saving, the settings screen and its search, and
 * stay at their defaults; FeatureManager.save keeps keys it does not know, so values tuned earlier stay in the file.
 * How: the unlock comes once at start while add-ons register, before the configuration loads, so a feature's list
 * changes at most once and before anything reads it.
 * Depends on: Setting. Called by: Origo (the host's unlockTuning), features' settings(), gui.SettingRows (the tag).
 */
public final class Tuning {
    private Tuning() {}

    /** The unlocking add-on's tag text, or empty while locked. Written once at start on the client thread. */
    private static volatile String label = "";

    /** The host's unlockTuning; a blank label or a second add-on changes nothing. */
    public static void unlock(String by) {
        if (label.isEmpty() && by != null && !by.isBlank()) label = by.strip();
    }

    public static boolean unlocked() { return !label.isEmpty(); }

    /** Tag text drawn after a balance value's name, empty while locked. */
    public static String label() { return label; }

    /** all without its balance values while locked; all itself once unlocked. */
    public static List<Setting<?>> visible(List<Setting<?>> all) {
        if (unlocked()) return all;
        return all.stream().filter(s -> !s.isBalance()).toList();
    }
}
