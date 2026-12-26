package tw.yuyue.modularcircuit.visual;

import java.util.*;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.registry.RegistryKey;
import net.minecraft.util.math.*;
import net.minecraft.world.World;
import net.minecraft.world.block.NeighborUpdater;
import net.minecraft.world.tick.ChunkTickScheduler;
import tw.yuyue.modularcircuit.api.*;
import static tw.yuyue.modularcircuit.api.Setting.*;
import static tw.yuyue.modularcircuit.visual.VisualDisplay.trackedTarget;

public final class CircuitViews {
    private CircuitViews() {}
    public static void register(FeatureRegistrar r) {
        var priority=new Priority();
        var path=new SignalPath(new LocalOrder(priority));
        r.register(path);
        r.register(new SelectiveRendering(path));
        r.register(priority);
        r.register(new BlockHighlight(path));
        new Markers().register(r);
    }
    static String tr(String key) { return I18n.translate("mc.ui.circuit_"+key); }
    private static final int GOLD=0xffda75, CYAN=0x67efdf;

    // Only the integrated server can report actual neighbor callbacks. Publish a bounded snapshot
    // for the watched source, never a live World or a mutable BlockPos across threads.
    private static volatile Watch watch;
    private static final class Watch {
        final RegistryKey<World> dimension;
        final BlockPos origin;
        final boolean trace;
        long time=Long.MIN_VALUE, changedAt=Long.MIN_VALUE;
        final List<Direction> events=new ArrayList<>(32);
        final List<BlockPos> changes=new ArrayList<>(128);
        boolean overflow, truncated;
        Snapshot cached;
        Watch(ClientWorld w, BlockPos pos, boolean trace) {
            dimension=w.getRegistryKey(); origin=pos.toImmutable(); this.trace=trace;
        }
        synchronized void add(long tick, Direction d) {
            if (time!=tick) { time=tick; events.clear(); overflow=false; }
            if (events.size()<32) events.add(d);
            else if (!overflow) overflow=true;
            else return;
            cached=null;
        }
        synchronized void record(long tick,BlockPos pos) {
            if (tick!=changedAt) { changedAt=tick; changes.clear(); truncated=false; }
            if (changes.size()<128) changes.add(pos.toImmutable());
            else if (!truncated) truncated=true;
            else return;
            cached=null;
        }
        synchronized Snapshot snapshot() {
            if (cached==null) cached=new Snapshot(time,List.copyOf(events),overflow,
                    changedAt,List.copyOf(changes),truncated);
            return cached;
        }
    }
    private record Snapshot(long time,List<Direction> events,boolean overflow,
                            long changedAt,List<BlockPos> changes,boolean truncated) {}
    public static void write(World world,BlockPos pos,BlockState state) {
        PathTrace.event(world,pos,true);
        var current=watch;
        if (current==null || !current.trace || world.isClient || world.getRegistryKey()!=current.dimension
                || !(state.isOf(Blocks.REDSTONE_WIRE) || state.getBlock() instanceof AbstractRailBlock)
                || current.origin.getSquaredDistance(pos)>64) return;
        current.record(world.getTime(),pos);
    }
    public static void observe(World world, BlockPos from, BlockPos pos) {
        PathTrace.event(world,pos,false);
        var current=watch;
        if (current==null || !current.origin.equals(from) || current.dimension!=world.getRegistryKey()) return;
        if (pos.getManhattanDistance(from)==1)
            current.add(world.getTime(), Direction.fromVector(pos.getX()-from.getX(),pos.getY()-from.getY(),pos.getZ()-from.getZ()));
    }

