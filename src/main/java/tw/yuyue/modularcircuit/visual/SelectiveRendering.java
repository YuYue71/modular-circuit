package tw.yuyue.modularcircuit.visual;

import java.util.*;
import net.minecraft.block.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.BlockView;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import tw.yuyue.modularcircuit.api.*;
import static tw.yuyue.modularcircuit.api.Setting.*;

/** Publish immutable rules to chunk mesh workers. Never substitute states in the world itself. */
public final class SelectiveRendering implements ToggleFeature, WorldRenderer {
    private final Setting<String> preset=choice("preset","circuit","circuit","analog","machines","logistics","ores","path","custom");
    private final Setting<String> mode=choice("mode","only","only","hide","ghost");
    private final Setting<Integer> alpha=integer("opacity",35,1,95).was("alpha");
    private final Setting<String> blocks=string("blocks","redstone_wire,repeater,comparator",4096);
    private final Setting<Integer> radius=integer("radius",32,1,32);
    private final Setting<String> area=choice("area","unlimited","near","fixed","box","unlimited");
    private final Setting<String> first=string("first","",64), last=string("last","",64);
    private final Setting<Boolean> surface=bool("surface",false);
    private static final Direction[] SIDES=Direction.values();
    private static final ThreadLocal<boolean[]> raw=ThreadLocal.withInitial(()->new boolean[1]);
    private final SignalPath path;
    private final GhostModels ghosts=new GhostModels();
    private ClientWorld world;
    private BlockPos activation,center;
    private Set<Block> selection=Set.of();
    private Config prior;
    private int refresh;
    private static volatile Rule current;
    private record Config(String preset,String mode,String blocks,int radius,String area,String first,String last,boolean surface) {}
    // Sentinel only: never traverse or expand its coordinates.
    private static final Bounds ALL=new Bounds(new BlockPos(Integer.MIN_VALUE,Integer.MIN_VALUE,Integer.MIN_VALUE),
            new BlockPos(Integer.MAX_VALUE,Integer.MAX_VALUE,Integer.MAX_VALUE));
    record Bounds(BlockPos min,BlockPos max) {
        boolean contains(int x,int y,int z) {
            return x>=min.getX() && x<=max.getX() && y>=min.getY() && y<=max.getY()
                    && z>=min.getZ() && z<=max.getZ();
        }
        // Compare the part of each section sampled by its mesh, including adjacent faces.
        private boolean sameCoverage(Bounds other,int x,int y,int z) {
            return Math.max(min.getX(),x-1)==Math.max(other.min.getX(),x-1)
                    && Math.min(max.getX(),x+16)==Math.min(other.max.getX(),x+16)
                    && Math.max(min.getY(),y-1)==Math.max(other.min.getY(),y-1)
                    && Math.min(max.getY(),y+16)==Math.min(other.max.getY(),y+16)
                    && Math.max(min.getZ(),z-1)==Math.max(other.min.getZ(),z-1)
                    && Math.min(max.getZ(),z+16)==Math.min(other.max.getZ(),z+16);
        }
        void collect(Set<BlockPos> sections,Bounds other) {
            if(this==ALL) throw new IllegalStateException("Cannot enumerate an unlimited region");
            for(int x=(min.getX()-1)>>4;x<=(max.getX()+1)>>4;x++)
                for(int z=(min.getZ()-1)>>4;z<=(max.getZ()+1)>>4;z++)
                    for(int y=(min.getY()-1)>>4;y<=(max.getY()+1)>>4;y++)
                        if(other==null || !sameCoverage(other,x<<4,y<<4,z<<4))
                            sections.add(new BlockPos(x,y,z));
        }
    }
    record Rule(Bounds bounds,Set<Block> types,Set<BlockPos> path,String mode,boolean surface) {
        boolean hidden(BlockView view,BlockState state,int x,int y,int z) {
            if(state.isAir() || !bounds.contains(x,y,z)) return false;
            boolean selected=path.isEmpty()?types.contains(state.getBlock()):path.contains(new BlockPos(x,y,z));
            if(selected && surface && view!=null) selected=exposed(view,new BlockPos(x,y,z));
            return selected==mode.equals("hide");
        }
    }
    static boolean exposed(BlockView view,BlockPos pos) {
        for(var side:SIDES) if(!view.getBlockState(pos.offset(side)).isOpaque()) return true;
        return false;
    }
    public static BlockState filter(BlockState state,int x,int y,int z) {
        return filter(MinecraftClient.getInstance().world,state,x,y,z);
    }
    public static BlockState filter(BlockView view,BlockState state,int x,int y,int z) {
        var rule=current;
        if(rule==null) return state;
        if(!rule.surface) return rule.hidden(view,state,x,y,z)?Blocks.AIR.getDefaultState():state;
        // Mesh workers must read unfiltered neighbors from their own snapshot without re-entering the filter.
        var nested=raw.get();
        if(nested[0] || state.isAir() || !rule.bounds.contains(x,y,z)) return state;
        nested[0]=true;
        try { return rule.hidden(view,state,x,y,z)?Blocks.AIR.getDefaultState():state; }
        finally { nested[0]=false; }
    }

