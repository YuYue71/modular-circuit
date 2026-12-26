package tw.yuyue.modularcircuit.visual;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Layout and text rules of an entity's label (entity info overlay). Pure logic so it can be tested without a
 * renderer. A label is a stack of lines: the main line on top and, last, one compact coordinate line below it.
 * Depends on: nothing. Used by: EntityIds, Painter.entityStack.
 */
final class LabelStack {
    private LabelStack() {}

    /** Height of one line in label units per unit of text scale: the 9 px font plus 3 px of spacing. */
    static final double LINE = 12;

    /**
     * Rise of each line's center above the stack anchor in world units, bottom line first (index 0 sits on the
     * anchor). Each line takes LINE * scale of height, so a line drawn at a smaller scale stacks tighter and
     * lines never overlap whatever their scales.
     */
    static double[] rises(float[] scales) {
        var out = new double[scales.length];
        double top = 0;
        for (int i = 0; i < scales.length; i++) {
            double height = LINE * scales[i];
            out[i] = i == 0 ? 0 : top + height / 2;
            top = out[i] + height / 2;
        }
        return out;
    }

    /** Total height of the stack in world units. */
    static double height(float[] scales) {
        double sum = 0;
        for (float s : scales) sum += LINE * s;
        return sum;
    }

    /**
     * Rise for a stack that follows others at the same anchor: it starts just above their top edge (null when it is
     * the first, then its bottom line sits on the anchor).
     */
    static double stackRise(Double edge, float[] scales) {
        return edge == null ? 0 : edge + LINE * scales[0] / 2;
    }

    /** Top edge of a stack drawn at the given rise, to pass to stackRise for the next one. */
    static double stackTop(double rise, float[] scales) {
        return rise + height(scales) - LINE * scales[0] / 2;
    }

    /** "x, y, z" with each value rounded to at most the given decimals, trailing zeros dropped. */
    static String coordinates(double x, double y, double z, int decimals) {
        return round(x, decimals) + ", " + round(y, decimals) + ", " + round(z, decimals);
    }

    /** Rounds half up to the decimals and strips trailing zeros ("64.00" gives "64", "-0.001" at 2 decimals gives "0"). */
    static String round(double value, int decimals) {
        if (Double.isNaN(value) || Double.isInfinite(value)) return Double.toString(value);
        var text = BigDecimal.valueOf(value).setScale(Math.max(0, decimals), RoundingMode.HALF_UP).stripTrailingZeros();
        if (text.signum() == 0) return "0";
        return text.toPlainString();
    }
}
