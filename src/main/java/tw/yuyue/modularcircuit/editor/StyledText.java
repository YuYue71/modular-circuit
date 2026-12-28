package tw.yuyue.modularcircuit.editor;

import com.google.gson.JsonParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import net.minecraft.text.*;
import net.minecraft.util.Formatting;

/**
 * Names, lore lines and other text components typed as plain text with "&" codes instead of JSON (user decision:
 * no JSON, and bold, colors and the rest one click away). The panel's field shows the codes in grey with the text
 * already in its colors, the toolbar under it adds or removes a look on the selection, and the JSON the game stores
 * is made from the codes on the way out and read back into codes on the way in.
 *
 * Codes: &0 to &f the 16 colors, &#RRGGBB any color, &l bold, &o italic, &n underline, &m strikethrough, &k
 * obfuscated, &r back to the plain look, && a "&". Unlike the old chat codes, a color does not turn the other looks
 * off, so recoloring a bold word keeps it bold.
 * What you see is what you get: an item's name and lore are italic in the game unless told otherwise, so text
 * without &o is stored with italic off, and a name the game shows italic reads back with &o. A lore line's dark
 * purple counts as its plain color in the same way.
 * Only the look is kept: translated parts, key names and scores become the plain text they show.
 * Depends on: vanilla Text, Style, Text.Serialization. Used by: DataPanel. Pure apart from the game's text classes.
 */
final class StyledText {
    /** How the game draws text of a kind that has no look of its own. */
    enum Base {
        /** Entity names, text displays: white, upright. */
        PLAIN(-1, false),
        /** An item's custom name: italic. */
        NAME(-1, true),
        /** A lore line: dark purple italic. */
        LORE(0xAA00AA, true);

        final int color;
        final boolean italic;

        Base(int color, boolean italic) {
            this.color = color;
            this.italic = italic;
        }
    }

    /** One character's look; color is 0xRRGGBB or -1 for the base color. */
    record Look(int color, boolean bold, boolean italic, boolean underline, boolean strike, boolean magic) {
        static final Look NONE = new Look(-1, false, false, false, false, false);

        Look color(int c) { return new Look(c, bold, italic, underline, strike, magic); }

        boolean has(char code) {
            return switch (code) {
                case 'l' -> bold;
                case 'o' -> italic;
                case 'n' -> underline;
                case 'm' -> strike;
                case 'k' -> magic;
                default -> false;
            };
        }

        Look with(char code, boolean on) {
            return switch (code) {
                case 'l' -> new Look(color, on, italic, underline, strike, magic);
                case 'o' -> new Look(color, bold, on, underline, strike, magic);
                case 'n' -> new Look(color, bold, italic, on, strike, magic);
                case 'm' -> new Look(color, bold, italic, underline, on, magic);
                case 'k' -> new Look(color, bold, italic, underline, strike, on);
                default -> this;
            };
        }

        /** Every look this one has that other lacks, or a color going back to the base: only &r undoes those. */
        boolean drops(Look next) {
            return bold && !next.bold || italic && !next.italic || underline && !next.underline || strike && !next.strike
                    || magic && !next.magic || color != -1 && next.color == -1;
        }
    }

    static final String FORMATS = "lonmk";

    /** The text without codes, each character's look, and where each raw position falls in the plain text. */
    record Parsed(String plain, Look[] looks, int[] plainAt, Look end) {}

    private StyledText() {}

    // ---- codes ------------------------------------------------------------------------------------------------

    /** Reads code text. plainAt[i] is the plain index of raw position i (0 to raw.length()). */
    static Parsed parse(String raw) {
        var plain = new StringBuilder();
        var looks = new ArrayList<Look>();
        int[] at = new int[raw.length() + 1];
        Look cur = Look.NONE;
        int i = 0;
        while (i < raw.length()) {
            at[i] = plain.length();
            char c = raw.charAt(i);
            int used = 1;
            if (c == '&' && i + 1 < raw.length()) {
                char n = Character.toLowerCase(raw.charAt(i + 1));
                int legacy = Character.digit(n, 16);
                if (n == '&') { plain.append('&'); looks.add(cur); used = 2; }
                else if (legacy >= 0) { cur = cur.color(legacyColor(legacy)); used = 2; }
                else if (n == '#' && i + 8 <= raw.length() && hex(raw.substring(i + 2, i + 8))) {
                    cur = cur.color(Integer.parseInt(raw.substring(i + 2, i + 8), 16));
                    used = 8;
                } else if (FORMATS.indexOf(n) >= 0) { cur = cur.with(n, true); used = 2; }
                else if (n == 'r') { cur = Look.NONE; used = 2; }
                else { plain.append(c); looks.add(cur); }
            } else {
                plain.append(c);
                looks.add(cur);
            }
            for (int k = 1; k < used; k++) at[i + k] = plain.length();
            i += used;
        }
        at[raw.length()] = plain.length();
        return new Parsed(plain.toString(), looks.toArray(new Look[0]), at, cur);
    }

