package tw.yuyue.modularcircuit.visual;

import java.util.*;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.*;
import net.minecraft.block.enums.RailShape;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.*;
import tw.yuyue.modularcircuit.api.Setting;
import static tw.yuyue.modularcircuit.api.Setting.*;

/**
 * Signal path tracer: what powers the aimed component (reverse) or what it powers (forward).
 * Directed topology, not an event simulator. Stop solid-to-solid propagation.
 * Depends on: Readings and SignalAnalysis (client-side power estimates), VisualDisplay (tracked target),
 * PathTrace and CircuitViews.LocalOrder (singleplayer update order), Painter through Visuals.Overlay.
 */
final class SignalPath extends Visuals.Overlay {
    private final Setting<String> direction=choice("direction","reverse","forward","reverse");
    private final Setting<Integer> budget=integer("budget",65535,8,1_000_000).advanced();
    private final Setting<Boolean> active=bool("live",true), values=bool("values",true),
            arrows=bool("arrows",true), loops=bool("loops",true);
    // On keeps the behaviour from before this option: the path continues through observers.
    private final Setting<Boolean> observers=bool("observers",true);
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
        options.addAll(List.of(direction,order,lifetime,active,observers,budget,values,arrows,loops,opacity,xray,background));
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
    // A charged plain cube keeps its block state. ObserverBlock.getStateForNeighborUpdate only
    // reacts to state changes, so power reaching such a cube never triggers an observer watching it.
    private static boolean plain(ClientWorld w,BlockPos p,BlockState s) {
        return conductor(w,p,s) && !mechanism(s);
    }

    /**
     * PoweredRailBlock.isPoweredByOtherRails as a pure rule over shapes and offsets, used by both
     * search directions. Only rails of the same block chain, so powered and activator rails never mix;
     * both have straight shapes only. Matching heights is not required: a rail also takes power from a
     * same-axis rail one block lower, whatever its slope.
     */
    static final class Rails {
        /** Rail hops from the rail receiving redstone power; the 9th rail stays unpowered. */
        static final int REACH=8;
        private Rails() {}

        // 1 for the X axis, 2 for the Z axis, 0 for curves.
        private static int axis(RailShape shape) {
            return switch (shape) {
                case EAST_WEST, ASCENDING_EAST, ASCENDING_WEST -> 1;
                case NORTH_SOUTH, ASCENDING_NORTH, ASCENDING_SOUTH -> 2;
                default -> 0;
            };
        }

        /** Whether the horizontal unit offset (dx,dz) runs along the rail's axis. */
        static boolean along(RailShape shape,int dx,int dz) {
            int axis=axis(shape);
            return axis!=0 && Math.abs(dx)+Math.abs(dz)==1 && (dx!=0)==(axis==1);
        }

        /**
         * Heights a rail checks one block toward (dx,dz) for a rail that powers it, as bits:
         * 1 one block lower, 2 level, 4 one block higher. The raised end of a slope checks one higher
         * only; a flat rail and the lower end of a slope check level and one lower. 0 off the axis.
         */
        static int looks(RailShape shape,int dx,int dz) {
            if (!along(shape,dx,dz)) return 0;
            boolean raised=switch (shape) {
                case ASCENDING_EAST -> dx>0;
                case ASCENDING_WEST -> dx<0;
                case ASCENDING_SOUTH -> dz>0;
                case ASCENDING_NORTH -> dz<0;
                default -> false;
            };
            return raised?4:3;
        }

        /**
         * Whether a powered rail shaped from can power a rail of the same block shaped to at (dx,dy,dz)
         * from it. The receiver looks back toward the source; the source only needs the same axis.
         * Not symmetric: a rail one block lower beside a flat rail powers it, but takes power back
         * only when its slope rises toward that rail.
         */
        static boolean feeds(RailShape from,RailShape to,int dx,int dy,int dz) {
            return dy>=-1 && dy<=1 && axis(from)!=0 && axis(from)==axis(to)
                    && (looks(to,-dx,-dz)&(1<<(1-dy)))!=0;
        }
    }

