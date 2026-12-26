package tw.yuyue.modularcircuit.visual;

import java.util.*;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;
import net.minecraft.util.math.*;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.core.FeatureManager;
import static tw.yuyue.modularcircuit.api.Setting.*;

/** One frame collects labels across independently toggled overlays. Never changes sampler state. */
public final class VisualDisplay implements ToggleFeature {
    private final Setting<String> view=choice("view","smart","smart","custom");
    private final Setting<String> range=choice("range","target","focus","target","compact");
    private boolean enabled;
    private final Setting<Integer> near=integer("near",4,1,32), far=integer("far",12,1,128);
    private final Setting<String> placement=choice("placement","hotbar","hotbar","right","world");
    private static final List<String> FIELDS=List.of("signal","comparator","delay","tick_priority",
            "power","qc","signal_path","order","piston_preview","update_range");
    private final Map<String,Setting<Boolean>> fields=new LinkedHashMap<>();
    private final Setting<String> layout=string("layout",String.join(",",FIELDS),512);
    private final Map<String,Setting<String>> lines=new LinkedHashMap<>();
    private List<String> sorted=FIELDS;
    private String lastLayout;
    private final List<Setting<?>> options;
    private final Setting<Boolean> occlusion=bool("occlusion",true);
    private final Momentary expand=new Momentary("visual_expand"), hide=new Momentary("visual_hide");
    private final Set<BlockPos> pins=new LinkedHashSet<>();
    private final List<Mark> queue=new ArrayList<>(), panel=new ArrayList<>();
    private final Set<BlockPos> prior=new HashSet<>();
    private record Shape(BlockPos pos,Direction arrow,int color,int alpha,String layer) {}
    private final List<Shape> solids=new ArrayList<>();
    static void depthShape(BlockPos p,Direction arrow,int rgb,int alpha,String layer) {
        frame.solids.add(new Shape(p,arrow,rgb,alpha,layer));
    }
    private final List<Rect> occupied=new ArrayList<>();
    private FeatureManager manager;
    private WorldRenderContext ctx;
    private static VisualDisplay frame;
    private BlockPos target;
    private String mode;
    private SignalPath path;
    private final Matrix4f projection=new Matrix4f();
    private int width,height;
    private static VisualDisplay controls;
    static BlockPos trackedTarget() {
        var hit=Visuals.target();
        if (hit!=null || controls==null || controls.pins.isEmpty()) return hit;
        var client=MinecraftClient.getInstance();
        if (client.world==null || client.player==null) return null;
        BlockPos last=null;
        for (var p:controls.pins)
            if (client.world.isChunkLoaded(p) && p.isWithinDistance(client.player.getBlockPos(),128)) last=p;
        return last;
    }
    private record Rect(float x,float y,float w,float h) {
        boolean overlaps(Rect r) { return Math.abs(x-r.x)<w+r.w && Math.abs(y-r.y)<h+r.h; }
    }
    private record Mark(BlockPos key, Matrix4f matrix, float scale, String text, int rgb,
                        int opacity, int bg, boolean xray, int priority, double distance) {}

    public String id() { return "visual_mode"; }
    public String category() { return "visual"; }
    public VisualDisplay() {
        var list=new ArrayList<Setting<?>>(List.of(view,placement,range,near,far,occlusion));
        for (String key:FIELDS) fields.put(key,bool("hud_"+key,true));
        for (String key:FIELDS) lines.put(key,choice("line_"+key,"auto","auto","1","2"));
        list.addAll(fields.values());
        list.addAll(lines.values());
        list.add(layout);
        options=List.copyOf(list);
    }
    public List<Setting<?>> settings() { return options; }