    SelectiveRendering(SignalPath path) { this.path=path; }
    public String id() { return "selective_render"; }
    public String category() { return "visual"; }
    public boolean requiresWorld() { return true; }
    public List<Setting<?>> settings() { return List.of(preset,mode,surface,alpha,blocks,area,radius,first,last); }

    static boolean matches(String group,Block block) {
        var state=block.getDefaultState();
        if(group.equals("ores")) {
            if(block==Blocks.ANCIENT_DEBRIS || Registries.BLOCK.getId(block).getPath().endsWith("_ore")) return true;
            // Resolve synced ore tags once per preset change, outside mesh workers.
            return state.streamTags().anyMatch(tag->{
                var id=tag.id();
                return switch(id.getNamespace()) {
                    case "minecraft" -> id.getPath().endsWith("_ores");
                    case "c", "forge" -> id.getPath().equals("ores") || id.getPath().startsWith("ores/");
                    default -> false;
                };
            });
        }
        boolean logistics=state.hasComparatorOutput() || block instanceof HopperBlock || block instanceof DispenserBlock
                || block instanceof AbstractRailBlock || block instanceof ShulkerBoxBlock;
        boolean machine=block instanceof PistonBlock || block instanceof PistonHeadBlock || block instanceof PistonExtensionBlock
                || block instanceof ObserverBlock || block==Blocks.SLIME_BLOCK || block==Blocks.HONEY_BLOCK || block==Blocks.TNT;
        boolean analog=state.hasComparatorOutput() || block instanceof ComparatorBlock || block instanceof RedstoneWireBlock
                || block instanceof RedstoneTorchBlock || block==Blocks.REDSTONE_BLOCK || block instanceof DaylightDetectorBlock
                || block instanceof WeightedPressurePlateBlock || block instanceof SculkSensorBlock || block instanceof TargetBlock;
        return switch(group) {
            case "logistics" -> logistics;
            case "machines" -> machine;
            case "analog" -> analog;
            default -> machine || logistics || analog || state.emitsRedstonePower() || state.contains(net.minecraft.state.property.Properties.POWERED)
                    || block instanceof RedstoneLampBlock || block instanceof NoteBlock || block instanceof BellBlock
                    || block instanceof TripwireBlock || block instanceof LightningRodBlock || block instanceof RedstoneOreBlock;
        };
    }

    private static Set<Block> types(Config cfg) {
        Set<Block> set=new HashSet<>();
        if(cfg.preset.equals("custom")) {
            for(String token:cfg.blocks.strip().split("[,\\s]+")) {
                Identifier id=Identifier.tryParse(token);
                if(id==null || !Registries.BLOCK.containsId(id) || Registries.BLOCK.get(id).getDefaultState().isAir())
                    return Set.of();
                set.add(Registries.BLOCK.get(id));
            }
        } else for(Block block:Registries.BLOCK) if(matches(cfg.preset,block)) set.add(block);
        return Set.copyOf(set);
    }

    private static BlockPos corner(String input) {
        var parts=input.strip().split("[,\\s]+");
        if(parts.length!=3) return null;
        try {
            return new BlockPos(Integer.parseInt(parts[0]),Integer.parseInt(parts[1]),Integer.parseInt(parts[2]));
        } catch(NumberFormatException e) { return null; }
    }
    private Bounds bounds(Config cfg) {
        if(cfg.area.equals("unlimited")) return ALL;
        if(!cfg.area.equals("box")) return new Bounds(center.add(-cfg.radius,-cfg.radius,-cfg.radius),
                center.add(cfg.radius,cfg.radius,cfg.radius));
        var a=corner(cfg.first);
        var b=corner(cfg.last);
        if(a==null || b==null || !world.isInBuildLimit(a) || !world.isInBuildLimit(b)
                || Math.abs(a.getX()-b.getX())>64 || Math.abs(a.getY()-b.getY())>64 || Math.abs(a.getZ()-b.getZ())>64)
            return null;
        return new Bounds(new BlockPos(Math.min(a.getX(),b.getX()),Math.min(a.getY(),b.getY()),Math.min(a.getZ(),b.getZ())),
                new BlockPos(Math.max(a.getX(),b.getX()),Math.max(a.getY(),b.getY()),Math.max(a.getZ(),b.getZ())));
    }

