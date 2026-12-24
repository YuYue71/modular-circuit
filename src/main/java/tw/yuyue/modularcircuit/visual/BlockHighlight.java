package tw.yuyue.modularcircuit.visual;

import java.util.*;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.*;
import net.minecraft.block.enums.ChestType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.registry.Registries;
import net.minecraft.state.property.Properties;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.*;
import net.minecraft.world.chunk.ChunkSection;
import tw.yuyue.modularcircuit.api.HudRenderer;
import tw.yuyue.modularcircuit.api.Setting;
import static tw.yuyue.modularcircuit.api.Setting.*;

final class BlockHighlight extends Visuals.Overlay implements HudRenderer {
    // Positions inspected per tick. Sections without a matching state skip their 4096 blocks.
    private static final int BUDGET=32768, SECTION_COST=16;
    private final Setting<String> preset=choice("preset","circuit","circuit","storage","path","custom");
    private final Setting<String> blocks=string("blocks","repeater,comparator",4096);
    private final Setting<String> facing=choice("facing","any","any","north","south","east","west","up","down");
    private final Setting<Integer> strength=integer("strength",-1,-1,15), delay=integer("delay",0,0,4);
    private final Setting<String> lock=choice("lock","any","any","locked","unlocked");
    private final Setting<Boolean> include=bool("include_path",false), exposed=bool("exposed",false),
            counts=bool("counts",false);
    private final Setting<Integer> radius=integer("radius",128,1,255), limit=integer("limit",2048,64,8192);
    private final SignalPath path;
    private record Filter(String preset,String blocks,String facing,int strength,int delay,String lock,
                          boolean include,boolean exposed,int radius,int limit) {}
    private record Hit(BlockPos pos,Box box,int color) {}
    private Filter filter;
    private Set<Block> types=Set.of();
    private ClientWorld world;
    private BlockPos origin;
    private long[] queue;
    private Set<Long> routeSections=Set.of();
    private ChunkSection section;
    private int cursor,index,baseX,baseY,baseZ;
    private final BlockPos.Mutable probe=new BlockPos.Mutable();
    private final Set<BlockPos> paired=new HashSet<>();
    private List<Hit> current=List.of(),building=new ArrayList<>();
    private int total,found;

    BlockHighlight(SignalPath path) {
        this.path=path;
        options.addAll(List.of(preset,blocks,include,facing,strength,delay,lock,exposed,radius,limit,counts,opacity,xray));
    }
    public String id() { return "block_highlight"; }
    public void onDisable() {
        world=null;filter=null;types=Set.of();
        clear();
    }
    private void clear() {
        restart();total=0;current=List.of();
    }
    // Drops the scan in progress. The last complete result stays visible until the next one is published.
    private void restart() {
        origin=null;queue=null;section=null;found=0;
        paired.clear();building=new ArrayList<>();
    }
    private boolean route() { return filter.include || filter.preset.equals("path"); }
    // Sections touching the sphere, nearest first, so the box limit keeps the closest matches.
    private void plan(BlockPos center) {
        origin=center.toImmutable();
        int r=filter.radius, cx=origin.getX()>>4, cy=origin.getY()>>4, cz=origin.getZ()>>4, span=(r>>4)+1;
        int bottom=Math.max(world.getBottomSectionCoord(),cy-span), top=Math.min(world.getTopSectionCoord()-1,cy+span);
        var list=new ArrayList<long[]>();
        for(int x=cx-span;x<=cx+span;x++) for(int z=cz-span;z<=cz+span;z++) for(int y=bottom;y<=top;y++) {
            long d=gap(origin.getX(),x)+gap(origin.getY(),y)+gap(origin.getZ(),z);
            if(d<=(long)r*r) list.add(new long[]{d,ChunkSectionPos.asLong(x,y,z)});
        }
        list.sort(Comparator.comparingLong(a->a[0]));
        queue=new long[list.size()];
        for(int i=0;i<queue.length;i++) queue[i]=list.get(i)[1];
        cursor=0;section=null;
        if(route()) {
            var keys=new HashSet<Long>();
            for(var pos:path.positions()) keys.add(ChunkSectionPos.toLong(pos));
            routeSections=keys;
        } else routeSections=Set.of();
    }
    private static long gap(int value,int sectionCoord) {
        int low=sectionCoord<<4, d=value<low?low-value:value>low+15?value-low-15:0;
        return (long)d*d;
    }
    private ChunkSection load(long key) {
        var chunk=world.getChunkManager().getWorldChunk(ChunkSectionPos.unpackX(key),ChunkSectionPos.unpackZ(key));
        if(chunk==null) return null;
        var part=chunk.getSection(world.sectionCoordToIndex(ChunkSectionPos.unpackY(key)));
        if(part.isEmpty()) return null;
        boolean wanted=!types.isEmpty() && part.hasAny(s->types.contains(s.getBlock()));
        return wanted || routeSections.contains(key)?part:null;
    }
    private static Set<Block> select(Filter f) {
        if(f.preset.equals("path")) return Set.of();
        Set<Block> result=new HashSet<>();
        if(f.preset.equals("custom")) {
            for(var word:f.blocks.strip().split("[,\\s]+")) {
                var id=Identifier.tryParse(word);
                if(id==null || !Registries.BLOCK.containsId(id) || Registries.BLOCK.get(id).getDefaultState().isAir())
                    return Set.of();
                result.add(Registries.BLOCK.get(id));
            }
        } else for(var b:Registries.BLOCK)
            if(f.preset.equals("storage")?storage(b):SelectiveRendering.matches("circuit",b)) result.add(b);
        return Set.copyOf(result);
    }
    private static boolean storage(Block b) {
        return b instanceof ChestBlock || b instanceof EnderChestBlock || b instanceof BarrelBlock
                || b instanceof HopperBlock || b instanceof ShulkerBoxBlock || b instanceof DispenserBlock
                || b instanceof AbstractFurnaceBlock || b instanceof BrewingStandBlock || b==Blocks.CRAFTER;
    }
    private static boolean locked(BlockState state) {
        return state.contains(Properties.LOCKED)?state.get(Properties.LOCKED):
                state.isOf(Blocks.HOPPER) && !state.get(HopperBlock.ENABLED);
    }
    private boolean matches(BlockPos pos,BlockState state) {
        if(!filter.facing.equals("any")) {
            Direction dir=state.contains(Properties.FACING)?state.get(Properties.FACING):
                    state.contains(Properties.HORIZONTAL_FACING)?state.get(Properties.HORIZONTAL_FACING):
                    state.contains(Properties.HOPPER_FACING)?state.get(Properties.HOPPER_FACING):null;
            if(dir==null || !dir.asString().equals(filter.facing)) return false;
        }
        if(filter.delay!=0 && (!state.contains(Properties.DELAY) || state.get(Properties.DELAY)!=filter.delay)) return false;
        if(!filter.lock.equals("any") && ((!state.contains(Properties.LOCKED) && !state.isOf(Blocks.HOPPER))
                || locked(state)!=filter.lock.equals("locked"))) return false;
        return (!filter.exposed || SelectiveRendering.exposed(world,pos))
                && (filter.strength<0 || Readings.signal(world,pos,state)==filter.strength);
    }

