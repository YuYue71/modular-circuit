package tw.yuyue.modularcircuit.visual;

import java.util.*;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import tw.yuyue.modularcircuit.api.HudRenderer;
import tw.yuyue.modularcircuit.api.Setting;
import static tw.yuyue.modularcircuit.api.Setting.*;

final class EntityIds extends Visuals.Overlay implements HudRenderer {
    private final Setting<String> filter=choice("filter","all","all","items","other");
    private final Setting<Boolean> group=bool("group",true), phase=bool("phase",false);
    private final Setting<Boolean> mergeRange=bool("merge_range",false);
    private final Setting<String> only=choice("only","all","all","g0","g1","g2","g3");
    private final Setting<Boolean> names=bool("names",false), counts=bool("counts",true),
            self=bool("self",true);
    private final Setting<Integer> radius=integer("radius",32,1,128);
    private static final int[] COLORS={0x75f3a6,0xffdc75,0x8ab8ff,0xff99cf};
    private ClientWorld world;
    private Map<Integer,Integer> phases=Map.of();
    private int generation, sampleAge;
    private boolean pending;
    private record Tag(Entity entity,String text,int color) {}
    private final List<Tag> tags=new ArrayList<>();
    private final Map<BlockPos,Integer> rows=new HashMap<>();

    EntityIds() {
        options.addAll(List.of(filter,group,only,phase,mergeRange,names,counts,self,radius,opacity,xray,background));
    }
    public String id() { return "entity_ids"; }
    public void onDisable() {
        tags.clear();
        rows.clear();
        phases=Map.of();
        generation++;
        pending=false;
        world=null;
    }

    private void requestPhases(MinecraftClient client,List<Integer> ids) {
        var server=client.getServer();
        if (server==null || pending || ids.isEmpty()) return;
        int token=generation;
        pending=true;
        var dimension=world.getRegistryKey();
        server.execute(()->{
            var snapshot=new HashMap<Integer,Integer>();
            var level=server.getWorld(dimension);
            if (level!=null) for (int id:ids) {
                if (level.getEntityById(id) instanceof ItemEntity item)
                    snapshot.put(id,Math.floorMod(id+item.age,4));
            }
            client.execute(()->{
                if (token!=generation) return;
                phases=snapshot;
                sampleAge=0;
                pending=false;
            });
        });
    }

    public void tick() {
        var client=MinecraftClient.getInstance();
        if (world!=client.world) {
            onDisable();
            world=client.world;
        }
        if (world==null || client.player==null) return;
        tags.clear();
        var camera=client.gameRenderer.getCamera();
        int range=radius.get();
        double max=range*range;
        boolean items=filter.get().equals("items"), other=filter.get().equals("other");
        int selected=only.get().equals("all")?-1:only.get().charAt(1)-'0';
        var requests=new ArrayList<Integer>();
        if (!phase.get() || ++sampleAge>3) phases=Map.of();
        // In third person the camera can be farther away than the selected radius.
        if (self.get() && !items && camera.isThirdPerson()) {
            String text="#"+client.player.getId();
            if (names.get()) text+=" "+client.player.getType().getName().getString();
            tags.add(new Tag(client.player,text,0x82efff));
        }
        for (var e:world.getOtherEntities(client.player, Box.of(camera.getPos(), 2*range, 2*range, 2*range))) {
            if (e.isRemoved() || e.squaredDistanceTo(camera.getPos())>max) continue;
            int id=e.getId();
            if (e instanceof ItemEntity drop) {
                int g=Math.floorMod(id,4);
                if (other || selected>=0 && selected!=g) continue;
                var stack=drop.getStack();
                String text="#"+id;
                if (group.get()) text+=" G"+g;
                if (phase.get()) {
                    // Entity.age is the movement counter. ItemEntity.itemAge controls despawn.
                    if (client.getServer()==null) text+=" ~P"+Math.floorMod(id+drop.age,4);
                    else {
                        if (!pending) requests.add(id);
                        var value=phases.get(id);
                        text+=" P"+(value==null?"?":value);
                    }
                }
                if (names.get()) text+=" "+stack.getItem().getName().getString();
                if (counts.get()) text+=" x"+stack.getCount();
                tags.add(new Tag(e,text,group.get()?COLORS[g]:0xffda75));
            } else if (!items) {
                String text="#"+id;
                if (names.get()) text+=" "+e.getType().getName().getString();
                tags.add(new Tag(e,text,0x82efff));
            }
        }
        requestPhases(client,requests);
    }

    // Vanilla tryMerge queries intersecting hitboxes. Ownership and timers may be server-only.
    static Box mergeBounds(ItemEntity drop, float delta) {
        var stack=drop.getStack();
        if (!drop.isAlive() || stack.isEmpty() || stack.getCount()>=stack.getMaxCount()) return null;
        return drop.getBoundingBox().expand(.5,0,.5).offset(drop.getLerpedPos(delta).subtract(drop.getPos()));
    }

    void draw(WorldRenderContext ctx,Painter p) {
        rows.clear();
        for (var tag:tags) {
            var e=tag.entity;
            if (e.isRemoved() || e.getWorld()!=ctx.world()
                    || e==ctx.camera().getFocusedEntity() && !ctx.camera().isThirdPerson()) continue;
            if (mergeRange.get() && e instanceof ItemEntity drop) {
                var bounds=mergeBounds(drop,ctx.tickDelta());
                if (bounds!=null && ctx.frustum().isVisible(bounds)) p.entityBox(bounds,tag.color);
            }
            if (!ctx.frustum().isVisible(e.getBoundingBox().expand(.5))) continue;
            var anchor=e.getLerpedPos(ctx.tickDelta()).add(0,e.getHeight()+(e instanceof ItemEntity?.64:.24),0);
            int row=rows.merge(BlockPos.ofFloored(anchor),1,Integer::sum)-1;
            p.entityLabel(anchor,row,tag.text,tag.color);
        }
    }

    public void renderHud(DrawContext ctx,float delta) {
        var client=MinecraftClient.getInstance();
        if (self.get() && !filter.get().equals("items") && client.player!=null && !client.options.hudHidden
                && !client.gameRenderer.getCamera().isThirdPerson())
            ctx.drawTextWithShadow(client.textRenderer,"ID #"+client.player.getId(),6,6,0x82efff);
    }
}
