package tw.yuyue.modularcircuit.visual;

import java.nio.file.*;
import java.util.*;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.gui.CompactScreen;
import tw.yuyue.modularcircuit.calculator.TimingCalculator;

public final class Scope implements ScreenProvider {
    private final TimingCalculator timing;
    public Scope(TimingCalculator timing) { this.timing=timing; }
    private static final int[] COLORS={0x55e8e2,0xffc26d,0xc196ff,0x82ea77};
    private static final int LIMIT=4096;
    private static final BlockPos[] probes=new BlockPos[4];
    private static final int[] modes=new int[4];
    private static final String[] SOURCES={"auto","analog","input"};
    private static final List<String> EDGES=List.of("free","up","down");
    private static final ArrayDeque<Frame> history=new ArrayDeque<>();
    private static boolean running;
    private static int trigger, channel, after=-1, threshold=1;
    static volatile long sequence;
    private final Setting<Integer> scale=Setting.integer("window",128,16,512);
    private final Setting<Boolean> digital=Setting.bool("digital",false);
    private record Frame(long tick,int[] levels) {}

    public String id() { return "scope"; }
    public String category() { return "tools"; }
    public boolean requiresWorld() { return true; }
    public List<Setting<?>> settings() { return List.of(scale,digital); }
    public Screen createScreen(Screen parent) { return new Display(parent); }

    private static void reset() { EventTrace.clear();history.clear();sequence=0;after=-1;running=false; }
    public static void clear() {
        running=false;
        Arrays.fill(probes,null);
        Arrays.fill(modes,0);
        trigger=channel=0;threshold=1;
        reset();
    }

    static boolean recording() { return running; }
    static boolean ready() { return Arrays.stream(probes).anyMatch(Objects::nonNull); }
    static void toggleRecording() {
        var world=MinecraftClient.getInstance().world;
        running=!running && world!=null && ready();
        if(running) EventTrace.start(world,probes);
        else EventTrace.stop();
        after=-1;
    }

    public static void sample(MinecraftClient client) {
        if (!running || client.world==null || client.isPaused()) return;
        var w=client.world;
        int[] levels={-1,-1,-1,-1};
        for (int i=0;i<4;i++) {
            var pos=probes[i];
            if (pos==null || !w.isChunkLoaded(pos)) continue;
            var state=w.getBlockState(pos);
            int n=switch(modes[i]) {
                case 1 -> Readings.analog(w,pos,state);
                case 2 -> Readings.input(w,pos);
                default -> {
                    int out=Readings.signal(w,pos,state);
                    if (out==-2) out=Readings.analog(w,pos,state);
                    yield out==-2?Readings.input(w,pos):out;
                }
            };
            levels[i]=Math.max(-1,n);
        }
        append(levels);
    }

    static void append(int[] levels) {
        EventTrace.sample(levels,threshold);
        var prev=history.peekLast();
        if (after>0 && --after==0) running=false;
        else if (trigger!=0 && after<0 && prev!=null &&
                edge(prev.levels[channel],levels[channel],trigger,threshold)) after=32;
        if (!running) EventTrace.stop();
        if (history.size()==LIMIT) history.removeFirst();
        history.addLast(new Frame(sequence++,levels));
    }

    static boolean edge(int before,int now,int type,int cut) {
        if (before<0 || now<0) return false;
        return type==1 ? before<cut && now>=cut : before>=cut && now<cut;
    }

    private static String value(long n) { return n<0?"-":Long.toString(n); }
    private record Measurement(int period,int pulse,String label) {}
    private static Measurement metrics(Frame[] frames,int ch,int end) {
        int rise=-1,period=-1,pulse=-1,other=-1,otherChannel=(ch+1)%4;
        for (int k=1;k<end;k++) {
            var a=frames[k-1].levels;
            var b=frames[k].levels;
            if (b[ch]<0) rise=period=pulse=-1;
            if (b[otherChannel]<0) other=-1;
            if (edge(a[ch],b[ch],1,threshold)) {
                if (rise>=0) period=k-rise;
                rise=k;
            }
            if (edge(a[ch],b[ch],2,threshold) && rise>=0) pulse=k-rise;
            if (edge(a[otherChannel],b[otherChannel],1,threshold)) other=k;
        }
        String delta=rise<0 || other<0?"-":""+(other-rise);
        return new Measurement(period,pulse,"T "+value(period)+"   W "+value(pulse)+"   C"+(otherChannel+1)+"-C"+(ch+1)+" "+delta+" GT");
    }