    /**
     * Whether a branch is a potential pulse after one more step: it already was, or live rules apply and the observer
     * it passes is not powered right now. Without live rules every link is structural, so nothing is a "pulse".
     */
    static boolean pulses(boolean live,boolean pulse,boolean idleObserver) {
        return pulse || live && idleObserver;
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
    // rails counts powered-rail hops in the current rail chain, which keeps travelling toward side.
    // 0 means the rail was reached from a non-rail block or is the root.
    // pulse: the branch passed an observer that was not powered, so only non-live rules apply from here on.
    private record Step(BlockPos pos,BlockPos previous,Direction side,Mode mode,boolean leave,int rails,boolean pulse) {
        Step(BlockPos pos,BlockPos previous,Direction side,Mode mode,boolean leave) { this(pos,previous,side,mode,leave,0,false); }
        Step(BlockPos pos,BlockPos previous,Direction side,Mode mode,boolean leave,boolean pulse) { this(pos,previous,side,mode,leave,0,pulse); }
    }
    private static final class Graph {
        final Map<BlockPos,Integer> levels=new LinkedHashMap<>();
        final Set<Link> links=new LinkedHashSet<>();
        final Set<BlockPos> changes=new HashSet<>(), feedback=new HashSet<>(), splits=new HashSet<>();
        /** Links reached only as potential observer pulses, and the nodes reached by a pulse but never by a live step. */
        final Set<Link> pulses=new HashSet<>();
        final Set<BlockPos> pulseOnly=new HashSet<>(), liveReached=new HashSet<>();
        boolean limited;
    }
    private final class Scan {
        final Graph graph=new Graph();
        final boolean live;
        final Deque<Step> work=new ArrayDeque<>();
        final Map<BlockPos,Integer> seen=new HashMap<>(), hops=new HashMap<>();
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
                    var link=reverse ? new Link(p,prev,step.side.getOpposite()) : new Link(prev,p,step.side);
                    graph.links.add(link);
                    if (step.pulse) graph.pulses.add(link); else graph.pulses.remove(link);
                    if (!Objects.equals(graph.levels.get(prev),graph.levels.get(p))) graph.changes.add(p);
                    if (stack.contains(p)) { graph.feedback.add(p); graph.feedback.add(prev); }
                }
                if (step.pulse) { if (!graph.liveReached.contains(p)) graph.pulseOnly.add(p); }
                else { graph.liveReached.add(p); graph.pulseOnly.remove(p); }
                // Pulse arrivals are expanded separately: they follow the wider non-live rules.
                boolean lv=live && !step.pulse;
                int bit=1<<(step.mode.ordinal()+(step.pulse?4:0)), mask=seen.getOrDefault(p,0);
                boolean fresh=(mask&bit)==0 && step.mode!=Mode.END;
                // A rail chain can reach an expanded rail again with fewer hops or from the other end.
                boolean chain=step.mode==Mode.DIRECT && state.getBlock() instanceof PoweredRailBlock && reach(p,step);
                if (!fresh && !chain) continue;
                if (fresh) seen.put(p,mask|bit);
                if (stack.add(p)) work.push(new Step(p,null,null,step.mode,true));
                int before=work.size();
                if (chain) rails(w,p,state,step,lv);
                if (fresh) for (Direction dir:DIRS) {
                    var q=p.offset(dir);
                    if (!w.isChunkLoaded(q)) continue;
                    var other=w.getBlockState(q);
                    if (!q.equals(step.previous)) {
                        connect(w,p,q,dir,step.mode,false,step.pulse);
                        if (wire(state) && arm(state,dir) && !wire(other)) {
                            var slope=other.isSolidBlock(w,q)?q.up():q.down();
                            if (!slope.equals(step.previous) && wire(w.getBlockState(slope))
                                    && (slope.getY()<p.getY() || !w.getBlockState(p.up()).isSolidBlock(w,p.up())))
                                connect(w,p,slope,dir,step.mode,false,step.pulse);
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
                                    && !other.hasComparatorOutput() && (!lv || Readings.analog(w,src,source)>0))
                                work.push(new Step(far,p,dir,reverse?Mode.END:Mode.DIRECT,false,step.pulse));
                        }
                    }
                    if (dir!=(reverse?Direction.DOWN:Direction.UP) && (!reverse || qc(state))) {
                        var diagonal=reverse?q.up():q.down();
                        if (!diagonal.equals(p) && !diagonal.equals(step.previous)
                                && (reverse || qc(w.getBlockState(diagonal))))
                            connect(w,p,diagonal,dir,step.mode,true,step.pulse);
                    }
                }
                if (work.size()-before>1) graph.splits.add(p);
                if (System.nanoTime()>=deadline) break;
            }
            return work.isEmpty();
        }

        // Records the best rail-chain arrival at p and tells whether this one improves it. Low nibble:
        // fewest hops travelling toward the positive axis end, high nibble: toward the negative end.
        // An arrival without rail hops stores 0 in both, since it expands both ends; 15 = not reached.
        private boolean reach(BlockPos p,Step step) {
            int packed=hops.getOrDefault(p,0xff);
            if (step.rails==0) {
                if (packed==0) return false;
                hops.put(p,0);
                return true;
            }
            int shift=step.side.getDirection()==Direction.AxisDirection.POSITIVE?0:4;
            if (((packed>>shift)&15)<=step.rails) return false;
            hops.put(p,(packed&~(15<<shift))|(step.rails<<shift));
            return true;
        }

        // Rail-to-rail power from PoweredRailBlock.isPoweredByOtherRails: reverse walks from the
        // receiver to the rails it checks, forward walks to the rails that check this one. The
        // recursion there keeps its direction and stops after Rails.REACH hops, so a chain does too.
        // Live mode needs both rails POWERED, as the checked rail must be.
        private void rails(ClientWorld w,BlockPos p,BlockState state,Step step,boolean lv) {
            if (step.rails>=Rails.REACH) return;
            var shape=state.get(PoweredRailBlock.SHAPE);
            for (Direction dir:Direction.Type.HORIZONTAL) {
                int dx=dir.getOffsetX(), dz=dir.getOffsetZ();
                if (step.rails>0 ? dir!=step.side : !Rails.along(shape,dx,dz)) continue;
                for (int dy=-1; dy<=1; dy++) {
                    var rail=p.offset(dir).up(dy);
                    if (!w.isChunkLoaded(rail)) continue;
                    var other=w.getBlockState(rail);
                    if (!other.isOf(state.getBlock())) continue;
                    var next=other.get(PoweredRailBlock.SHAPE);
                    if ((reverse ? Rails.feeds(next,shape,-dx,-dy,-dz) : Rails.feeds(shape,next,dx,dy,dz))
                            && (!lv || state.get(Properties.POWERED) && other.get(Properties.POWERED)))
                        work.push(new Step(rail,p,dir,Mode.DIRECT,false,step.rails+1,step.pulse));
                }
            }
        }

        private boolean charged(ClientWorld w,BlockPos p,boolean excludeWire,boolean lv) {
            for (Direction side:DIRS) {
                var source=p.offset(side);
                if (!w.isChunkLoaded(source)) continue;
                var state=w.getBlockState(source);
                if (!(excludeWire && wire(state)) && output(w,source,state,side,true,lv)) return true;
            }
            return false;
        }

        private void connect(ClientWorld w,BlockPos p,BlockPos q,Direction dir,Mode mode,boolean quasi,boolean pulse) {
            var a=reverse?q:p;
            var b=reverse?p:q;
            var src=w.getBlockState(a);
            var dst=w.getBlockState(b);
            if (src.isAir() || dst.isAir()) return;
            Direction d=reverse?dir.getOpposite():dir, back=d.getOpposite();
            // Observers carry pulses, not levels: an observer that is not powered right now still fires when its
            // watched block changes (ObserverBlock.scheduledTick powers it for 2 GT). Past one the branch is only
            // a potential pulse, so it follows the non-live rules (np) and its links are drawn as pulses.
            boolean np=pulses(live,pulse,chains && src.isOf(Blocks.OBSERVER) && src.get(ObserverBlock.FACING)==back
                    && !src.get(Properties.POWERED));
            boolean lv=live && !np;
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
                        if (!lv || Readings.analog(w,a,src)>0)
                            work.push(new Step(q,p,dir,reverse?Mode.END:Mode.DIRECT,false,np));
                        return;
                    }
                    input=true;
                } else {
                    if (!d.getAxis().isHorizontal() || d==facing || fromRelay) return;
                    if (dst.isOf(Blocks.REPEATER) && !gate(src)) return;
                    if (!wire(src) && !src.isOf(Blocks.REDSTONE_BLOCK) && !output(w,a,src,back,true,lv)) return;
                    if (wire(src) && lv && src.get(Properties.POWER)==0) return;
                    work.push(new Step(q,p,dir,Mode.DIRECT,false,np));
                    return;
                }
            } else if (dst.isOf(Blocks.OBSERVER) && dst.get(ObserverBlock.FACING)==back && !fromRelay && !needRelay
                    && chains && !plain(w,a,src)) {
                // Observer chains: a state change of the watched block src makes ObserverBlock schedule
                // a 2 GT pulse (getStateForNeighborUpdate, scheduledTick) out of its back (updateNeighbors).
                // Followed whatever POWERED says: the chain is a pulse path (see np above).
                work.push(new Step(q,p,dir,Mode.DIRECT,false,pulses(live,np,!dst.get(Properties.POWERED))));
                return;
            } else if (dst.getBlock() instanceof RedstoneTorchBlock) {
                input=dst.isOf(Blocks.REDSTONE_WALL_TORCH) ? dst.get(Properties.HORIZONTAL_FACING)==d : d==Direction.UP;
            } else if (wire(dst)) {
                if (wire(src)) {
                    if (!arm(src,d) || !arm(dst,back)) return;
                    if (lv && (src.get(Properties.POWER)<=1 || src.get(Properties.POWER)!=dst.get(Properties.POWER)+1)) return;
                    work.push(new Step(q,p,dir,Mode.DIRECT,false,np));
                    return;
                }
                input=true;
            }
            boolean solid=!quasi && conductor(w,b,dst);
            if (mode==Mode.NO_DUST && (reverse?wire(src):wire(dst))) return;
            // Direct output, power relayed by a cube and power *into* a cube are distinct.
            // Relayed power cannot charge a second conductor in series.
            if (solid && !fromRelay && output(w,a,src,back,true,lv)) {
                work.push(new Step(q,p,dir,reverse?Mode.DIRECT:wire(src)?Mode.NO_DUST:Mode.RELAY,false,np));
                return;
            }
            if (!input || needRelay) return;
            if (fromRelay) {
                work.push(new Step(q,p,dir,Mode.DIRECT,false,np));
                return;
            }
            if (output(w,a,src,back,false,lv)) {
                work.push(new Step(q,p,dir,Mode.DIRECT,false,np));
                return;
            }
            if ((reverse || p.equals(root)) && conductor(w,a,src) && charged(w,a,wire(dst),lv))
                work.push(new Step(q,p,dir,reverse?(wire(dst)?Mode.NO_DUST:Mode.RELAY):Mode.DIRECT,false,np));
        }
    }

    private Scan scan;
    private Graph topology;
    private Graph current=new Graph(), powered;
    private ClientWorld world;
    private int maxNodes;
    // observe: singleplayer update order is recorded. chains: scans follow observer chains.
    private boolean observe, chains;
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
                || active.get()!=live || observe!=nextObserve || observers.get()!=chains) {
            onDisable();
            world=client.world;
            root=hit.toImmutable();
            reverse=nextReverse;
            observe=nextObserve;
            chains=observers.get();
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
        // Potential observer pulses (paths past an observer that is not powered right now) get their own color.
        int pulse=0xffa24d;
        var marks=highlight && powered!=null?powered:current;
        boolean limited=current.limited || (current==topology && powered==null) || (scan!=null && current==scan.graph);
        boolean shading=highlight && powered!=null;
        boolean cull=levels.size()>512;
        int drawn=0;
        if (arrows.get()) for (var link:current.links) {
            if (cull && !ctx.frustum().isVisible(new Box(link.dest).expand(1))) continue;
            if (++drawn>4096) break;
            p.arrow(link.dest,link.side.getOpposite(),shading && !powered.links.contains(link)?0x8596a6:marks.pulses.contains(link)?pulse:line);
        }
        drawn=0;
        for (var e:levels.entrySet()) {
            var pos=e.getKey();
            if (cull && !pos.equals(root) && !ctx.frustum().isVisible(new Box(pos).expand(1))) continue;
            if (++drawn>4096) break;
            boolean cycle=loops.get() && current.feedback.contains(pos);
            int color=cycle?0xff6388:pos.equals(root)?0xffda75:shading && !powered.levels.containsKey(pos)?0x8596a6:current.splits.contains(pos)?0x73ff93:marks.pulseOnly.contains(pos)?pulse:line;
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