    private static boolean hex(String s) {
        for (int i = 0; i < s.length(); i++) if (Character.digit(s.charAt(i), 16) < 0) return false;
        return s.length() == 6;
    }

    private static int legacyColor(int index) {
        var f = Formatting.byColorIndex(index);
        return f == null || f.getColorValue() == null ? -1 : f.getColorValue();
    }

    /** The shortest code text for these characters and looks. */
    static String codes(String plain, Look[] looks) {
        var out = new StringBuilder();
        Look cur = Look.NONE;
        for (int i = 0; i < plain.length(); i++) {
            Look next = looks[i];
            if (!next.equals(cur)) {
                out.append(step(cur, next));
                cur = next;
            }
            char c = plain.charAt(i);
            out.append(c == '&' ? "&&" : String.valueOf(c));
        }
        return out.toString();
    }

    /** The codes that turn one look into another: added looks alone when nothing is undone, else &r and all. */
    static String step(Look from, Look to) {
        var out = new StringBuilder();
        boolean reset = from.drops(to);
        if (reset) out.append("&r");
        Look base = reset ? Look.NONE : from;
        if (to.color != base.color && to.color != -1) out.append(colorCode(to.color));
        for (char f : FORMATS.toCharArray()) if (to.has(f) && !base.has(f)) out.append('&').append(f);
        return out.toString();
    }

    static String colorCode(int rgb) {
        for (int i = 0; i < 16; i++) if (legacyColor(i) == rgb) return "&" + Character.forDigit(i, 16);
        return String.format("&#%06X", rgb & 0xFFFFFF);
    }

    // ---- toolbar ----------------------------------------------------------------------------------------------

    /** Code text after a toolbar click, with the selection to keep (raw positions). */
    record Edit(String text, int from, int to) {}

    /**
     * Applies a toolbar code to the selection [from, to) of the code text (raw positions, either order): a look
     * (l o n m k) goes on, or off when every selected character has it; 'c' recolors to color (0xRRGGBB); 'r'
     * takes every look away. With nothing selected it sets the look of what is typed
     * next at the cursor, leaving the text after it as it was.
     */
    static Edit apply(String raw, int from, int to, char code, int color) {
        int a = Math.min(from, to), b = Math.max(from, to);
        var p = parse(raw);
        if (p.plainAt[a] == p.plainAt[b]) {
            Look before = lookAt(raw, a);
            Look next = change(before, code, color, !before.has(code));
            String open = step(before, next), close = step(next, before);
            String text = raw.substring(0, a) + open + close + raw.substring(a);
            return new Edit(text, a + open.length(), a + open.length());
        }
        int pa = p.plainAt[a], pb = p.plainAt[b];
        boolean all = true;
        for (int i = pa; i < pb; i++) all &= p.looks[i].has(code);
        Look[] looks = Arrays.copyOf(p.looks, p.looks.length);
        for (int i = pa; i < pb; i++) looks[i] = change(looks[i], code, color, !all);
        String text = codes(p.plain, looks);
        return new Edit(text, rawOf(text, pa), rawOf(text, pb));
    }

    private static Look change(Look l, char code, int color, boolean on) {
        if (code == 'r') return Look.NONE;
        if (code == 'c') return l.color(color);
        return l.with(code, on);
    }

    /** The look the next typed character at raw position at gets: the codes before it, applied. */
    static Look lookAt(String raw, int at) { return parse(raw.substring(0, Math.max(0, Math.min(at, raw.length())))).end; }

    /** The raw position just before the codes that lead into plain character index p (or the end). */
    static int rawOf(String raw, int p) {
        var parsed = parse(raw);
        for (int i = 0; i <= raw.length(); i++) if (parsed.plainAt[i] == p) return i;
        return raw.length();
    }

    // ---- the game's text --------------------------------------------------------------------------------------

    /** Code text as a text component, with the italic of a name or lore line spelled out. */
    static MutableText text(String raw, Base base) {
        var p = parse(raw);
        var parts = new ArrayList<MutableText>();
        int start = 0;
        for (int i = 1; i <= p.plain.length(); i++) {
            if (i < p.plain.length() && p.looks[i].equals(p.looks[start])) continue;
            parts.add(Text.literal(p.plain.substring(start, i)).setStyle(style(p.looks[start], base)));
            start = i;
        }
        if (parts.isEmpty()) return Text.empty();
        if (parts.size() == 1) return parts.get(0);
        var out = Text.empty();
        parts.forEach(out::append);
        return out;
    }

