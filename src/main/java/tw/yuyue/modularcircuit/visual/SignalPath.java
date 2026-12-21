package tw.yuyue.modularcircuit.visual;

import java.util.*;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.*;
import tw.yuyue.modularcircuit.api.Setting;
import static tw.yuyue.modularcircuit.api.Setting.*;

/** Directed topology, not an event simulator. Stop solid-to-solid propagation. */
final class SignalPath extends Visuals.Overlay {
    private final Setting<String> direction=choice("direction","reverse","forward","reverse");
    private final Setting<Integer> budget=integer("budget",256,8,256);
    private final Setting<Boolean> active=bool("live",true), values=bool("values",true),
            arrows=bool("arrows",true), loops=bool("loops",true);
    private final Setting<Boolean> order=bool("order",true);
    private final Setting<Integer> lifetime=integer("lifetime",60,5,400);
    private final Set<BlockPos> liveNodes=new HashSet<>();
    private final Set<Link> liveLinks=new HashSet<>();
    private Map<BlockPos,String> stamps=Map.of();
    private static final Direction[] DIRS=Direction.values();
    private record Link(BlockPos source,BlockPos dest,Direction side) {}
    private final List<Link> links=new ArrayList<>();
    private final Map<BlockPos,Integer> levels=new LinkedHashMap<>();
    private final Set<BlockPos> stack=new HashSet<>(), feedback=new HashSet<>(), splits=new HashSet<>();
    private BlockPos root;
    private final Set<BlockPos> changes=new HashSet<>();
    boolean contains(BlockPos pos) { return levels.containsKey(pos); }
    boolean valuesShown() { return values.get(); }
    boolean keyPoint(BlockPos pos) {
        return pos.equals(root) || changes.contains(pos) || feedback.contains(pos)
                || splits.contains(pos) || stamps.containsKey(pos);
    }
    private boolean reverse, limited, live, highlight;
    private final CircuitViews.LocalOrder local;
    SignalPath(CircuitViews.LocalOrder local) {
        this.local=local;
        options.addAll(List.of(direction,order,lifetime,active,budget,values,arrows,loops,opacity,xray,background));
        options.addAll(local.options());
    }
    public String id() { return "signal_path"; }

    private static boolean wire(BlockState s) { return s.isOf(Blocks.REDSTONE_WIRE); }
    private static boolean conductor(ClientWorld w,BlockPos p,BlockState s) {
        return !s.emitsRedstonePower() && !Readings.inferred(s) && s.isSolidBlock(w,p);
    }

    private static boolean arm(BlockState s,Direction d) {
        return d.getAxis().isHorizontal() && s.get(RedstoneWireBlock.DIRECTION_TO_WIRE_CONNECTION_PROPERTY.get(d)).isConnected();
    }

    private boolean connects(ClientWorld w,BlockPos a,BlockPos b,Direction d) {
        var src=w.getBlockState(a);
        var dst=w.getBlockState(b);
        if (src.isAir() || dst.isAir()) return false;
        boolean solid=conductor(w,a,src), targetSolid=conductor(w,b,dst);
        if (solid && targetSolid) return false;
        Direction back=d.getOpposite();
        if (dst.getBlock() instanceof AbstractRedstoneGateBlock) {
            var input=dst.get(Properties.HORIZONTAL_FACING);
            if (input==back && dst.isOf(Blocks.COMPARATOR) && src.hasComparatorOutput())
                return !live || Readings.analog(w,a,src)>0;
            if (input!=back && (!d.getAxis().isHorizontal() || d==input ||
                    dst.isOf(Blocks.REPEATER) && !(src.getBlock() instanceof AbstractRedstoneGateBlock))) return false;
        } else if (dst.isOf(Blocks.OBSERVER)) {
            return dst.get(ObserverBlock.FACING)==back;
        } else if (dst.getBlock() instanceof RedstoneTorchBlock) {
            if (dst.isOf(Blocks.REDSTONE_WALL_TORCH) ? dst.get(Properties.HORIZONTAL_FACING)!=d : d!=Direction.UP) return false;
        } else if (wire(dst)) {
            if (wire(src) && !arm(dst,back)) return false;
        } else if (!targetSolid && !Readings.inferred(dst)) return false;
        if (wire(src)) {
            if (d!=Direction.DOWN && !arm(src,d)) return false;
            if (wire(dst) && live)
                return src.get(Properties.POWER)>1 && src.get(Properties.POWER)==dst.get(Properties.POWER)+1;
        } else if (src.getBlock() instanceof AbstractRedstoneGateBlock) {
            if (src.get(Properties.HORIZONTAL_FACING)!=back) return false;
        } else if (src.isOf(Blocks.OBSERVER)) {
            if (src.get(ObserverBlock.FACING)!=back) return false;
        } else if (!src.emitsRedstonePower() && !solid) return false;
        if (!live) return true;
        if (targetSolid) return Readings.weak(w,a,back)>0;
        if (solid && dst.getBlock() instanceof AbstractRedstoneGateBlock && dst.get(Properties.HORIZONTAL_FACING)!=back)
            return false;
        return Readings.emitted(w,a,back)>0;
    }