    private static void changedNodes(Set<BlockPos> sections,Set<BlockPos> before,Set<BlockPos> after) {
        for(var pos:before) if(!after.contains(pos)) new Bounds(pos,pos).collect(sections,null);
    }

    private void apply(Rule next) {
        var old=current;
        if(Objects.equals(old,next)) return;
        current=next;
        boolean moved=old!=null && next!=null && old.surface==next.surface && old.mode.equals(next.mode)
                && old.types.equals(next.types) && old.path.equals(next.path);
        if(moved && next.mode.equals("ghost")) ghosts.retain(next.bounds);
        else ghosts.clear();
        var client=MinecraftClient.getInstance();
        if(client.world==null || client.world!=world) return;
        var sections=new HashSet<BlockPos>();
        if(old!=null && old.bounds==ALL || next!=null && next.bounds==ALL) {
            // A live path can change every few ticks. Only its symmetric difference needs new meshes.
            if(old!=null && next!=null && old.bounds==ALL && next.bounds==ALL
                    && !old.path.isEmpty() && !next.path.isEmpty()
                    && old.mode.equals(next.mode) && old.surface==next.surface) {
                changedNodes(sections,old.path,next.path);
                changedNodes(sections,next.path,old.path);
            } else {
                // Recreate only the renderer's loaded terrain. Future chunks read current on build.
                client.worldRenderer.reload();
                return;
            }
        } else {
            // Visit both ends independently so a teleport never scans intervening chunks.
            if(old!=null) old.bounds.collect(sections,moved?next.bounds:null);
            if(next!=null) next.bounds.collect(sections,moved?old.bounds:null);
        }
        for(var section:sections)
            client.worldRenderer.scheduleBlockRender(section.getX(),section.getY(),section.getZ());
        if(!sections.isEmpty()) client.worldRenderer.scheduleTerrainUpdate();
    }
    public void onDisable() {
        apply(null);
        world=null;
        activation=center=null;
        selection=Set.of();
        prior=null;
        refresh=0;
    }
    public void tick() {
        var client=MinecraftClient.getInstance();
        if(client.world==null || client.player==null) { onDisable(); return; }
        if(world!=client.world) {
            onDisable();
            world=client.world;
            activation=client.player.getBlockPos().toImmutable();
        }
        // Keep following while a screen is open without applying unfinished edits.
        var cfg=client.currentScreen!=null?prior:
                new Config(preset.get(),mode.get(),blocks.get(),radius.get(),area.get(),first.get(),last.get(),surface.get());
        if(cfg==null) return;
        boolean tracking=cfg.preset.equals("path");
        boolean changed=!cfg.equals(prior);
        var origin=cfg.area.equals("near")?client.player.getBlockPos():activation;
        if(changed || !origin.equals(center) || tracking && --refresh<=0) {
            center=origin.toImmutable();
            if(changed) selection=tracking?Set.of():types(cfg);
            prior=cfg;
            refresh=6;
            var region=bounds(cfg);
            var nodes=new HashSet<BlockPos>();
            if(tracking && region!=null) {
                var positions=path.positions();
                if(region!=ALL && positions.size()>32768) {
                    for(var pos:BlockPos.iterate(region.min,region.max))
                        if(positions.contains(pos)) nodes.add(pos.toImmutable());
                } else for(var pos:positions)
                    if(region.contains(pos.getX(),pos.getY(),pos.getZ())) nodes.add(pos.toImmutable());
            }
            if(region==null || selection.isEmpty() && nodes.isEmpty()) {
                apply(null);
                if(changed) client.player.sendMessage(Text.translatable("mc.selective."+
                        (region!=null && tracking?"path":"invalid")),true);
            } else apply(new Rule(region,selection,Set.copyOf(nodes),cfg.mode,cfg.surface));
        }
        if(current!=null && current.mode.equals("ghost")) ghosts.tick(world,current);
    }
    public void renderWorld(WorldRenderContext ctx) {
        if(current!=null && current.mode.equals("ghost")) ghosts.draw(ctx,alpha.get());
    }
}