    private static Path export() throws java.io.IOException {
        var dir=FabricLoader.getInstance().getConfigDir().resolve("modular_circuit/scope");
        Files.createDirectories(dir);
        var file=dir.resolve("trace-"+System.currentTimeMillis()+".csv");
        var csv=new StringBuilder("client_tick");
        for (int i=0;i<4;i++) csv.append(",C").append(i+1).append('_').append(SOURCES[modes[i]]).append('_')
                .append(probes[i]==null?"off":probes[i].toShortString().replace(", ","_"));
        csv.append('\n');
        for (var f:history) {
            csv.append(f.tick);
            for (int n:f.levels) {csv.append(',');if(n>=0)csv.append(n);}
            csv.append('\n');
        }
        return Files.writeString(file,csv,StandardOpenOption.CREATE_NEW);
    }

    private final class Display extends CompactScreen {
        private int window=scale.get(), offset;
        private boolean logic=digital.get();
        private String message="", cut=""+threshold;
        private final BlockPos target=Visuals.target();
        Display(Screen parent) {super(parent,"scope");}
        @Override public boolean shouldPause() { return false; }
        private String tr(String key) { return t("scope_"+key).getString(); }

        @Override protected int titleWidth() { return span-203; }
        @Override protected void init() {
            layout(430,180);
            button(span-200,2,51,t("ev_open"),()->client.setScreen(new EventScreen(this)));
            button(span-46,2,46,Text.translatable("mc.gui.back"),this::close);
            button(span-94,2,46,Text.literal("CSV"),()->{
                try {message=export().getFileName().toString();}
                catch (java.io.IOException e) {message=tr("error");}
            }).active=!history.isEmpty();
            button(span-147,2,51,t("scope_reset"),()->{reset();offset=0;message="";clearAndInit();});
            for (int i=0;i<4;i++) {
                int k=i,x=i*span/4;
                var pos=probes[i];
                String label="C"+(i+1)+" "+(pos==null?"-":pos.toShortString().replace(" ",""));
                int room=span/4-10;
                var text=Text.literal(textRenderer.getWidth(label)>room?textRenderer.trimToWidth(label,room-9)+"...":label);
                text.setStyle(text.getStyle().withColor(COLORS[i]).withUnderline(i==channel));
                button(x,22,span/4-2,text,()->{channel=k;after=-1;message="";clearAndInit();})
                        .setTooltip(Tooltip.of(Text.literal(label)));
            }
            button(0,42,span/5-1,t("scope_pin"),()->{
                probes[channel]=target;reset();offset=0;message="";clearAndInit();
            }).active=target!=null;
            button(span/5,42,span/5-1,t("scope_off"),()->{
                probes[channel]=null;reset();offset=0;message="";
                clearAndInit();
            });
            button(2*span/5,42,span/5-1,t("scope_"+SOURCES[modes[channel]]),()->{
                modes[channel]=(modes[channel]+1)%3;reset();offset=0;message="";clearAndInit();
            });
            button(3*span/5,42,span/5-1,t(running?"scope_pause":"scope_start"),()->{
                toggleRecording();offset=0;message="";clearAndInit();
            }).active=ready();
            button(4*span/5,42,span/5,t(logic?"scope_logic":"scope_wave"),()->{logic=!logic;clearAndInit();});
            button(0,155,57,t("scope_"+EDGES.get(trigger)),()->{trigger=(trigger+1)%3;after=-1;clearAndInit();});
            var field=field(60,155,42,6,cut,Text.literal("1"),s->{
                if (s.matches("[0-9]{1,6}") && Integer.parseInt(s)>0) {cut=s;threshold=Integer.parseInt(s);after=-1;}
            });
            field.setPlaceholder(Text.literal(""+threshold));
            field.setTooltip(Tooltip.of(t("scope_threshold")));
            field.setTextPredicate(s->s.isEmpty() || s.matches("[1-9][0-9]{0,5}"));
            button(105,155,22,Text.literal("<"),()->{offset=Math.min(Math.max(0,history.size()-window),offset+window/2);message="";});
            button(129,155,22,Text.literal(">"),()->{offset=Math.max(0,offset-window/2);message="";});
            button(153,155,54,Text.literal(window+" GT"),()->{window=window>=512?16:Math.min(512,window*2);offset=0;clearAndInit();});
            send=button(211,155,Math.max(26,Math.min(68,span-281)),Text.literal("T >"),()->{
                if (reading!=null && reading.period>0)
                    client.setScreen(timing.fromScope(this,reading.period,Math.max(0,reading.pulse)));
            });
            send.setTooltip(Tooltip.of(Text.translatable("mc.gui.to_timing")));
            refreshSnapshot();
            updateMeasurement(snapshot,snapshot.length-1-Math.min(offset,Math.max(0,snapshot.length-window)));
            button(Math.max(239,span-68),155,Math.min(68,span-239),t("scope_latest"),()->{offset=0;message="";});
            lastRunning=running;lastEmpty=history.isEmpty();
        }
        private boolean lastRunning,lastEmpty;
        private Measurement reading;
        private Frame lastFrame,firstFrame;
        private int previousChannel,previousThreshold;
        private net.minecraft.client.gui.widget.ButtonWidget send;
        private Frame[] snapshot=new Frame[0];
        @Override public void tick() {
            if (running!=lastRunning || lastEmpty!=history.isEmpty()) clearAndInit();
        }