    static final class LocalOrder {
        final Setting<Boolean> local=bool("local",true), xray=bool("local_xray",true);
        final Setting<Integer> opacity=integer("local_opacity",95,10,100),
                background=integer("local_background",47,0,100);
        final Setting<Boolean> measured=bool("measured",true), arrows=bool("local_arrows",true);
        final Setting<Integer> lifetime=integer("local_lifetime",60,5,400);
        final Setting<Boolean> micro=bool("micro",true), reference=bool("reference",false);
        final Priority priority;
        LocalOrder(Priority priority) { this.priority=priority; }
        List<Setting<?>> options() {
            return List.of(local,measured,micro,reference,arrows,lifetime,opacity,xray,background);
        }
        void clear() { watch=null; }
        void tick() {
            var client=MinecraftClient.getInstance();
            var pos=trackedTarget();
            if (!local.get() || pos==null || !measured.get() || client.getServer()==null) watch=null;
            else if (watch==null || watch.trace!=micro.get() || !watch.origin.equals(pos) || watch.dimension!=client.world.getRegistryKey())
                watch=new Watch(client.world,pos,micro.get());
        }
        void render(WorldRenderContext ctx,BlockPos pos,Set<BlockPos> path) {
            if (!local.get() || pos==null || watch==null && !reference.get()) return;
            try (var p=new Painter(ctx,OverlayStyle.xray(xray.get()),OverlayStyle.opacity(opacity.get()),OverlayStyle.background(background.get()))) {
                p.layer="order";
                draw(ctx,p,pos,path);
            }
        }
        private void draw(WorldRenderContext ctx,Painter p,BlockPos pos,Set<BlockPos> path) {
            var w=watch;
            var world=ctx.world();
            var state=world.getBlockState(pos);
            var sample=w!=null && w.origin.equals(pos) && world.getRegistryKey()==w.dimension ? w.snapshot():null;
            long now=world.getTime();
            boolean actual=sample!=null && !sample.events.isEmpty() && now-sample.time<=lifetime.get();
            boolean writes=sample!=null && !sample.changes.isEmpty() && now-sample.changedAt<=lifetime.get();
            double top=Visuals.top(world,pos,state);
            int row=Math.max(Visuals.targetRows(state)+(priority.enabled?2:0),(int)Math.ceil((1.30-top)/.194));
            // Generic six-way notifications are a reference only. Dust fans out
            // via a set of positions, and rails can issue additional calls.
            if (actual || reference.get()) {
                var events=actual?sample.events:Arrays.asList(NeighborUpdater.UPDATE_ORDER);
                int color=actual?CYAN:GOLD;
                var groups=new EnumMap<Direction,StringJoiner>(Direction.class);
                for (int i=0;i<events.size();i++) groups.computeIfAbsent(events.get(i),d->new StringJoiner(",")).add(""+(i+1));
                String heading=actual?tr("observed")+" "+sample.time+(sample.overflow?" (32+)":""):tr("model");
                p.label(pos,top,row++,heading,color,true);
                for (var entry:groups.entrySet()) {
                    var d=entry.getKey();
                    var neighbor=pos.offset(d);
                    if (arrows.get()) p.arrow(neighbor,d.getOpposite(),color);
                    p.label(neighbor,.65,0,(actual?"#":"~")+shorten(entry.getValue()),color,true);
                }

            }
            if (writes) {
                int color=0xaffa76;
                p.label(pos,top,row++,tr("writes")+" "+sample.changedAt+(sample.truncated?" (128+)":""),color,true);
                var numbers=new LinkedHashMap<BlockPos,StringJoiner>();
                for (int i=0;i<sample.changes.size();i++)
                    numbers.computeIfAbsent(sample.changes.get(i),k->new StringJoiner(",")).add(""+(i+1));
                for (var entry:numbers.entrySet()) {
                    var b=entry.getKey();
                    if (!world.isChunkLoaded(b)) continue;
                    var s=world.getBlockState(b);
                    if (!(s.isOf(Blocks.REDSTONE_WIRE) || s.getBlock() instanceof AbstractRailBlock)) continue;
                    int line=b.equals(pos)?row:Visuals.targetRows(s);
                    double y=Visuals.top(world,b,s);
                    if (!b.equals(pos) && path.contains(b)) line=Math.max(line+1,(int)Math.ceil((1.30-y)/.194));
                    else if (!b.equals(pos) && pos.getManhattanDistance(b)==1 && Math.abs(y+line*.194-.65)<.18) line++;
                    p.label(b,y,line,"M"+shorten(entry.getValue()),color,true);
                }
            }
        }
        private String shorten(StringJoiner text) {
            return text.length()>16?text.toString().substring(0,14)+"...":text.toString();
        }
    }