    // Filter target text only. Sources, pins and the full-detail view remain independent.
    static boolean includes(BlockPos pos,String layer) {
        return !summarizes(pos) || frame.selected(layer);
    }
    private boolean selected(String layer) {
        var field=fields.get(layer);
        return !custom() || field==null || field.get();
    }
    public boolean custom() { return view.get().equals("custom"); }
    public List<String> order() {
        if (!layout.get().equals(lastLayout)) {
            var ids=new LinkedHashSet<>(Arrays.asList(layout.get().split(",")));
            ids.retainAll(FIELDS);
            ids.addAll(FIELDS);
            sorted=List.copyOf(ids);
            lastLayout=layout.get();
        }
        return sorted;
    }
    public void move(String key,int delta) {
        var list=new ArrayList<>(order());
        int i=list.indexOf(key);
        if (i<0 || i+delta<0 || i+delta>=list.size()) return;
        list.remove(i);
        list.add(i+delta,key);
        layout.parse(String.join(",",list));
        manager.changed();
    }
    public Setting<Boolean> field(String id) { return fields.get(id); }
    public Setting<String> row(String id) { return lines.get(id); }
    public void resetLayout() {
        layout.reset();
        lines.values().forEach(Setting::reset);
        manager.changed();
    }
    public void onEnable() { enabled=true; }
    public void onDisable() { enabled=false; clear(); }
    public boolean requiresWorld() { return true; }
    static boolean smartTarget(BlockPos pos) { return summarizes(pos) && !frame.custom(); }
    private static void notifyPlayer(Text text) {
        var player=MinecraftClient.getInstance().player;
        if (player!=null) player.sendMessage(text,true);
    }
    private static class Momentary implements HoldFeature {
        private final String id;
        boolean down;
        Momentary(String id) { this.id=id; }
        public String id() { return id; }
        public String category() { return "visual"; }
        public boolean listed() { return false; }
        public String parentId() { return "visual_mode"; }
        public boolean requiresWorld() { return true; }
        public void onEnable() { down=true; }
        public void onDisable() { down=false; }
    }
    public void register(FeatureManager manager) {
        this.manager=manager;
        controls=this;
        manager.register(this);
        manager.register(expand);
        manager.register(hide);
        manager.register(new ActionFeature() {
            public String id() { return "visual_pin"; }
            public String category() { return "visual"; }
            public boolean listed() { return false; }
            public String parentId() { return "visual_mode"; }
            public boolean requiresWorld() { return true; }
            public void execute() {
                if (!enabled) { notifyPlayer(Text.translatable("mc.gui.display_off"));return; }
                var pos=Visuals.target();
                if (pos==null) pins.clear();
                else if (!pins.remove(pos)) {
                    if (pins.size()>=16) pins.remove(pins.iterator().next());
                    pins.add(pos.toImmutable());
                }
                notifyPlayer(Text.translatable("mc.gui.pins",pins.size()));
            }
        });
        for (var feature:manager.features()) if (feature instanceof SignalPath trace) path=trace;
    }
    public void clear() { pins.clear(); prior.clear(); panel.clear(); queue.clear(); }
    public boolean hidden() { return enabled && hide.down || MinecraftClient.getInstance().options.hudHidden; }
    public void begin(WorldRenderContext context) {
        ctx=context;
        target=Visuals.target();
        mode=!enabled || expand.down?"full":range.get();
        panel.clear();
        queue.clear();
        values.clear();
        occupied.clear();
        solids.clear();
        frame=this;
        var window=MinecraftClient.getInstance().getWindow();
        width=window.getScaledWidth();
        height=window.getScaledHeight();
        projection.set(context.projectionMatrix());
    }
    static boolean full() { return frame==null || "full".equals(frame.mode); }
    static Set<BlockPos> pinned() { return frame==null?Set.of():frame.pins; }
    public static boolean managesRange() { return controls!=null && controls.enabled; }
    static boolean targetOnly(boolean local) {
        return managesRange()? !controls.expand.down && controls.range.get().equals("target") : local;
    }
    static int scanRange(int local) {
        return managesRange()? Math.min(32,controls.radius()) : local;
    }

