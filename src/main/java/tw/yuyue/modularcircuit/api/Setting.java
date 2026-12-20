package tw.yuyue.modularcircuit.api;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;

/** Validates both interactive edits and values restored from disk. */
public final class Setting<T> {
    public enum Type { BOOLEAN, INTEGER, DOUBLE, COLOR, STRING, ENUM }

    private final String id;
    private final Type type;
    private final T initial;
    private final List<String> choices;
    private final Function<String, T> decode;
    private final Predicate<T> valid;
    private T value;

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
        return new Setting<>(id, Type.INTEGER, initial, List.of(), Integer::valueOf,
                n -> n >= min && n <= max);
    }

    public static Setting<Double> decimal(String id, double initial, double min, double max) {
        return new Setting<>(id, Type.DOUBLE, initial, List.of(), Double::valueOf,
                n -> Double.isFinite(n) && n >= min && n <= max);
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
