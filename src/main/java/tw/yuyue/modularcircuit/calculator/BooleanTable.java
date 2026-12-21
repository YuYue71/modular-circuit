package tw.yuyue.modularcircuit.calculator;

import java.util.*;

/** Bit i is row i, with A the highest-order input. At most 16 rows. */
final class BooleanTable {
    private final String source;
    private final int n, all;
    private int cursor;

    private BooleanTable(String expression, int n) {
        if (expression.length()>256 || n<2 || n>4) throw new IllegalArgumentException();
        this.n=n;
        source=expression.replaceAll("\\s","").toUpperCase(Locale.ROOT);
        all=(1<<(1<<n))-1;
    }

    static int evaluate(String source,int n) {
        var parser=new BooleanTable(source,n);
        int result=parser.or();
        if (parser.cursor!=parser.source.length()) throw new IllegalArgumentException();
        return result;
    }

    private char peek() { return cursor<source.length()?source.charAt(cursor):0; }
    private boolean take(char token) {
        if (peek()!=token) return false;
        cursor++;
        return true;
    }
    private int or() {
        int x=xor();
        while (take('|') || take('+')) x|=xor();
        return x;
    }
    private int xor() {
        int x=and();
        while (take('^')) x^=and();
        return x;
    }
    private int and() {
        int x=atom();
        while (take('&') || take('*') || "ABCD(!~".indexOf(peek())>=0) x&=atom();
        return x;
    }
    private int atom() {
        if (take('!') || take('~')) return all^atom();
        int x=0;
        if (take('(')) {
            x=or();
            if (!take(')')) throw new IllegalArgumentException();
        } else if (take('1')) x=all;
        else if (!take('0')) {
            int index=peek()-'A';
            if (index<0 || index>=n) throw new IllegalArgumentException();
            cursor++;
            int column=1<<(n-1-index);
            for (int i=0;i<(1<<n);i++) if ((i&column)!=0) x|=1<<i;
        }
        while (take('\'')) x^=all;
        return x;
    }

    static String term(int n,int cells) {
        if (cells==0) throw new IllegalArgumentException();
        var result=new StringJoiner("&");
        for (int v=n-1;v>=0;v--) {
            int seen=0;
            for (int i=0;i<(1<<n);i++) if ((cells&(1<<i))!=0) seen|=1<<((i>>v)&1);
            if (seen!=3) result.add((seen==1?"!":"")+(char)('A'+n-v-1));
        }
        return result.length()==0?"1":result.toString();
    }

    static boolean validGroup(int n,int cells,int ones,int dc) {
        return (cells&ones)!=0 && (cells&~(ones|dc))==0 && evaluate(term(n,cells),n)==cells;
    }

    static String expression(int n,List<Integer> groups) {
        var result=new StringJoiner(" | ");
        for (int mask:groups) result.add(term(n,mask));
        return result.length()==0?"0":result.toString();
    }

    // Enumerate cubes using a mask for fixed inputs and a subset for the fixed ones.
    static List<Integer> minimize(int n,int ones,int dc) {
        if (n<2 || n>4 || (ones&dc)!=0 || (ones|dc)>>> (1<<n)!=0) throw new IllegalArgumentException();
        var candidates=new ArrayList<Integer>();
        for (int fixed=0;fixed<(1<<n);fixed++) for (int bits=fixed;;bits=(bits-1)&fixed) {
            int cells=0;
            for (int i=0;i<(1<<n);i++) if ((i&fixed)==bits) cells|=1<<i;
            if ((cells&ones)!=0 && (cells&~(ones|dc))==0) candidates.add(cells);
            if (bits==0) break;
        }
        var primes=candidates.stream().filter(a->candidates.stream().noneMatch(b->
                a.intValue()!=b.intValue() && (a&b)==a)).toList();
        return cover(n,ones,primes,new HashMap<>()).groups;
    }

    private record Cover(int literals,List<Integer> groups) {}
    private static Cover cover(int n,int remaining,List<Integer> primes,Map<Integer,Cover> memo) {
        if (remaining==0) return new Cover(0,List.of());
        if (memo.containsKey(remaining)) return memo.get(remaining);
        Cover best=null;
        for (int group:primes) {
            if ((group&Integer.lowestOneBit(remaining))==0) continue;
            var sub=cover(n,remaining&~group,primes,memo);
            int size=sub.groups.size()+1;
            int cost=sub.literals+n-Integer.numberOfTrailingZeros(Integer.bitCount(group));
            if (best==null || size<best.groups.size() || size==best.groups.size() && cost<best.literals) {
                var list=new ArrayList<>(sub.groups);
                list.add(group);
                best=new Cover(cost,list);
            }
        }
        memo.put(remaining,best);
        return best;
    }
}