    private record Queued(BlockPos pos, Block block, long due, int priority) {}
    private static final class Priority extends Visuals.Overlay {
        final Setting<Boolean> queue=bool("queue",true), reason=bool("reason",true);
        private Queued pending;
        private boolean busy, enabled;
        private int generation;
        Priority() { options.addAll(List.of(queue,reason,opacity,xray,background)); }
        public String id() { return "tick_priority"; }
        public void onEnable() { enabled=true; }
        public void onDisable() { enabled=false; generation++; busy=false; pending=null; }
        public void tick() {
            var client=MinecraftClient.getInstance();
            var hit=trackedTarget();
            var pos=hit==null?null:hit.toImmutable();
            var server=client.getServer();
            if (!queue.get() || server==null || pos==null) { pending=null; return; }
            if (busy || !client.world.isChunkLoaded(pos)) return;
            busy=true;
            var key=client.world.getRegistryKey();
            int token=generation;
            server.execute(()->{
                var world=server.getWorld(key);
                Queued next=null;
                if (world!=null && world.isChunkLoaded(pos) &&
                        world.getWorldChunk(pos).getBlockTickScheduler() instanceof ChunkTickScheduler<Block> scheduler) {
                    var found=scheduler.getQueueAsStream().limit(4096).filter(t->pos.equals(t.pos()))
                            .min(Comparator.comparingLong(t->t.triggerTick()));
                    if (found.isPresent()) {
                        var t=found.get();
                        next=new Queued(pos,t.type(),t.triggerTick(),t.priority().getIndex());
                    }
                }
                var snapshot=next;
                client.execute(()->{ if (token==generation) {pending=snapshot;busy=false;} });
            });
        }
        void draw(WorldRenderContext ctx,Painter p) {
            var pos=trackedTarget();
            if (pos==null) return;
            var world=ctx.world();
            var state=world.getBlockState(pos);
            var b=state.getBlock();
            int pr=0;
            String trigger;
            if (b instanceof AbstractRedstoneGateBlock gate) {
                boolean cross=gate.isTargetNotAligned(world,pos,state);
                if (b instanceof ComparatorBlock) {
                    pr=cross?-1:0;
                    trigger=cross?"cross":"compare";
                } else {
                    boolean powered=state.get(RepeaterBlock.POWERED);
                    pr=cross?-3:powered?-2:-1;
                    trigger=state.get(RepeaterBlock.LOCKED)?"locked":cross?"cross":powered?"fall":"rise";
                }
            } else if (b instanceof ObserverBlock) trigger="observe";
            else if (b instanceof RedstoneTorchBlock) trigger="torch";
            else if (b instanceof RedstoneLampBlock) trigger="lamp";
            else if (b instanceof DispenserBlock) trigger="pulse";
            else if (b instanceof ButtonBlock || b instanceof AbstractPressurePlateBlock) trigger="reset";
            else if (b instanceof PistonBlock) trigger="event";
            else if (b instanceof DetectorRailBlock) trigger="railcheck";
            else if (b instanceof RedstoneWireBlock || b instanceof AbstractRailBlock) trigger="instant";
            else trigger="unknown";
            var t=pending;
            boolean seen=queue.get() && t!=null && pos.equals(t.pos) && t.block==b && t.due>=world.getTime();
            if (!seen && trigger.equals("unknown")) return;
            double top=Visuals.top(world,pos,state);
            int row=Visuals.targetRows(state);
            if (seen) p.label(pos,top,trigger.equals("unknown")?row:row+1,tr("queued")+" P"+t.priority+" +"+(t.due-world.getTime())+" GT",CYAN,true);
            if (trigger.equals("unknown") || seen && VisualDisplay.smartTarget(pos)) return;
            boolean special=trigger.equals("event") || trigger.equals("instant") || trigger.equals("locked");
            p.label(pos,top,row,(special?"~":"~P"+pr)+(special || reason.get()?" "+tr(trigger):""),GOLD,true);
        }
    }
}
