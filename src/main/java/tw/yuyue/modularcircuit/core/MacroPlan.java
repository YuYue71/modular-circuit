package tw.yuyue.modularcircuit.core;

import java.util.*;
import java.util.regex.Pattern;

/** Compile the whole source before confirmation. Only COMMAND steps may leave the client. */
public record MacroPlan(String source, List<Step> steps, int totalTicks) {
    public enum Kind { COMMAND, MESSAGE, WAIT, STOP }
    public record Step(Kind kind, String text, int ticks) {}
    public static final int MAX_LINES=128, MAX_INPUT=65536;
    /** Control lines compile accepts (the switch below), offered by TAB completion in the macro editor. */
    public static final List<String> DIRECTIVES=List.of("@wait","@message","@repeat","@end","@stop");
    static boolean tooLong(String row) {
        return row.startsWith("@message ") ? row.substring(9).stripLeading().length()>1024 : row.length()>255;
    }
    private static final int MAX_STEPS=256;
    private static final Pattern TIME=Pattern.compile("([0-9]+)(gt|rt|ms|s)?");

    public static final class Invalid extends IllegalArgumentException {
        public final int line;
        Invalid(int line,String key) { super(key); this.line=line; }
    }

    /**
     * Parses the fixed delay of the Interval action, typed with the same units as @wait (10, 10gt, 5rt, 2s,
     * 500ms; case and surrounding spaces ignored), into game ticks of 1-72000. Throws Invalid otherwise.
     */
    public static int ticks(String text) { return duration(text.strip().toLowerCase(Locale.ROOT),0); }

    private static int duration(String arg,int line) {
        var match=TIME.matcher(arg);
        if (!match.matches()) throw new Invalid(line,"macro_wait_error");
        int n=number(match.group(1),3600000,line,"macro_wait_error");
        int ticks=switch(Objects.toString(match.group(2),"gt")) {
            case "rt" -> n*2;
            case "s" -> n*20;
            case "ms" -> (n+49)/50;
            default -> n;
        };
        if (ticks>72000) throw new Invalid(line,"macro_wait_error");
        return ticks;
    }

    private static int number(String arg,int max,int line,String key) {
        if (arg.matches("[0-9]+")) {
            try {
                int n=Integer.parseInt(arg);
                if (n>0 && n<=max) return n;
            } catch (NumberFormatException ignored) {}
        }
        throw new Invalid(line,key);
    }

    public static MacroPlan compile(String raw,String action,int interval) {
        if (raw.length()>MAX_INPUT) throw new Invalid(1,"macro_limit");
        var rows=new ArrayList<String>();
        var steps=new ArrayList<Step>();
        int line=0, start=-1, count=0, opening=0, firstStop=0;
        for (String row:raw.lines().toList()) {
            line++;
            String s=row.strip();
            if (s.isEmpty() || s.startsWith("#")) continue;
            if (s.startsWith("/")) s=s.substring(1).strip();
            if (s.startsWith("#")) continue;
            if (s.isEmpty() || s.startsWith("/") || s.codePoints().anyMatch(Character::isISOControl))
                throw new Invalid(line,"macro_syntax");
            if (rows.size()>=MAX_LINES || tooLong(s)) throw new Invalid(line,"macro_limit");
            rows.add(s);
            if (!s.startsWith("@")) steps.add(new Step(Kind.COMMAND,s,0));
            else {
                if (!action.equals("all") && !action.equals("interval")) throw new Invalid(line,"macro_mode_error");
                String[] parts=s.split(" +",2);
                String arg=parts.length==2?parts[1]:"";
                switch(parts[0]) {
                    case "@wait" -> steps.add(new Step(Kind.WAIT,s,duration(arg,line)));
                    case "@message" -> {
                        if (arg.isBlank()) throw new Invalid(line,"macro_syntax");
                        steps.add(new Step(Kind.MESSAGE,arg,0));
                    }
                    case "@stop" -> {
                        if (!arg.isEmpty()) throw new Invalid(line,"macro_syntax");
                        if (firstStop==0) firstStop=line;
                        steps.add(new Step(Kind.STOP,s,0));
                    }
                    case "@repeat" -> {
                        if (start>=0) throw new Invalid(line,"macro_repeat_error");
                        count=number(arg,64,line,"macro_repeat_error");
                        opening=line;
                        start=steps.size();
                    }
                    case "@end" -> {
                        if (!arg.isEmpty() || start<0 || start==steps.size()) throw new Invalid(line,"macro_repeat_error");
                        var body=List.copyOf(steps.subList(start,steps.size()));
                        if (start+body.size()*count>MAX_STEPS) throw new Invalid(line,"macro_limit");
                        for (int i=1;i<count;i++) steps.addAll(body);
                        start=-1;
                    }
                    default -> throw new Invalid(line,"macro_syntax");
                }
            }
            if (steps.size()>MAX_STEPS) throw new Invalid(line,"macro_limit");
        }
        if (start>=0) throw new Invalid(opening,"macro_repeat_error");
        // Validate even unreachable lines, but never schedule anything beyond the first stop.
        int stop=steps.indexOf(new Step(Kind.STOP,"@stop",0));
        if (stop>=0) steps.subList(stop,steps.size()).clear();
        if (steps.stream().noneMatch(s->s.kind==Kind.COMMAND || s.kind==Kind.MESSAGE))
            throw new Invalid(stop>=0?firstStop:Math.max(1,line),"macro_empty");
        int total=0;
        boolean laterCommand=false;
        for (int i=steps.size()-1;i>=0;i--) {
            var step=steps.get(i);
            if (step.kind==Kind.COMMAND) {
                if (laterCommand && action.equals("interval")) steps.set(i,new Step(step.kind,step.text,interval));
                laterCommand=true;
            }
            total+=steps.get(i).ticks;
        }
        return new MacroPlan(String.join("\n",rows),List.copyOf(steps),total);
    }
}
