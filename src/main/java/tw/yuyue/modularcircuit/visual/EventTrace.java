package tw.yuyue.modularcircuit.visual;

import java.util.*;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryKey;
import net.minecraft.state.property.Properties;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import tw.yuyue.modularcircuit.api.Setting;
import tw.yuyue.modularcircuit.api.ToggleFeature;

/**
 * Signal edge alerts, listed under Redstone scope (user decision: one entry for the scope and its alerts). It stays
 * a feature of its own, so its switch, key and settings carry over; the scope samples, this only reports.
 * Server hooks only publish immutable rows. Client frames and server GT are separate clocks.
 */
public final class EventTrace implements ToggleFeature {
    private static final Setting<Boolean> up=Setting.bool("rise",true), down=Setting.bool("fall",true),
            pulse=Setting.bool("pulse",true), reports=Setting.bool("tis",false);
    private static final Setting<Integer> timeout=Setting.integer("timeout",0,0,72000);
    private static boolean notify;
    private static volatile Session live;
    private static final ArrayDeque<Row> rows=new ArrayDeque<>();
    private static long serial;
    private static final long[] rise=new long[4], last=new long[4];
    private static final int[] prior=new int[4];
    private static int cut,pending,delay;
    private static String latest;
    public EventTrace() { TisLog.install(); }
    public String id() { return "event_notify"; }
    public String category() { return "features"; }
    public String parentId() { return "scope"; }
    public boolean requiresWorld() { return true; }
    public List<Setting<?>> settings() { return List.of(up,down,pulse,timeout,reports); }
    public void onEnable() { notify=true; }
    public void onDisable() { notify=false;pending=delay=0; }

    record Row(long id,long sample,String source,long gt,int order,int mask,String kind,String detail,long parent) {}
    private static final Set<Long> marks=new HashSet<>();
    static synchronized List<Row> snapshot() { return List.copyOf(rows); }
    static synchronized boolean marked(long id) { return marks.contains(id); }
    static synchronized void mark(Row row) {
        if(rows.contains(row) && !marks.remove(row.id)) marks.add(row.id);
    }
    private static synchronized Row add(String source,long gt,int order,int mask,String kind,String detail,long parent) {
        if(rows.size()==2048) marks.remove(rows.removeFirst().id);
        var row=new Row(++serial,Scope.sequence,source,gt,order,mask,kind,detail,parent);
        rows.addLast(row);
        return row;
    }
    private static final class Session {
        final RegistryKey<World> dimension;
        final BlockPos[] probes;
        final ArrayDeque<Long> calls=new ArrayDeque<>();
        long gt=Long.MIN_VALUE;
        int order;
        Session(World world,BlockPos[] probes) {
            dimension=world.getRegistryKey();
            this.probes=probes.clone();
        }
        int mask(BlockPos pos) {
            int bits=0;
            for(int i=0;i<4;i++) if(pos.equals(probes[i])) bits|=1<<i;
            return bits;
        }
    }
    private static void baseline() {
        Arrays.fill(prior,-1);
        Arrays.fill(rise,-1);
        Arrays.fill(last,-1);
        pending=delay=0;
    }
    static synchronized void start(World world,BlockPos[] probes) {
        baseline();
        live=new Session(world,probes);
    }
    static synchronized void stop() { live=null;baseline(); }
    static synchronized void clear() { stop();rows.clear();marks.clear();serial=0; }

