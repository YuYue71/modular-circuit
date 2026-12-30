package tw.yuyue.origo.api;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * One persisted option of a feature. Validates both interactive edits and values restored from disk.
 * Numeric settings also expose their range so the settings screen can draw a slider.
 * section groups the option in the settings screen; aliases are old ids read once when loading.
 * Depends on: nothing; FeatureManager loads and saves it, OrigoScreen edits it.
 */
public final class Setting<T> {
    public enum Type { BOOLEAN, INTEGER, DOUBLE, COLOR, STRING, ENUM }

    private final String id;
    private final Type type;
    private final T initial;
    private final List<String> choices;
    private final Function<String, T> decode;
    private final Predicate<T> valid;
    private T value;
    /** Inclusive range of numeric settings, NaN otherwise. */
    private double min = Double.NaN, max = Double.NaN;
    /** Slider step of a numeric setting, NaN for the default (about a hundredth of the range). */
    private double step = Double.NaN;
    /** Settings screen section: general, appearance or advanced. Empty means inferred from the id. */
    private String section = "";
    /**
     * Ids this setting was saved under by older versions, in lookup order, each with the conversion of its
     * stored text into the current unit (identity for plain renames, x50 for game ticks to milliseconds).
     * Kept per id so was(), ticks() and seconds() can be combined without one overriding another.
     */
    private final Map<String, UnaryOperator<String>> aliases = new LinkedHashMap<>();
    /** Display unit appended by the settings screen, empty for none. */
    private String unit = "";
    /** A balance value that only an add-on's tuning unlock shows (balance()). */
    private boolean tuning;

    private Setting(String id, Type type, T initial, List<String> choices,
                    Function<String, T> decode, Predicate<T> valid) {
        if (!id.matches("[a-z0-9_]+") || !valid.test(Objects.requireNonNull(initial))) {
            throw new IllegalArgumentException(id);
        }
        this.id = id;
        this.type = type;
        this.value = this.initial = initial;
        this.choices = choices;
        this.decode = decode;
        this.valid = valid;
    }

    public String id() { return id; }
    public Type type() { return type; }
    public T get() { return value; }
    public String text() { return value.toString(); }
    public boolean modified() { return !initial.equals(value); }
    public void reset() { value = initial; }
    public List<String> choices() { return choices; }
    public T initial() { return initial; }
    public double min() { return min; }
    public double max() { return max; }
    public double step() { return step; }
    public List<String> aliases() { return List.copyOf(aliases.keySet()); }
    public String unit() { return unit; }
    /** Whether this is a balance value shown only while an add-on unlocks tuning (OrigoHost.unlockTuning). */
    public boolean isBalance() { return tuning; }
    /** Converts text saved under the given alias into the current unit; plain renames and unknown ids pass it through. */
    public String legacy(String alias, String old) { return aliases.getOrDefault(alias, UnaryOperator.identity()).apply(old); }

    /** Explicit section. Without one, appearance ids go to appearance and the rest to general. */
    public Setting<T> in(String name) { section = name; return this; }
    /** Marks an advanced option, collapsed by default in the settings screen. */
    public Setting<T> advanced() { return in("advanced"); }
    /**
     * Slider step of a numeric setting: the knob snaps to it and each scroll notch moves by it, and the shown value
     * keeps as many decimals. Typed values are not rounded to it.
     */
    public Setting<T> step(double step) { this.step = step; return this; }
    /**
     * Marks a balance value (a speed, a strength, a multiplier). The feature lists it in settings() only while an
     * add-on unlocks tuning (core.Tuning.visible); otherwise it is never loaded and the feature runs on initial().
     */
    public Setting<T> balance() { tuning = true; return this; }
    /** Old saved ids of the same value in the same unit, read when the current id is missing. */
    public Setting<T> was(String... ids) {
        for (String old : ids) aliases.put(old, UnaryOperator.identity());
        return this;
    }

    /**
     * Old ids that stored the same duration in game ticks (2.0 moved timing to milliseconds). Their values are
     * read as ticks x 50 ms and clamped into this setting's range, so an old config keeps its timing.
     * Only for settings made by millis().
     */
    public Setting<T> ticks(String... ids) { return scaled(50, ids); }

    /** Old ids that stored the same duration in seconds; read as seconds x 1000 ms, clamped. Only for millis(). */
    public Setting<T> seconds(String... ids) { return scaled(1000, ids); }

    /**
     * Registers old ids whose numbers are durations in another unit, factor milliseconds each. Text that is not
     * a finite number is passed through unchanged, so parse() rejects it and the loader reports the reset.
     */
    private Setting<T> scaled(int factor, String... ids) {
        if (!"ms".equals(unit)) throw new IllegalStateException(id);
        double lo = min, hi = max;
        UnaryOperator<String> convert = old -> {
            try {
                double ms = Double.parseDouble(old) * factor;
                // parseDouble also accepts "NaN" and "Infinity"; those are corrupt values, not durations.
                if (!Double.isFinite(ms)) return old;
                return Long.toString(Math.round(Math.max(lo, Math.min(hi, ms))));
            } catch (NumberFormatException e) {
                return old;
            }
        };
        for (String old : ids) aliases.put(old, convert);
        return this;
    }