    private static Style style(Look l, Base base) {
        var s = Style.EMPTY;
        if (l.color != -1) s = s.withColor(TextColor.fromRgb(l.color));
        if (l.bold) s = s.withBold(true);
        // A name or lore line is italic unless told otherwise; plain text is upright unless told.
        if (base.italic) s = s.withItalic(l.italic);
        else if (l.italic) s = s.withItalic(true);
        if (l.underline) s = s.withUnderline(true);
        if (l.strike) s = s.withStrikethrough(true);
        if (l.magic) s = s.withObfuscated(true);
        return s;
    }

    /** Code text as the JSON the game stores. */
    static String json(String raw, Base base) { return Text.Serialization.toJsonString(text(raw, base)); }

    /** Stored JSON read into code text, its look as the game shows it; text that is not JSON comes back as is. */
    static String fromJson(String json, Base base) {
        Text parsed;
        try {
            parsed = Text.Serialization.fromJson(json);
        } catch (JsonParseException | IllegalStateException e) {
            parsed = null;
        }
        if (parsed == null) return json.replace("&", "&&");
        var plain = new StringBuilder();
        var looks = new ArrayList<Look>();
        Style root = Style.EMPTY.withItalic(base.italic ? true : null);
        if (base.color != -1) root = root.withColor(TextColor.fromRgb(base.color));
        parsed.visit((style, string) -> {
            Look l = look(style, base);
            for (int i = 0; i < string.length(); i++) looks.add(l);
            plain.append(string);
            return Optional.empty();
        }, root);
        return codes(plain.toString(), looks.toArray(new Look[0]));
    }

    private static Look look(Style s, Base base) {
        int color = s.getColor() == null ? -1 : s.getColor().getRgb();
        if (color == base.color) color = -1;
        return new Look(color, s.isBold(), s.isItalic(), s.isUnderlined(), s.isStrikethrough(), s.isObfuscated());
    }

    // ---- drawing ----------------------------------------------------------------------------------------------

    /**
     * The field's own drawing of the visible part [first, first + visible.length()) of the code text: codes in grey,
     * the text in its color, italic, underline and strikethrough. Bold and obfuscated are left to the preview, as a
     * bold letter is wider and the field places its cursor by the plain width.
     */
    static OrderedText field(String raw, String visible, int first, Base base, int plainColor) {
        var p = parse(raw);
        var parts = new ArrayList<OrderedText>();
        int end = Math.min(raw.length(), first + visible.length());
        int i = first;
        while (i < end) {
            boolean code = isCode(p, raw, i);
            Style s = code ? Style.EMPTY.withColor(Formatting.DARK_GRAY) : fieldStyle(p, i, base, plainColor);
            int j = i + 1;
            while (j < end && isCode(p, raw, j) == code && (code || fieldStyle(p, j, base, plainColor).equals(s))) j++;
            parts.add(OrderedText.styledForwardsVisitedString(raw.substring(i, j), s));
            i = j;
        }
        return OrderedText.concat(parts);
    }

    /** Whether raw position i is part of a code rather than a shown character. */
    private static boolean isCode(Parsed p, String raw, int i) {
        // A shown character moves the plain index by one, a code does not; of "&&" the first "&" is the shown one.
        return !(i + 1 <= raw.length() && p.plainAt[i + 1] > p.plainAt[i]);
    }

    private static Style fieldStyle(Parsed p, int rawIndex, Base base, int plainColor) {
        int at = Math.min(p.plainAt[rawIndex], p.looks.length - 1);
        Look l = at < 0 ? Look.NONE : p.looks[at];
        int color = l.color != -1 ? l.color : base.color != -1 ? base.color : plainColor;
        var s = Style.EMPTY.withColor(TextColor.fromRgb(color));
        if (l.italic) s = s.withItalic(true);
        if (l.underline) s = s.withUnderline(true);
        if (l.strike) s = s.withStrikethrough(true);
        return s;
    }

    /** The finished look for the preview line, as the game draws it. */
    static Text preview(String raw, Base base) {
        var root = Text.empty();
        if (base.color != -1) root.setStyle(Style.EMPTY.withColor(TextColor.fromRgb(base.color)));
        return root.append(text(raw, base));
    }

    /** The 16 colors in toolbar order, as 0xRRGGBB. */
    static List<Integer> palette() {
        var out = new ArrayList<Integer>();
        for (int i = 0; i < 16; i++) out.add(legacyColor(i));
        return out;
    }

    /** The plain text of code text, for search and tooltips. */
    static String plain(String raw) { return parse(raw).plain; }
}