    private void inspect(BlockPos.Mutable probe,BlockState state) {
        if(state.isAir() || probe.getSquaredDistance(origin)>(double)filter.radius*filter.radius) return;
        var block=state.getBlock();
        boolean route=route() && path.contains(probe);
        if(!route && !types.contains(block)) return;
        var pos=probe.toImmutable();
        if(!matches(pos,state)) return;
        Box box=null;
        if(block instanceof ChestBlock && state.get(ChestBlock.CHEST_TYPE)!=ChestType.SINGLE) {
            if(paired.remove(pos)) return;
            // A matched half represents one storage unit, even at the edge of the scan.
            var mate=pos.offset(ChestBlock.getFacing(state));
            if(world.isChunkLoaded(mate)) {
                var other=world.getBlockState(mate);
                if(other.isOf(block) && other.get(ChestBlock.CHEST_TYPE)!=ChestType.SINGLE
                        && mate.offset(ChestBlock.getFacing(other)).equals(pos)) {
                    paired.add(mate);
                    box=new Box(pos).union(new Box(mate));
                }
            }
        }
        if(++found>filter.limit) return;
        int color=route?0x50e4ff:locked(state)?0xd1a0ff:storage(block)?0xffbf59:
                block instanceof AbstractRedstoneGateBlock?0x7de99d:0xff7070;
        building.add(new Hit(pos.toImmutable(),(box==null?new Box(pos):box).expand(.004),color));
    }
    public void tick() {
        var client=MinecraftClient.getInstance();
        if(client.world==null || client.player==null) { onDisable();return; }
        var next=new Filter(preset.get(),blocks.get(),facing.get(),strength.get(),delay.get(),
                lock.get(),include.get(),exposed.get(),radius.get(),limit.get());
        if(world!=client.world || !next.equals(filter)) {
            clear();world=client.world;filter=next;types=select(next);
        }
        var center=client.player.getBlockPos();
        int moved=Math.min(filter.radius,16);
        if(origin!=null && origin.getSquaredDistance(center)>moved*moved) restart();
        if(queue==null) plan(center);
        // Publish only complete scans. Chunks unloaded mid-scan are skipped when their section is reached.
        int work=0;
        while(work<BUDGET && cursor<queue.length) {
            if(section==null) {
                long key=queue[cursor];
                section=load(key);work+=SECTION_COST;
                if(section==null) { cursor++;continue; }
                baseX=ChunkSectionPos.unpackX(key)<<4;baseY=ChunkSectionPos.unpackY(key)<<4;baseZ=ChunkSectionPos.unpackZ(key)<<4;
                index=0;
            }
            for(;index<4096 && work<BUDGET;index++,work++) {
                int x=index&15, z=index>>4&15, y=index>>8;
                inspect(probe.set(baseX+x,baseY+y,baseZ+z),section.getBlockState(x,y,z));
            }
            if(index>=4096) { section=null;cursor++; }
        }
        if(cursor>=queue.length) {
            current=building;total=found;
            restart();
        }
    }
    void draw(WorldRenderContext ctx,Painter p) {
        if(world!=ctx.world()) return;
        for(var hit:current) {
            if(!world.isChunkLoaded(hit.pos) || !ctx.frustum().isVisible(hit.box)) continue;
            p.entityBox(hit.box,hit.color);
        }
    }
    public void renderHud(DrawContext ctx,float delta) {
        var client=MinecraftClient.getInstance();
        if(!counts.get() || client.options.hudHidden || world==null || world!=client.world) return;
        var label=filter.preset.equals("custom") && types.isEmpty()?Text.translatable("mc.ui.highlight_invalid"):
                Text.translatable("mc.ui.highlight_count",current.size(),total);
        ctx.drawTextWithShadow(client.textRenderer,label,6,18,0xffdf8c);
    }
}