    private boolean important(BlockPos p) { return p.equals(target) || pins.contains(p); }
    private boolean traced(BlockPos p) { return path!=null && path.contains(p); }
    private double distance(BlockPos p) { return ctx.camera().getPos().squaredDistanceTo(Vec3d.ofCenter(p)); }
    private int radius() { return Math.max(near.get(),far.get()); }
    static boolean visible(BlockPos p) {
        if (full() || frame.important(p)) return true;
        if ("target".equals(frame.mode)) return false;
        return frame.traced(p) || frame.distance(p)<=frame.radius()*frame.radius();
    }
    static boolean allowXray(BlockPos p) {
        return full() || !frame.occlusion.get() || frame.important(p) || frame.traced(p);
    }
    static boolean summarizes(BlockPos pos) {
        return !full() && pos.equals(frame.target);
    }
    static boolean detail(BlockPos p) {
        return full() || frame.important(p) || "focus".equals(frame.mode) && frame.distance(p)<=frame.near.get()*frame.near.get();
    }
    static void collect(BlockPos pos,Matrix4f m,float scale,String text,int rgb,
                        int opacity,int bg,boolean xray,String layer) {
        var f=frame;
        boolean hit=pos.equals(f.target);
        if (hit && !f.selected(layer)) return;
        boolean pin=f.pins.contains(pos);
        // Direct notifications and rail/dust writes belong to the targeted trace, not the ambient scan.
        boolean related=layer.equals("order");
        if (f.mode.equals("target") && !hit && !pin && !related) return;
        double dist=f.distance(pos);
        boolean onPath=f.traced(pos);
        boolean key=onPath && f.path.keyPoint(pos);
        if (!hit && !pin && !related) {
            if (!onPath && dist>f.radius()*f.radius()) return;
            if (!detail(pos)) {
                if (layer.equals("comparator") || layer.equals("power") || layer.equals("qc")) return;
                if (layer.equals("signal") && onPath && !key && f.path.valuesShown()) return;
                boolean signal=layer.equals("signal") && !text.equals("0") && dist<=f.near.get()*f.near.get();
                if (f.mode.equals("compact") && !key && !signal && !layer.equals("delay") && !layer.equals("tick_priority")
                        && !layer.equals("piston_preview") && !layer.equals("order")) return;
            }
        }
        int rank=hit?0:pin?1:key || related?2:onPath?3:layer.equals("delay")?4:5;
        if ((layer.equals("signal_path") || layer.equals("signal")) &&
                text.equals(f.values.putIfAbsent(pos,text))) return;
        var mark=new Mark(pos,m,scale,text,rgb,opacity,bg,xray && (hit || allowXray(pos)),rank,dist);
        if (hit) {
            if (layer.equals("signal")) {
                String value=Text.translatable("mc.gui.level").getString()+" "+text;
                mark=new Mark(mark.key,m,scale,value,rgb,opacity,bg,false,rank,dist);
            }
            // Stable ordering even when layers are enabled in a different sequence.
            int index=f.order().indexOf(layer);
            if (index<0) { f.queue.add(mark);return; }
            f.panel.add(new Mark(mark.key,m,scale,mark.text,rgb,opacity,bg,xray,index,dist));
        } else f.queue.add(mark);
    }
    private final Map<BlockPos,String> values=new HashMap<>();
    // Use scaled screen coordinates so GUI scale and FOV changes are picked up every frame.
    // Entity and marker names can overlap even when their anchors occupy different blocks.
    static boolean placeLabel(Matrix4f matrix,float scale,String text) {
        var f=frame;
        if(f==null) return true;
        for(int step=0;step<8;step++) {
            var rect=f.project(matrix,scale,text);
            if(rect==null) return false;
            boolean free=true;
            for(var used:f.occupied) if(rect.overlaps(used)) { free=false;break; }
            if(free) {
                if(f.occupied.size()<512) f.occupied.add(rect);
                return true;
            }
            matrix.translate(0,scale*15,0);
        }
        return false;
    }

    /**
     * Places a stack of entity label lines (bottom line first) as one unit: the whole stack moves up together until
     * none of its lines overlaps a label already placed this frame. Returns false when it stays covered or off screen.
     */
    static boolean placeStack(List<Matrix4f> matrices,float[] scales,String[] texts) {
        var f=frame;
        if(f==null) return true;
        float step=0;
        for(float scale:scales) step=Math.max(step,scale*15);
        for(int attempt=0;attempt<8;attempt++) {
            var rects=new ArrayList<Rect>();
            boolean free=true;
            for(int i=0;i<texts.length;i++) {
                var rect=f.project(matrices.get(i),scales[i],texts[i]);
                if(rect==null) return false;
                rects.add(rect);
                for(var used:f.occupied) if(rect.overlaps(used)) { free=false;break; }
            }
            if(free) {
                for(var rect:rects) if(f.occupied.size()<512) f.occupied.add(rect);
                return true;
            }
            for(var m:matrices) m.translate(0,step,0);
        }
        return false;
    }

