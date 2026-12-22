package tw.yuyue.modularcircuit.visual;

import java.util.*;
import net.minecraft.block.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import tw.yuyue.modularcircuit.api.*;
import static tw.yuyue.modularcircuit.api.Setting.*;

/** Publish immutable rules to chunk mesh workers. Never substitute states in the world itself. */
public final class SelectiveRendering implements ToggleFeature, WorldRenderer {
    private final Setting<String> preset=choice("preset","circuit","circuit","analog","machines","logistics","path","custom");
    private final Setting<String> mode=choice("mode","only","only","hide","ghost");
    private final Setting<Integer> alpha=integer("alpha",18,1,95);
    private final Setting<String> blocks=string("blocks","redstone_wire,repeater,comparator",4096);
    private final Setting<Integer> radius=integer("radius",12,1,32);
    private final Setting<String> area=choice("area","near","near","box");
    private final Setting<String> first=string("first","",64), last=string("last","",64);
    private final SignalPath path;
    private final GhostModels ghosts=new GhostModels();
    private ClientWorld world;
    private BlockPos center;
    private Config prior;
    private int refresh;
    private static volatile Rule current;
    private record Config(String preset,String mode,String blocks,int radius,String area,String first,String last) {}
    record Bounds(BlockPos min,BlockPos max) {
        boolean contains(int x,int y,int z) {
            return x>=min.getX() && x<=max.getX() && y>=min.getY() && y<=max.getY()
                    && z>=min.getZ() && z<=max.getZ();
        }
        void invalidate() {
            var renderer=MinecraftClient.getInstance().worldRenderer;
            for(int x=(min.getX()-1)>>4;x<=(max.getX()+1)>>4;x++)
                for(int z=(min.getZ()-1)>>4;z<=(max.getZ()+1)>>4;z++)
                    for(int y=(min.getY()-1)>>4;y<=(max.getY()+1)>>4;y++)
                        renderer.scheduleBlockRender(x,y,z);
            renderer.scheduleTerrainUpdate();
        }
    }
    record Rule(Bounds bounds,Set<Block> types,Set<BlockPos> path,String mode) {
        boolean hidden(BlockState state,int x,int y,int z) {
            if(state.isAir() || !bounds.contains(x,y,z)) return false;
            boolean selected=path.isEmpty()?types.contains(state.getBlock()):path.contains(new BlockPos(x,y,z));
            return selected==mode.equals("hide");
        }
    }
    public static BlockState filter(BlockState state,int x,int y,int z) {
        var rule=current;
        return rule!=null && rule.hidden(state,x,y,z)?Blocks.AIR.getDefaultState():state;
    }

    SelectiveRendering(SignalPath path) { this.path=path; }
    public String id() { return "selective_render"; }
    public String category() { return "visual"; }
    public boolean requiresWorld() { return true; }
    public List<Setting<?>> settings() { return List.of(preset,mode,alpha,blocks,area,radius,first,last); }

    private static boolean matches(String group,Block block) {
        var state=block.getDefaultState();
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
        if(cfg.area.equals("near")) return new Bounds(center.add(-cfg.radius,-cfg.radius,-cfg.radius),
                center.add(cfg.radius,cfg.radius,cfg.radius));
        var a=corner(cfg.first);
        var b=corner(cfg.last);
        if(a==null || b==null || !world.isInBuildLimit(a) || !world.isInBuildLimit(b)
                || Math.abs(a.getX()-b.getX())>64 || Math.abs(a.getY()-b.getY())>64 || Math.abs(a.getZ()-b.getZ())>64)
            return null;
        return new Bounds(new BlockPos(Math.min(a.getX(),b.getX()),Math.min(a.getY(),b.getY()),Math.min(a.getZ(),b.getZ())),
                new BlockPos(Math.max(a.getX(),b.getX()),Math.max(a.getY(),b.getY()),Math.max(a.getZ(),b.getZ())));
    }

    private void apply(Rule next) {
        var old=current;
        if(Objects.equals(old,next)) return;
        current=next;
        ghosts.clear();
        if(MinecraftClient.getInstance().world==null) return;
        if(old!=null) old.bounds.invalidate();
        if(next!=null && (old==null || !old.bounds.equals(next.bounds))) next.bounds.invalidate();
    }
    public void onDisable() {
        apply(null);
        world=null;
        prior=null;
        refresh=0;
    }
    public void tick() {
        var client=MinecraftClient.getInstance();
        if(client.world==null || client.player==null) { onDisable(); return; }
        if(world!=client.world) {
            onDisable();
            world=client.world;
            center=client.player.getBlockPos().toImmutable();
        }
        if(client.currentScreen!=null) return;
        var cfg=new Config(preset.get(),mode.get(),blocks.get(),radius.get(),area.get(),first.get(),last.get());
        boolean tracking=cfg.preset.equals("path");
        if(!cfg.equals(prior) || tracking && --refresh<=0) {
            boolean changed=!cfg.equals(prior);
            prior=cfg;
            refresh=6;
            var region=bounds(cfg);
            var types=tracking?Set.<Block>of():types(cfg);
            var nodes=new HashSet<BlockPos>();
            if(tracking && region!=null) {
                var positions=path.positions();
                if(positions.size()>32768) {
                    for(var pos:BlockPos.iterate(region.min,region.max))
                        if(positions.contains(pos)) nodes.add(pos.toImmutable());
                } else for(var pos:positions)
                    if(region.contains(pos.getX(),pos.getY(),pos.getZ())) nodes.add(pos.toImmutable());
            }
            if(region==null || types.isEmpty() && nodes.isEmpty()) {
                apply(null);
                if(changed) client.player.sendMessage(Text.translatable("mc.selective."+
                        (region!=null && tracking?"path":"invalid")),true);
            } else apply(new Rule(region,types,Set.copyOf(nodes),cfg.mode));
        }
        if(current!=null && current.mode.equals("ghost")) ghosts.tick(world,current);
    }
    public void renderWorld(WorldRenderContext ctx) {
        if(current!=null && current.mode.equals("ghost")) ghosts.draw(ctx,alpha.get());
    }
}