        private void refreshSnapshot() {
            if (snapshot.length!=history.size() || snapshot.length>0 && snapshot[snapshot.length-1]!=history.peekLast())
                snapshot=history.toArray(Frame[]::new);
        }
        private void updateMeasurement(Frame[] data,int cursor) {
            if (cursor<0) { send.active=false;reading=null;lastFrame=null;return; }
            if (lastFrame!=data[cursor] || previousThreshold!=threshold || previousChannel!=channel || firstFrame!=data[0]) {
                reading=metrics(data,channel,cursor+1);
                firstFrame=data[0];
                lastFrame=data[cursor];
                previousChannel=channel;
                previousThreshold=threshold;
            }
            send.active=reading.period>0;
        }

        @Override public void renderBackground(DrawContext ctx,int mx,int my,float delta) {
            super.renderBackground(ctx,mx,my,delta);
            refreshSnapshot();
            var data=snapshot;
            if (data.length==0) {
                send.active=false;
                line(ctx,0,79,span,tr("setup"),GOLD);
                line(ctx,0,99,span,tr("info"),DIM);
                return;
            }
            int end=data.length-Math.min(offset,Math.max(0,data.length-window)), start=Math.max(0,end-window);
            int x0=left+42,w=span-42;
            int cursor=mx>=x0 && mx<x0+w && my>=top+62 && my<top+132?
                    Math.min(end-1,start+(mx-x0)*window/w):end-1;
            ctx.fill(x0,top+62,x0+w,top+132,0xff08121c);
            for(int x=0;x<8;x++) ctx.fill(x0+x*w/8,top+62,x0+x*w/8+1,top+132,0xff283440);
            for(int i=0;i<4;i++) {
                int y=top+77+17*i, high=15,last=-1;
                for(int k=start;k<end;k++) high=Math.max(high,data[k].levels[i]);
                line(ctx,0,66+17*i,42,"C"+(i+1)+" "+value(data[cursor].levels[i]),COLORS[i]);
                for(int k=start;k<end;k++) {
                    int n=data[k].levels[i];
                    if (n<0) {last=-1;continue;}
                    int point=y-(logic?(n>=threshold?12:0):(int)(12L*n/high));
                    int x=x0+(k-start)*w/window, next=x0+(k-start+1)*w/window;
                    int color=0xff000000|COLORS[i];
                    if (last>=0) ctx.fill(x,Math.min(point,last),x+1,Math.max(point,last)+1,color);
                    ctx.fill(x,point,Math.max(x+1,next),point+1,color);
                    last=point;
                }
            }
            int marker=x0+(cursor-start)*w/window;
            ctx.fill(marker,top+62,marker+1,top+132,0xaaffffff);
            updateMeasurement(data,cursor);
            line(ctx,0,138,span,message.isEmpty()?"#"+data[cursor].tick+"   "+reading.label:message,GOLD);
            if (span>370) line(ctx,281,159,span-351,after>=0?"+"+after:""+data.length,DIM);
        }
    }
}
