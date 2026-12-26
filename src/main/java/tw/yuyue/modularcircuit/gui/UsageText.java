package tw.yuyue.modularcircuit.gui;

import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Text rules of the macro editor's argument help: how a number range reads, how one argument's description line
 * is put together and how several are joined. Pure logic, no Minecraft classes, so it can be tested directly.
 * Depends on: nothing. Used by: ArgumentHelp, CommandSuggestions.
 */
final class UsageText {
    private UsageText() {}

    /**
     * "1..10" for both bounds, ">= 1" or "<= 10" for one, "" when the argument accepts its type's whole range.
     * min and max are the argument's bounds, lo and hi the limits of its type.
     */
    static String range(BigDecimal min, BigDecimal max, BigDecimal lo, BigDecimal hi) {
        boolean low = min.compareTo(lo) > 0, high = max.compareTo(hi) < 0;
        if (low && high) return plain(min) + ".." + plain(max);
        if (low) return ">= " + plain(min);
        if (high) return "<= " + plain(max);
        return "";
    }

    /** Integer and decimal bounds of the same value read alike: "1.0" and "1" are both "1". */
    static String plain(BigDecimal value) {
        var text = value.stripTrailingZeros();
        return text.signum() == 0 ? "0" : text.toPlainString();
    }

    /** One argument as "name: description", with the range in brackets when it has one. */
    static String describe(String name, String description, String range) {
        return name + ": " + description + (range.isEmpty() ? "" : " [" + range + "]");
    }

    /** Command aliases of vanilla that share the description of the command they redirect to. */
    private static final java.util.Map<String, String> ALIASES = java.util.Map.of("tell", "msg", "w", "msg", "tp", "teleport",
            "xp", "experience", "tm", "teammsg", "?", "help");

    /** Language key part of a command or literal name: lower case, the command alias resolved, other characters "_". */
    static String keyPart(String name) {
        String n = name.toLowerCase(java.util.Locale.ROOT);
        n = ALIASES.getOrDefault(n, n);
        return n.replaceAll("[^a-z0-9_]", "_");
    }

    /**
     * Language keys that may describe a command, most specific first: mc.ui.cmd_<root>_<literal> for the first-level
     * subcommand when there is one, then mc.ui.cmd_<root>. Names are not checked against the language file here.
     */
    static List<String> descriptionKeys(String root, String literal) {
        String r = "mc.ui.cmd_" + keyPart(root);
        return literal == null ? List.of(r) : List.of(r + "_" + keyPart(literal), r);
    }

    /**
     * The keywords that may follow, sorted and as many as fit in limit characters, ", " apart. When some are left out the
     * line ends with ", \u2026 (n)" where n is how many there are in all. Empty for no keywords.
     */
    static String keywords(java.util.Collection<String> names, int limit) {
        var sorted = new java.util.ArrayList<>(new java.util.TreeSet<>(names));
        String all = String.join(", ", sorted);
        if (all.length() <= limit) return all;
        String tail = ", \u2026 (" + sorted.size() + ")";
        var text = new StringBuilder();
        for (String name : sorted) {
            String piece = (text.length() == 0 ? "" : ", ") + name;
            if (text.length() + piece.length() + tail.length() > limit) break;
            text.append(piece);
        }
        // A first keyword that alone is too long is cut instead.
        if (text.length() == 0) return sorted.get(0).substring(0, Math.max(0, limit - 1)) + "\u2026 (" + sorted.size() + ")";
        return text + tail;
    }

    /** Joins descriptions with " | ", each once and in order, and cuts the end with "..." past the limit. */
    static String join(List<String> parts, int limit) {
        var text = String.join(" | ", new LinkedHashSet<>(parts));
        return text.length() <= limit ? text : text.substring(0, Math.max(0, limit - 3)) + "...";
    }
}
