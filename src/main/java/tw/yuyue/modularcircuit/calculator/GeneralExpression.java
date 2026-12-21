package tw.yuyue.modularcircuit.calculator;

import java.math.*;

/** Decimal arithmetic and signed, arbitrary-width integer bit operations. */
final class GeneralExpression {
    private static final MathContext MC = MathContext.DECIMAL128;
    private final String text;
    private int cursor;

    private GeneralExpression(String text) { this.text = text; }

    static BigDecimal evaluate(String text) {
        if (text.length() > 256) throw new IllegalArgumentException();
        var parser = new GeneralExpression(text);
        var value = parser.or();
        parser.space();
        if (parser.cursor != text.length()) throw new IllegalArgumentException();
        return bounded(value);
    }

    private static BigDecimal bounded(BigDecimal x) {
        if (x.precision() > 1024 || Math.abs(x.scale()) > 1024 || x.precision()-x.scale()>1024)
            throw new ArithmeticException();
        return x;
    }

    private void space() { while (cursor < text.length() && Character.isWhitespace(text.charAt(cursor))) cursor++; }
    private boolean eat(String s) {
        space();
        if (!text.startsWith(s,cursor)) return false;
        cursor += s.length();
        return true;
    }
    private BigDecimal or() {
        var v = xor();
        while (eat("|")) v = new BigDecimal(v.toBigIntegerExact().or(xor().toBigIntegerExact()));
        return v;
    }
    private BigDecimal xor() {
        var v = and();
        while (eat("^")) v = new BigDecimal(v.toBigIntegerExact().xor(and().toBigIntegerExact()));
        return v;
    }
    private BigDecimal and() {
        var v = shift();
        while (eat("&")) v = new BigDecimal(v.toBigIntegerExact().and(shift().toBigIntegerExact()));
        return v;
    }
    private BigDecimal shift() {
        var v = sum();
        while (true) {
            boolean left = eat("<<");
            if (!left && !eat(">>")) return v;
            int n = sum().intValueExact();
            if (n < 0 || n > 2048) throw new ArithmeticException();
            v = bounded(new BigDecimal(v.toBigIntegerExact().shiftLeft(left ? n : -n)));
        }
    }
    private BigDecimal sum() {
        var v = product();
        while (true) {
            if (eat("+")) v = bounded(v.add(product()));
            else if (eat("-")) v = bounded(v.subtract(product()));
            else return v;
        }
    }
    private BigDecimal product() {
        var v = atom();
        while (true) {
            if (eat("*")) v = bounded(v.multiply(atom()));
            else if (eat("/")) v = bounded(v.divide(atom(), MC));
            else if (eat("%")) v = bounded(v.remainder(atom()));
            else return v;
        }
    }
    private BigDecimal atom() {
        if (eat("-")) return atom().negate();
        if (eat("+")) return atom();
        if (eat("~")) return new BigDecimal(atom().toBigIntegerExact().not());
        if (eat("(")) {
            var v = or();
            if (!eat(")")) throw new IllegalArgumentException();
            return v;
        }
        int base = eat("0x") || eat("0X") ? 16 : eat("0b") || eat("0B") ? 2 : 10;
        int start = cursor;
        while (cursor < text.length()) {
            char c = text.charAt(cursor);
            if (Character.digit(c,base)<0 && !(c=='.' && base==10)) break;
            cursor++;
        }
        String s = text.substring(start,cursor);
        return base==10 ? new BigDecimal(s) : new BigDecimal(new BigInteger(s,base));
    }
}
