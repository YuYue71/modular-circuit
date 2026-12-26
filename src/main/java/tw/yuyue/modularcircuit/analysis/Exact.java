package tw.yuyue.modularcircuit.analysis;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * Lossless text for double coordinates, for studying floating-point error. Never rounds a value away.
 * Pure logic, no Minecraft classes.
 */
public final class Exact {
    private Exact() {}

    /** The exact binary value of the double as a plain decimal, e.g. 0.1 gives 0.1000000000000000055511151231257827... */
    public static String exact(double d) {
        if (!Double.isFinite(d) || d == 0) return special(d);
        return new BigDecimal(d).toPlainString();
    }

    /** The fewest significant digits that still parse back to the same double, without exponent notation. */
    public static String shortest(double d) {
        if (!Double.isFinite(d) || d == 0) return special(d);
        var value = new BigDecimal(d);
        for (int digits = 1; digits <= 17; digits++) {
            var rounded = value.round(new MathContext(digits, RoundingMode.HALF_EVEN));
            if (rounded.doubleValue() == d) return rounded.stripTrailingZeros().toPlainString();
        }
        return value.toPlainString();
    }

    private static String special(double d) {
        if (d == 0) return 1 / d < 0 ? "-0" : "0";
        return Double.toString(d);
    }
}