    private void visit(ClientWorld w,BlockPos p,BlockPos previous) {
        var state=w.getBlockState(p);
        int power=Readings.signal(w,p,state);
        if (power==-2) power=Readings.analog(w,p,state);
        if (power==-2) power=Readings.input(w,p);
        levels.put(p,power);
        stack.add(p);
        // Weak power may drive mechanisms but cannot pass through the next solid block.
        if (!reverse && previous!=null && conductor(w,p,state)) {
            Direction back=Direction.fromVector(previous.getX()-p.getX(),previous.getY()-p.getY(),previous.getZ()-p.getZ());
            if (back!=null && (wire(w.getBlockState(previous)) || live && Readings.strong(w,previous,back)==0)) {
                stack.remove(p);
                return;
            }
        }
        int count=0;
        for (Direction d:DIRS) {
            var other=p.offset(d);
            if (!w.isChunkLoaded(other)) continue;
            if (wire(state) && arm(state,d) && !wire(w.getBlockState(other))) {
                var slope=w.getBlockState(other).isSolidBlock(w,other)?other.up():other.down();
                if (wire(w.getBlockState(slope)) && (slope.getY()<p.getY() || !w.getBlockState(p.up()).isSolidBlock(w,p.up())))
                    if (!slope.equals(previous)) count+=follow(w,p,slope,d);
            }
            if (!other.equals(previous)) count+=follow(w,p,other,d);
        }
        if (count>1) splits.add(p);
        stack.remove(p);
    }

    private int follow(ClientWorld w,BlockPos p,BlockPos other,Direction dir) {
        var src=reverse?other:p;
        var dst=reverse?p:other;
        var d=reverse?dir.getOpposite():dir;
        if (!connects(w,src,dst,d)) return 0;
        if (reverse && !p.equals(root) && conductor(w,p,w.getBlockState(p))
                && (wire(w.getBlockState(src)) || live && Readings.strong(w,src,dir)==0)) return 0;
        if (stack.contains(other)) { feedback.add(other);feedback.add(p); }
        if (!levels.containsKey(other) && levels.size()>=budget.get()) { limited=true;return 0; }
        links.add(new Link(src,dst,d));
        if (!levels.containsKey(other)) visit(w,other,p);
        return 1;
    }

    private void reset() {
        links.clear();levels.clear();changes.clear();stack.clear();feedback.clear();splits.clear();limited=false;
    }
    public void onDisable() {
        reset();
        local.clear();
        root=null;
        liveNodes.clear();
        liveLinks.clear();
        stamps=Map.of();
        PathTrace.stop();
    }
    public void tick() {
        reset();
        reverse=direction.get().equals("reverse");
        var hit=VisualDisplay.trackedTarget();
        var client=MinecraftClient.getInstance();
        var world=client.world;
        if (hit==null || world==null || !world.isChunkLoaded(hit)) { onDisable();return; }
        root=hit.toImmutable();
        local.tick();
        live=active.get();
        highlight=live && order.get() && client.getServer()!=null;
        liveNodes.clear();
        liveLinks.clear();
        if (highlight) {
            // Keep listening to downstream components through falling edges.
            visit(world,root,null);
            liveNodes.addAll(levels.keySet());
            liveLinks.addAll(links);
            reset();
            live=false;
        }
        visit(world,root,null);
        for (var link:links) if (!Objects.equals(levels.get(link.source),levels.get(link.dest)))
            changes.add(reverse?link.source:link.dest);
        if (order.get() && client.getServer()!=null) {
            PathTrace.start(world,root,reverse,levels.keySet());
            stamps=PathTrace.snapshot(world.getTime(),lifetime.get());
        } else {
            PathTrace.stop();
            stamps=Map.of();
        }
    }
    @Override public void renderWorld(WorldRenderContext ctx) {
        if (MinecraftClient.getInstance().options.hudHidden || root==null) return;
        // Each painter must flush its own batch before the next one begins.
        super.renderWorld(ctx);
        local.render(ctx,root,levels.keySet());
    }
    void draw(WorldRenderContext ctx,Painter p) {
        if (root==null) return;
        int line=reverse?0xb58aff:0x52eaff;
        if (arrows.get()) for (var link:links) p.arrow(link.dest,link.side.getOpposite(),
                highlight && !liveLinks.contains(link)?0x8596a6:line);
        for (var e:levels.entrySet()) {
            var pos=e.getKey();
            boolean cycle=loops.get() && feedback.contains(pos);
            int color=cycle?0xff6388:pos.equals(root)?0xffda75:highlight && !liveNodes.contains(pos)?0x8596a6:splits.contains(pos)?0x73ff93:line;
            p.box(pos,color);
            String text=values.get()?(e.getValue()<0?"?":""+e.getValue()):"";
            if (VisualDisplay.summarizes(pos) && Visuals.hasOutput(ctx.world(),pos,e.getValue())) text="";
            if (cycle) text+=" "+CircuitViews.tr("loop");
            if (pos.equals(root) && !(VisualDisplay.smartTarget(pos) && links.isEmpty() && !limited && !cycle && text.isEmpty())) text="~"+CircuitViews.tr(reverse?"reverse":"forward")+(text.isBlank()?"":" "+text)+(limited?" ...":"");
            if (!text.isBlank() && (keyPoint(pos) || VisualDisplay.detail(pos))) p.label(pos,.82,0,text,color);
            var stamp=stamps.get(pos);
            if (stamp!=null) {
                var state=ctx.world().getBlockState(pos);
                double y=Math.max(1.06,Visuals.top(ctx.world(),pos,state)+Visuals.targetRows(state)*.194);
                p.layer="order";
                p.label(pos,y,0,stamp,0xffed9c,true);
                p.layer=id();
            }
        }
    }
}