    private static Session session(World w) {
        var s=live;
        return s!=null && !w.isClient && w.getRegistryKey()==s.dimension?s:null;
    }
    private static String xyz(BlockPos p) { return p.toShortString().replace(" ",""); }
    // A parent is a still-executing observed callback, never a guess based on proximity in time.
    private static synchronized void record(Session s,World w,int mask,String kind,String detail,boolean enter) {
        if(s!=live) return;
        long gt=w.getTime();
        if(s.gt!=gt) { s.gt=gt;s.order=0;s.calls.clear(); }
        var row=add("local",gt,++s.order,mask,kind,detail,s.calls.isEmpty()?0:s.calls.peek());
        if(enter) s.calls.push(row.id);
    }
    public static void neighbor(World w,BlockPos from,BlockPos pos,boolean enter) {
        var s=session(w);
        if(s==null) return;
        int mask=s.mask(pos)|s.mask(from);
        if(mask==0) return;
        if(enter) record(s,w,mask,"neighbor",xyz(from)+" -> "+xyz(pos),true);
        else pop(s);
    }
    private static synchronized void pop(Session s) { if(!s.calls.isEmpty()) s.calls.pop(); }
    public static void end(World w,BlockPos pos) {
        var s=session(w);
        if(s!=null && s.mask(pos)!=0) pop(s);
    }
    public static void block(World w,BlockPos pos,String kind,int type,int data,boolean enter) {
        var s=session(w);
        if(s!=null && s.mask(pos)!=0)
            record(s,w,s.mask(pos),kind,xyz(pos)+(type<0?"":"  "+type+"/"+data),enter);
    }
    public static void write(World w,BlockPos pos,BlockState state) {
        var s=session(w);
        if(s==null || s.mask(pos)==0) return;
        String value=state.contains(Properties.POWER)?" ="+state.get(Properties.POWER):
                state.contains(Properties.POWERED)?(state.get(Properties.POWERED)?" ON":" OFF"):"";
        record(s,w,s.mask(pos),"write",xyz(pos)+" "+Registries.BLOCK.getId(state.getBlock())+value,false);
    }
    static boolean receiving() { return live!=null && notify && reports.get(); }
    static void tis(String text) {
        if(receiving()) add("tis",-1,0,0,"report",text,0);
    }
    static String channels(int mask) {
        var join=new StringJoiner("+");
        for(int i=0;i<4;i++) if((mask&(1<<i))!=0) join.add("C"+(i+1));
        return join.toString();
    }
    private static void signal(int ch,String kind,String detail,boolean alert) {
        signal(ch,kind,detail,alert,detail);
    }
    private static void signal(int ch,String kind,String detail,boolean alert,String message) {
        add("client",-1,0,1<<ch,kind,detail,0);
        if(alert && notify) {
            pending++;
            latest="C"+(ch+1)+" "+Text.translatable("mc.ui.ev_"+kind).getString()+" "+message;
        }
    }
    static void sample(int[] levels,int threshold) {
        var s=live;
        if(s==null) return;
        if(cut!=threshold) { baseline();cut=threshold; }
        long tick=Scope.sequence;
        for(int i=0;i<4;i++) {
            if(s.probes[i]==null) continue;
            int n=levels[i],before=prior[i];
            prior[i]=n;
            if(n<0 || before<0) { rise[i]=-1;last[i]=n<0?-1:tick;continue; }
            String change=before+" -> "+n;
            if(before<cut && n>=cut) {
                rise[i]=last[i]=tick;
                signal(i,"rise",change,up.get());
            } else if(before>=cut && n<cut) {
                last[i]=tick;
                boolean width=rise[i]>=0;
                String full=change+(width?"  W="+(tick-rise[i])+" CT":"");
                signal(i,"fall",full,down.get() || width && pulse.get(),pulse.get()?full:change);
                rise[i]=-1;
            } else if(timeout.get()>0 && last[i]>=0 && tick-last[i]>=timeout.get()) {
                signal(i,"timeout",(tick-last[i])+" CT",true);
                last[i]=-1;
            }
        }
        if(delay>0) delay--;
        var player=MinecraftClient.getInstance().player;
        if(pending>0 && delay==0 && player!=null) {
            player.sendMessage(Text.literal(latest+(pending>1?" (+"+(pending-1)+")":"")),true);
            delay=10;pending=0;
        }
    }
}