    /**
     * Old ids that stored a rate in actions per game tick (1.x "blocks per tick"). 2.0 paces those features with an
     * interval in milliseconds instead, so n per tick reads as 50 / n ms (1 -> 50, 2 -> 25, 4 -> 13), clamped into
     * this setting's range. Text that is not a finite positive number passes through, so parse() rejects it and
     * the loader reports the reset. Only for settings made by millis().
     */
    public Setting<T> perTick(String... ids) {
        if (!"ms".equals(unit)) throw new IllegalStateException(id);
        double lo = min, hi = max;
        UnaryOperator<String> convert = old -> {
            try {
                double rate = Double.parseDouble(old);
                // Zero, negative, NaN and infinite rates are corrupt values, not rates.
                if (!(rate > 0) || !Double.isFinite(rate)) return old;
                return Long.toString(Math.round(Math.max(lo, Math.min(hi, 50 / rate))));
            } catch (NumberFormatException e) {
                return old;
            }
        };
        for (String old : ids) aliases.put(old, convert);
        return this;
    }

    private static final java.util.Set<String> APPEARANCE = java.util.Set.of("opacity", "xray", "background", "frame",
            "color_mode", "frame_color", "rgb_effect", "rgb_speed", "glow", "tint", "alpha", "local_opacity", "local_background",
            "local_xray");
    public String section() {
        if (!section.isEmpty()) return section;
        return APPEARANCE.contains(id) ? "appearance" : "general";
    }

    public boolean parse(String input) {
        if (input == null || (!choices.isEmpty() && !choices.contains(input))) return false;
        try {
            T decoded = decode.apply(input);
            if (!valid.test(decoded)) return false;
            value = decoded;
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    public static Setting<Integer> integer(String id, int initial, int min, int max) {
        var s = new Setting<>(id, Type.INTEGER, initial, List.of(), Integer::valueOf,
                n -> n >= min && n <= max);
        s.min = min;
        s.max = max;
        return s;
    }

    /**
     * A duration in milliseconds (2.0). Features run their actions on client ticks, 50 ms apart, so values
     * below 50 mean several actions in one tick; see play.Pace. Use ticks(...) or seconds(...) to migrate an
     * old setting under a new id. Typed values may carry the macro wait units: 250 or 250ms, 2gt (game ticks),
     * 1rt (redstone ticks), 0.5s; they are stored and shown as whole milliseconds.
     */
    public static Setting<Integer> millis(String id, int initial, int min, int max) {
        var s = new Setting<>(id, Type.INTEGER, initial, List.of(), Setting::duration, n -> n >= min && n <= max);
        s.min = min;
        s.max = max;
        s.unit = "ms";
        return s;
    }

    private static final java.util.regex.Pattern DURATION =
            java.util.regex.Pattern.compile("\\s*([0-9]+(?:\\.[0-9]+)?)\\s*(ms|gt|rt|t|s)?\\s*", java.util.regex.Pattern.CASE_INSENSITIVE);

    /** Parses a duration with an optional unit into whole milliseconds; throws NumberFormatException otherwise. */
    static Integer duration(String input) {
        var m = DURATION.matcher(input);
        if (!m.matches()) throw new NumberFormatException(input);
        double n = Double.parseDouble(m.group(1));
        String unit = m.group(2) == null ? "ms" : m.group(2).toLowerCase(java.util.Locale.ROOT);
        double ms = switch (unit) {
            case "gt", "t" -> n * 50;
            case "rt" -> n * 100;
            case "s" -> n * 1000;
            default -> n;
        };
        if (ms > Integer.MAX_VALUE) throw new NumberFormatException(input);
        return (int) Math.round(ms);
    }

    public static Setting<Double> decimal(String id, double initial, double min, double max) {
        var s = new Setting<>(id, Type.DOUBLE, initial, List.of(), Double::valueOf,
                n -> Double.isFinite(n) && n >= min && n <= max);
        s.min = min;
        s.max = max;
        return s;
    }

    public static Setting<Boolean> bool(String id, boolean initial) {
        return new Setting<>(id, Type.BOOLEAN, initial, List.of("true", "false"),
                Boolean::valueOf, b -> true);
    }

    public static Setting<String> color(String id, String initial) {
        return new Setting<>(id, Type.COLOR, initial, List.of(), Function.identity(),
                s -> s.matches("#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?"));
    }

    public static Setting<String> string(String id, String initial, int maxLength) {
        return new Setting<>(id, Type.STRING, initial, List.of(), Function.identity(),
                s -> s.length() <= maxLength);
    }

    public static Setting<String> choice(String id, String initial, String... labels) {
        List<String> choices = List.of(labels);
        return new Setting<>(id, Type.ENUM, initial, choices, Function.identity(), choices::contains);
    }
}
