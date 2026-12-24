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
    private final Setting<Integer> budget=integer("budget",65535,8,Integer.MAX_VALUE);
    private final Setting<Boolean> active=bool("live",true), values=bool("values",true),
            arrows=bool("arrows",true), loops=bool("loops",true);
    private final Setting<Boolean> order=bool("order",true);
    private final Setting<Integer> lifetime=integer("lifetime",60,5,400);
    private Map<BlockPos,String> stamps=Map.of();
    private static final Direction[] DIRS=Direction.values();
    private record Link(BlockPos source,BlockPos dest,Direction side) {}
    private Map<BlockPos,Integer> levels=Map.of();
    private BlockPos root;
    Set<BlockPos> positions() { return levels.keySet(); }
    boolean contains(BlockPos pos) { return levels.containsKey(pos); }
    boolean valuesShown() { return values.get(); }
    boolean keyPoint(BlockPos pos) {
        return pos.equals(root) || current.changes.contains(pos) || current.feedback.contains(pos)
                || current.splits.contains(pos) || stamps.containsKey(pos);
    }
    private boolean reverse, live, highlight;
    private final CircuitViews.LocalOrder local;
    SignalPath(CircuitViews.LocalOrder local) {
        this.local=local;
        options.addAll(List.of(direction,order,lifetime,active,budget,values,arrows,loops,opacity,xray,background));
        options.addAll(local.options());
    }
    public String id() { return "signal_path"; }

    private static boolean wire(BlockState s) { return s.isOf(Blocks.REDSTONE_WIRE); }
    private static boolean gate(BlockState s) { return s.getBlock() instanceof AbstractRedstoneGateBlock; }
    private static boolean conductor(ClientWorld w,BlockPos p,BlockState s) { return s.isSolidBlock(w,p); }
    private static boolean arm(BlockState s,Direction d) {
        return d.getAxis().isHorizontal() && s.get(RedstoneWireBlock.DIRECTION_TO_WIRE_CONNECTION_PROPERTY.get(d)).isConnected();
    }
    private static boolean mechanism(BlockState s) {
        return Readings.inferred(s) || s.getBlock() instanceof AbstractRailBlock
                || s.getBlock() instanceof CommandBlock || s.isOf(Blocks.STRUCTURE_BLOCK)
                || s.isOf(Blocks.BIG_DRIPLEAF) || s.isOf(Blocks.CALIBRATED_SCULK_SENSOR);
    }
    private static boolean qc(BlockState s) {
        return s.getBlock() instanceof PistonBlock || s.getBlock() instanceof DispenserBlock;
    }
    private static boolean dustInput(BlockState s, Direction d) {
        return d==Direction.DOWN || arm(s,d);
    }

    // back is the direction from receiver to emitter, as required by RedstoneView.
    private static boolean output(ClientWorld w,BlockPos a,BlockState src,Direction back,boolean strong,boolean live) {
        if (!src.emitsRedstonePower()) return false;
        if (wire(src)) return dustInput(src,back.getOpposite()) && (!live || src.get(Properties.POWER)>0);
        if (gate(src) && src.get(Properties.HORIZONTAL_FACING)!=back) return false;
        if (src.isOf(Blocks.OBSERVER) && src.get(ObserverBlock.FACING)!=back) return false;
        if (live) return (strong?Readings.strong(w,a,back):Readings.weak(w,a,back))>0;
        if (gate(src) || src.isOf(Blocks.OBSERVER)) return true;
        if (src.getBlock() instanceof RedstoneTorchBlock) {
            if (strong) return back==Direction.DOWN;
            return back!=(src.isOf(Blocks.REDSTONE_WALL_TORCH)?src.get(Properties.HORIZONTAL_FACING):Direction.UP);
        }
        if (!strong) return true;
        // Query vanilla attachment directions even when a switch is currently off.
        if (src.contains(Properties.POWERED)) src=src.with(Properties.POWERED,true);
        if (src.contains(Properties.POWER)) src=src.with(Properties.POWER,15);
        if (src.isOf(Blocks.TRAPPED_CHEST) || src.getBlock() instanceof SculkSensorBlock) return back==Direction.UP;
        return src.getStrongRedstonePower(w,a,back)>0;
    }

    // A solid powered by dust may feed mechanisms, but dust never feeds another dust through a cube.
    private enum Mode { DIRECT, RELAY, NO_DUST, END }
    private record Step(BlockPos pos,BlockPos previous,Direction side,Mode mode,boolean leave) {}
    private static final class Graph {
        final Map<BlockPos,Integer> levels=new LinkedHashMap<>();
        final Set<Link> links=new LinkedHashSet<>();
        final Set<BlockPos> changes=new HashSet<>(), feedback=new HashSet<>(), splits=new HashSet<>();
        boolean limited;
    }
    private final class Scan {
        final Graph graph=new Graph();
        final boolean live;
        final Deque<Step> work=new ArrayDeque<>();
        final Map<BlockPos,Integer> seen=new HashMap<>();
        final Set<BlockPos> stack=new HashSet<>();
        Scan(boolean live) {
            this.live=live;
            work.push(new Step(root,null,null,Mode.DIRECT,false));
        }
        boolean advance(ClientWorld w,long deadline) {
            int remaining=2048;
            while (!work.isEmpty() && remaining-->0) {
                Step step=work.pop();
                BlockPos p=step.pos;
                if (step.leave) { stack.remove(p); continue; }
                if (!w.isChunkLoaded(p)) continue;
                var state=w.getBlockState(p);
                if (!graph.levels.containsKey(p)) {
                    if (graph.levels.size()>=maxNodes) { graph.limited=true; continue; }
                    if ((graph.levels.size() & 1023)==1023) {
                        Runtime vm=Runtime.getRuntime();
                        if (vm.maxMemory()-vm.totalMemory()+vm.freeMemory()<Math.min(96L<<20,vm.maxMemory()/8)) {
                            graph.limited=true;
                            work.clear();
                            break;
                        }
                    }
                    int power=Readings.signal(w,p,state);
                    if (power==-2) power=Readings.analog(w,p,state);
                    if (power==-2) power=Readings.input(w,p);
                    graph.levels.put(p,power);
                }
                if (step.previous!=null) {
                    var prev=step.previous;
                    graph.links.add(reverse ? new Link(p,prev,step.side.getOpposite()) : new Link(prev,p,step.side));
                    if (!Objects.equals(graph.levels.get(prev),graph.levels.get(p))) graph.changes.add(p);
                    if (stack.contains(p)) { graph.feedback.add(p); graph.feedback.add(prev); }
                }
                int bit=1<<step.mode.ordinal(), mask=seen.getOrDefault(p,0);
                if ((mask&bit)!=0 || step.mode==Mode.END) continue;
                seen.put(p,mask|bit);
                if (stack.add(p)) work.push(new Step(p,null,null,step.mode,true));
                int before=work.size();
                for (Direction dir:DIRS) {
                    var q=p.offset(dir);
                    if (!w.isChunkLoaded(q)) continue;
                    var other=w.getBlockState(q);
                    if (state.getBlock() instanceof PoweredRailBlock && dir.getAxis().isHorizontal()) {
                        var shape=state.get(PoweredRailBlock.SHAPE);
                        int rise=railHeight(shape,dir);
                        if (rise>=0) for (int y=rise; y>=rise-1; y--) {
                            var rail=q.add(0,y,0);
                            var adjacent=w.getBlockState(rail);
                            if (!rail.equals(step.previous) && adjacent.isOf(state.getBlock())
                                    && railHeight(adjacent.get(PoweredRailBlock.SHAPE),dir.getOpposite())==rise-y
                                    && (!live || state.get(Properties.POWERED) && adjacent.get(Properties.POWERED))) {
                                work.push(new Step(rail,p,dir,Mode.DIRECT,false));
                                break;
                            }
                        }
                    }
                    if (!q.equals(step.previous)) {
                        connect(w,p,q,dir,step.mode,false);
                        if (wire(state) && arm(state,dir) && !wire(other)) {
                            var slope=other.isSolidBlock(w,q)?q.up():q.down();
                            if (!slope.equals(step.previous) && wire(w.getBlockState(slope))
                                    && (slope.getY()<p.getY() || !w.getBlockState(p.up()).isSolidBlock(w,p.up())))
                                connect(w,p,slope,dir,step.mode,false);
                        }
                    }
                    // Comparator rear inputs can be read through one conducting cube.
                    if (dir.getAxis().isHorizontal() && conductor(w,q,other)
                            && (reverse?state.isOf(Blocks.COMPARATOR):state.hasComparatorOutput())) {
                        var far=q.offset(dir);
                        if (w.isChunkLoaded(far) && !far.equals(step.previous)) {
                            var src=reverse?far:p;
                            var dst=reverse?p:far;
                            var source=w.getBlockState(src);
                            var target=w.getBlockState(dst);
                            if (source.hasComparatorOutput() && target.isOf(Blocks.COMPARATOR)
                                    && target.get(Properties.HORIZONTAL_FACING)==(reverse?dir:dir.getOpposite())
                                    && !other.hasComparatorOutput() && (!live || Readings.analog(w,src,source)>0))
                                work.push(new Step(far,p,dir,reverse?Mode.END:Mode.DIRECT,false));
                        }
                    }
                    if (dir!=(reverse?Direction.DOWN:Direction.UP) && (!reverse || qc(state))) {
                        var diagonal=reverse?q.up():q.down();
                        if (!diagonal.equals(p) && !diagonal.equals(step.previous)
                                && (reverse || qc(w.getBlockState(diagonal))))
                            connect(w,p,diagonal,dir,step.mode,true);
                    }
                }
                if (work.size()-before>1) graph.splits.add(p);
                if (System.nanoTime()>=deadline) break;
            }
            return work.isEmpty();
        }

        private static int railHeight(net.minecraft.block.enums.RailShape shape,Direction d) {
            return switch (shape) {
                case NORTH_SOUTH -> d.getAxis()==Direction.Axis.Z ? 0:-1;
                case EAST_WEST -> d.getAxis()==Direction.Axis.X ? 0:-1;
                case ASCENDING_NORTH -> rise(d,Direction.NORTH);
                case ASCENDING_SOUTH -> rise(d,Direction.SOUTH);
                case ASCENDING_WEST -> rise(d,Direction.WEST);
                case ASCENDING_EAST -> rise(d,Direction.EAST);
                default -> -1;
            };
        }
        private static int rise(Direction d, Direction slope) {
            return d==slope?1:d==slope.getOpposite()?0:-1;
        }

        private boolean charged(ClientWorld w,BlockPos p,boolean excludeWire) {
            for (Direction side:DIRS) {
                var source=p.offset(side);
                if (!w.isChunkLoaded(source)) continue;
                var state=w.getBlockState(source);
                if (!(excludeWire && wire(state)) && output(w,source,state,side,true,live)) return true;
            }
            return false;
        }

        private void connect(ClientWorld w,BlockPos p,BlockPos q,Direction dir,Mode mode,boolean quasi) {
            var a=reverse?q:p;
            var b=reverse?p:q;
            var src=w.getBlockState(a);
            var dst=w.getBlockState(b);
            if (src.isAir() || dst.isAir()) return;
            Direction d=reverse?dir.getOpposite():dir, back=d.getOpposite();
            boolean fromRelay=!reverse && mode!=Mode.DIRECT;
            boolean needRelay=reverse && mode!=Mode.DIRECT;
            boolean input=quasi || mechanism(dst);
            if (dst.isOf(Blocks.CALIBRATED_SCULK_SENSOR))
                input=dst.get(Properties.HORIZONTAL_FACING)==d;
            if (!quasi && dst.getBlock() instanceof PistonBlock && dst.get(Properties.FACING)==back) input=false;
            if (gate(dst)) {
                var facing=dst.get(Properties.HORIZONTAL_FACING);
                if (facing==back) {
                    if (dst.isOf(Blocks.COMPARATOR) && src.hasComparatorOutput()) {
                        if (!live || Readings.analog(w,a,src)>0)
                            work.push(new Step(q,p,dir,reverse?Mode.END:Mode.DIRECT,false));
                        return;
                    }
                    input=true;
                } else {
                    if (!d.getAxis().isHorizontal() || d==facing || fromRelay) return;
                    if (dst.isOf(Blocks.REPEATER) && !gate(src)) return;
                    if (!wire(src) && !src.isOf(Blocks.REDSTONE_BLOCK) && !output(w,a,src,back,true,live)) return;
                    if (wire(src) && live && src.get(Properties.POWER)==0) return;
                    work.push(new Step(q,p,dir,Mode.DIRECT,false));
                    return;
                }
            } else if (dst.isOf(Blocks.OBSERVER) && dst.get(ObserverBlock.FACING)==back && !fromRelay && !needRelay) {
                if (!live || dst.get(Properties.POWERED)) {
                    work.push(new Step(q,p,dir,Mode.DIRECT,false));
                    return;
                }
            } else if (dst.getBlock() instanceof RedstoneTorchBlock) {
                input=dst.isOf(Blocks.REDSTONE_WALL_TORCH) ? dst.get(Properties.HORIZONTAL_FACING)==d : d==Direction.UP;
            } else if (wire(dst)) {
                if (wire(src)) {
                    if (!arm(src,d) || !arm(dst,back)) return;
                    if (live && (src.get(Properties.POWER)<=1 || src.get(Properties.POWER)!=dst.get(Properties.POWER)+1)) return;
                    work.push(new Step(q,p,dir,Mode.DIRECT,false));
                    return;
                }
                input=true;
            }
            boolean solid=!quasi && conductor(w,b,dst);
            if (mode==Mode.NO_DUST && (reverse?wire(src):wire(dst))) return;
            // Direct output, power relayed by a cube and power *into* a cube are distinct.
            // Relayed power cannot charge a second conductor in series.
            if (solid && !fromRelay && output(w,a,src,back,true,live)) {
                work.push(new Step(q,p,dir,reverse?Mode.DIRECT:wire(src)?Mode.NO_DUST:Mode.RELAY,false));
                return;
            }
            if (!input || needRelay) return;
            if (fromRelay) {
                work.push(new Step(q,p,dir,Mode.DIRECT,false));
                return;
            }
            if (output(w,a,src,back,false,live)) {
                work.push(new Step(q,p,dir,Mode.DIRECT,false));
                return;
            }
            if ((reverse || p.equals(root)) && conductor(w,a,src) && charged(w,a,wire(dst)))
                work.push(new Step(q,p,dir,reverse?(wire(dst)?Mode.NO_DUST:Mode.RELAY):Mode.DIRECT,false));
        }
    }

    private Scan scan;
    private Graph topology;
    private Graph current=new Graph(), powered;
    private ClientWorld world;
    private int maxNodes;
    private boolean observe;
    private void show(Graph graph) {
        current=graph;
        levels=graph.levels;
    }
    public void onDisable() {
        show(new Graph());
        local.clear();
        root=null;
        world=null;
        scan=null;
        powered=null;
        topology=null;
        stamps=Map.of();
        PathTrace.stop();
    }
    public void tick() {
        var hit=VisualDisplay.trackedTarget();
        var client=MinecraftClient.getInstance();
        if (hit==null || client.world==null || !client.world.isChunkLoaded(hit)) { onDisable();return; }
        boolean nextReverse=direction.get().equals("reverse");
        boolean nextObserve=order.get() && client.getServer()!=null;
        if (client.world!=world || !hit.equals(root) || nextReverse!=reverse || maxNodes!=budget.get()
                || active.get()!=live || observe!=nextObserve) {
            onDisable();
            world=client.world;
            root=hit.toImmutable();
            reverse=nextReverse;
            observe=nextObserve;
            live=active.get();
            maxNodes=budget.get();
            highlight=live && observe;
        }
        local.tick();
        long deadline=System.nanoTime()+3_000_000L;
        if (scan==null) scan=new Scan(live && !highlight);
        // Keep a stable previous result while the next scan runs. The very first scan grows visibly.
        if (current.levels.isEmpty()) show(scan.graph);
        boolean complete=scan.advance(world,deadline);
        if (complete && highlight && !scan.live) {
            topology=scan.graph;
            scan=new Scan(true);
            // Retain structural topology during falling edges.
            complete=scan.advance(world,deadline);
        }
        if (complete) {
            if (highlight) powered=scan.graph;
            show(highlight?topology:scan.graph);
            if (observe) PathTrace.start(world,root,reverse,levels.keySet());
            scan=null;
        }
        if (observe) stamps=PathTrace.snapshot(world.getTime(),lifetime.get());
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
        boolean limited=current.limited || (current==topology && powered==null) || (scan!=null && current==scan.graph);
        boolean shading=highlight && powered!=null;
        boolean cull=levels.size()>512;
        int drawn=0;
        if (arrows.get()) for (var link:current.links) {
            if (cull && !ctx.frustum().isVisible(new Box(link.dest).expand(1))) continue;
            if (++drawn>4096) break;
            p.arrow(link.dest,link.side.getOpposite(),shading && !powered.links.contains(link)?0x8596a6:line);
        }
        drawn=0;
        for (var e:levels.entrySet()) {
            var pos=e.getKey();
            if (cull && !pos.equals(root) && !ctx.frustum().isVisible(new Box(pos).expand(1))) continue;
            if (++drawn>4096) break;
            boolean cycle=loops.get() && current.feedback.contains(pos);
            int color=cycle?0xff6388:pos.equals(root)?0xffda75:shading && !powered.levels.containsKey(pos)?0x8596a6:current.splits.contains(pos)?0x73ff93:line;
            p.box(pos,color);
            String text=values.get()?(e.getValue()<0?"?":""+e.getValue()):"";
            if (VisualDisplay.summarizes(pos) && Visuals.hasOutput(ctx.world(),pos,e.getValue())) text="";
            if (cycle) text+=" "+CircuitViews.tr("loop");
            if (pos.equals(root) && !(VisualDisplay.smartTarget(pos) && current.links.isEmpty() && !limited && !cycle && text.isEmpty())) text="~"+CircuitViews.tr(reverse?"reverse":"forward")+(text.isBlank()?"":" "+text)+(limited?" ...":"");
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
