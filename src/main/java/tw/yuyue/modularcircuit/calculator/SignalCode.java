package tw.yuyue.modularcircuit.calculator;

import java.util.*;

final class SignalCode {
    private SignalCode() {}
    private static final int HOT_LIMIT=128;

    private static String pad(String s,int width) {
        return "0".repeat(Math.max(0,width-s.length()))+s;
    }

    static String encode(String mode,int n,int width) {
        int bits=width==0 ? Math.max(4,32-Integer.numberOfLeadingZeros(n)) : width;
        return switch (mode) {
            case "dec" -> Integer.toString(n);
            case "hex" -> pad(Integer.toHexString(n).toUpperCase(Locale.ROOT),(bits+3)/4);
            case "bin" -> pad(Integer.toBinaryString(n),bits);
            case "gray" -> pad(Integer.toBinaryString(n^(n>>>1)),bits);
            case "bcd" -> {
                String digits=pad(""+n,Long.toString((1L<<bits)-1).length());
                StringBuilder result=new StringBuilder();
                for (char ch:digits.toCharArray()) result.append(pad(Integer.toBinaryString(ch-'0'),4));
                yield result.toString();
            }
            case "hot" -> (1L<<bits)>HOT_LIMIT ? "@"+n : pad("1"+"0".repeat(n),1<<bits);
            case "lanes" -> {
                StringJoiner out=new StringJoiner(",");
                for (int i=(bits-1)/4;i>=0;i--) out.add(""+((n>>>(4*i))&15));
                yield out.toString();
            }
            default -> throw new IllegalArgumentException();
        };
    }

    private static long decimal(String s) {
        if (!s.matches("[0-9]+")) throw new IllegalArgumentException();
        return Long.parseLong(s);
    }

    static int decode(String mode,String input,int width) {
        if (width<0 || width>31) return -1;
        String s=input.strip();
        if (!mode.equals("lanes") && !mode.equals("dec")) s=s.replace(" ","");
        try {
            long value=switch (mode) {
                case "dec" -> decimal(s);
                case "hex" -> {
                    if (!s.matches("[0-9a-fA-F]{1,8}")) yield -1;
                    yield Long.parseLong(s,16);
                }
                case "bin","gray" -> {
                    if (!s.matches("[01]{1,31}")) yield -1;
                    int word=Integer.parseInt(s,2), n=word;
                    if (mode.equals("gray")) while ((word>>>=1)!=0) n^=word;
                    yield n;
                }
                case "bcd" -> {
                    if (!s.matches("[01]{1,40}")) yield -1;
                    long n=0;
                    s=pad(s,(s.length()+3)/4*4);
                    for (int i=0;i<s.length();i+=4) {
                        int digit=Integer.parseInt(s.substring(i,i+4),2);
                        if (digit>9) throw new IllegalArgumentException();
                        n=n*10+digit;
                    }
                    yield n;
                }
                case "hot" -> {
                    if (s.startsWith("@")) yield decimal(s.substring(1));
                    if (s.length()>HOT_LIMIT || !s.matches("0*10*")) yield -1;
                    yield s.length()-1-s.indexOf('1');
                }
                case "lanes" -> {
                    String[] lanes=s.split(",",-1);
                    if (lanes.length>8) yield -1;
                    long n=0;
                    for (String lane:lanes) {
                        long digit=decimal(lane.strip());
                        if (digit>15) throw new IllegalArgumentException();
                        n=n*16+digit;
                    }
                    yield n;
                }
                default -> -1;
            };
            return value>=0 && value<(1L<<(width==0?31:width)) ? (int)value : -1;
        } catch (IllegalArgumentException e) { return -1; }
    }
}