    private Rect project(Mark mark) {
        return project(mark.matrix,mark.scale,mark.text);
    }
    private Rect project(Matrix4f matrix,float scale,String text) {
        var mat=new Matrix4f(projection).mul(matrix);
        var center=mat.transform(new Vector4f(0,0,0,1));
        if (center.w<=0 || Math.abs(center.z)>center.w) return null;
        float x=(center.x/center.w+1)*width/2, y=(1-center.y/center.w)*height/2;
        float half=MinecraftClient.getInstance().textRenderer.getWidth(text)/2f+1;
        float w=Math.abs(mat.m00()*scale*half/center.w)*width/2+1;
        float h=Math.abs(mat.m11()*scale*6/center.w)*height/2+1;
        return x+w<0 || x-w>width || y+h<0 || y-h>height?null:new Rect(x,y,w,h);
    }
    private void layout() {
        queue.sort(Comparator.comparingInt(Mark::priority).thenComparingInt(a->prior.contains(a.key)?0:1)
                .thenComparingDouble(Mark::distance));
        prior.clear();
        occupied.add(new Rect(width/2f,height/2f,10,10));
        occupied.add(new Rect(width/2f,height-30,101,30));
        if (!panel.isEmpty()) {
            if (placement.get().equals("hotbar")) occupied.add(new Rect(width/2f,summaryBottom()-10,summaryWidth()/2f,16));
            else occupied.add(new Rect(width-panelWidth()/2f,panelTop()+panel.size()*6,panelWidth()/2f,10+panel.size()*6));
        }
        var accepted=new ArrayList<Mark>();
        var rows=new HashMap<BlockPos,Integer>();
        boolean compact=mode.equals("compact");
        boolean tracking=path!=null && target!=null && path.contains(target);
        int peripheral=0;
        for (var a:queue) {
            // Cap off-path labels separately so dense repeated components cannot fill the view.
            if (a.priority>1 && accepted.size()>=(compact?10:36)) break;
            if (a.priority>=4 && peripheral>=(compact?4:tracking?8:20)) continue;
            int count=rows.getOrDefault(a.key,0);
            if (a.priority>=2 && count>=(mode.equals("compact")?1:detailKey(a)?4:2)) continue;
            var rect=project(a);
            if (rect==null) continue;
            int tries=a.priority<2?12:1;
            while (tries-->0 && collides(rect)) {
                a.matrix.translate(0,.22f,0);
                rect=project(a);
                if (rect==null) break;
            }
            if (rect==null || collides(rect)) continue;
            if (rect.x-rect.w<2 || rect.x+rect.w>width-2 || rect.y-rect.h<2 || rect.y+rect.h>height-2) continue;
            if (a.priority>=4) peripheral++;
            occupied.add(rect);
            accepted.add(a);
            prior.add(a.key);
            rows.put(a.key,count+1);
        }
        // Two batches keep the depth state consistent for backgrounds and text.
        for (boolean through:new boolean[]{false,true}) {
            try (var painter=new Painter(ctx,through,100,0)) {
                for (var a:accepted) if (a.xray==through)
                    painter.write(a.matrix,a.scale,a.text,a.rgb,a.opacity,a.bg);
            }
        }
    }
    private boolean detailKey(Mark a) { return a.distance<=near.get()*near.get(); }
    private boolean collides(Rect rect) {
        for (var other:occupied) if (rect.overlaps(other)) return true;
        return false;
    }
    public void finish() {
        try {
            if (!solids.isEmpty()) try (var painter=new Painter(ctx,false,100,0)) {
                for (var s:solids) { painter.layer=s.layer; painter.shape(s.pos,s.arrow,s.color,s.alpha); }
            }
            if (!pins.isEmpty()) try (var painter=new Painter(ctx,false,90,0)) {
                for (var pos:pins) if (ctx.world().isChunkLoaded(pos)) painter.box(pos,0xffca58);
            }
            if (!panel.isEmpty()) {
                panel.sort(Comparator.comparingInt(Mark::priority));
                var seen=new HashSet<String>();
                panel.removeIf(a->!seen.add(a.text));
                if (placement.get().equals("world")) {
                    for (var a:panel)
                        queue.add(new Mark(a.key,a.matrix,a.scale,a.text,a.rgb,a.opacity,a.bg,a.xray,0,a.distance));
                    panel.clear();
                }
            }
            if (!full() && !queue.isEmpty()) layout();
            else prior.clear();
        } finally { frame=null; ctx=null; queue.clear(); solids.clear(); }
    }
    private int summaryWidth() { return Math.min(180,width-16); }

    private int summaryBottom() {
        var client=MinecraftClient.getInstance();
        // Vanilla hotbar is 182 GUI pixels wide and 22 high. Keep a five-pixel gap.
        int reserve=27;
        if (client.player!=null && client.interactionManager!=null && client.interactionManager.hasStatusBars()) {
            int rows=(int)Math.ceil((client.player.getMaxHealth()+client.player.getAbsorptionAmount())/20.0);
            reserve=Math.max(54,44+rows*10);
            if (client.player.isSubmergedInWater() || client.player.getAir()<client.player.getMaxAir()) reserve+=10;
            if (client.player.hasVehicle()) reserve+=20;
        }
        var hud=(tw.yuyue.modularcircuit.mixin.HudInfoAccessor)client.inGameHud;
        if (hud.modularCircuit$heldTicks()>0 && client.player!=null && !client.player.getMainHandStack().isEmpty())
            reserve=Math.max(reserve,reserve==27?49:64);
        if (reserve>35 && hud.modularCircuit$messageTicks()>0) reserve=Math.max(reserve,74);
        return Math.max(26,height-reserve);
    }
    // A fixed row always wins space over auto items. Neither row can push a fixed item to the other.
    private List<List<Mark>> arrange() {
        var result=List.of(new ArrayList<Mark>(),new ArrayList<Mark>());
        var font=MinecraftClient.getInstance().textRenderer;
        int[] used={0,0};
        int limit=summaryWidth()-12;
        for (boolean auto:new boolean[]{false,true}) for (var mark:panel) {
            String field=order().get(mark.priority);
            String assignment=row(field).get();
            if (auto!=assignment.equals("auto")) continue;
            int width=font.getWidth(mark.text);
            int i=assignment.equals("2")?1:0;
            if (auto && used[0]!=0 && used[0]+width+8>limit) i=1;
            result.get(i).add(mark);
            used[i]+=width+(used[i]==0?0:8);
        }
        for (var row:result) row.sort(Comparator.comparingInt(Mark::priority));
        return List.of(result.get(0),result.get(1));
    }

    private void summary(DrawContext draw) {
        var font=MinecraftClient.getInstance().textRenderer;
        int limit=summaryWidth()-12;
        var rows=arrange();
        int bottom=summaryBottom();
        for (int i=0;i<2;i++) {
            var row=rows.get(i);
            if (row.isEmpty()) continue;
            int total=8*(row.size()-1);
            for (var m:row) total+=font.getWidth(m.text);
            int size=Math.min(total,limit),x=(width-size)/2,end=x+size;
            int y=bottom-11-(1-i)*12;
            draw.fill(x-5,y-2,end+5,y+10,0xb0101822);
            boolean clipped=total>limit;
            int right=end-(clipped?font.getWidth("..."):0);
            for (var m:row) {
                if (m!=row.get(0)) {
                    if (right-x<12) break;
                    draw.fill(x+3,y,x+4,y+8,0x90788999);
                    x+=8;
                }
                String value=font.trimToWidth(m.text,right-x);
                draw.drawTextWithShadow(font,value,x,y,m.rgb);
                x+=font.getWidth(value);
                if (!value.equals(m.text)) break;
            }
            if (clipped) draw.drawTextWithShadow(font,"...",right,y,0xffdf78);
        }
    }
    private int panelTop() { return Math.max(8,Math.min(42,height-panel.size()*12-24)); }
    private int panelWidth() {
        var font=MinecraftClient.getInstance().textRenderer;
        int w=92;
        for (var a:panel) w=Math.max(w,font.getWidth(a.text)+16);
        return Math.min(w,width/2-8);
    }
    public void hud(DrawContext draw) {
        var client=MinecraftClient.getInstance();
        if (panel.isEmpty() || client.world==null || hide.down || expand.down) return;
        var font=client.textRenderer;
        if (placement.get().equals("hotbar")) { summary(draw);return; }
        int x=width-panelWidth(),y=panelTop();
        var seen=new LinkedHashSet<String>();
        for (var a:panel) {
            if (!seen.add(a.text) || y>height-20) continue;
            draw.fill(x,y-2,width-5,y+10,0xb0101822);
            draw.fill(x,y-2,x+2,y+10,0xff000000|a.rgb);
            draw.drawTextWithShadow(font,font.trimToWidth(a.text,width-x-13),x+5,y,a.rgb);
            y+=12;
        }
    }
}
