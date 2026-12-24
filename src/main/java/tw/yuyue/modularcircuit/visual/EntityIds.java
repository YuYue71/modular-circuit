package tw.yuyue.modularcircuit.visual;

import java.util.*;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.Ownable;
import net.minecraft.entity.Tameable;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.passive.PassiveEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.entity.vehicle.VehicleEntity;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import tw.yuyue.modularcircuit.api.HudRenderer;
import tw.yuyue.modularcircuit.api.Setting;
import static tw.yuyue.modularcircuit.api.Setting.*;

final class EntityIds extends Visuals.Overlay implements HudRenderer {
    private final Setting<String> filter=choice("filter","all","all","items","other","players","mobs",
            "hostile","passive","projectiles","vehicles");
    private final Setting<String> style=choice("style","outline","label","outline","box");
    private final Setting<Boolean> owner=bool("owner",false), distance=bool("distance",true),
            visible=bool("visible",false), tracers=bool("tracers",false);
    private final Setting<Integer> tracerRange=integer("tracer_range",128,1,128),
            tracerLimit=integer("tracer_limit",128,1,128);
    private final Setting<Boolean> group=bool("group",true), phase=bool("phase",true);
    private final Setting<Boolean> mergeRange=bool("merge_range",false);
    private final Setting<String> only=choice("only","all","all","g0","g1","g2","g3");
    private final Setting<Boolean> names=bool("names",true), counts=bool("counts",true),
            self=bool("self",true);
    private final Setting<Integer> radius=integer("radius",128,1,128);
    private static final int[] COLORS={0x75f3a6,0xffdc75,0x8ab8ff,0xff99cf};
    private ClientWorld world;
    private Map<Integer,Integer> phases=Map.of();
    private int generation, sampleAge;
    private boolean pending;
    private record Tag(Entity entity,String text,int color) {}
    private final List<Tag> tags=new ArrayList<>();
    private final Map<BlockPos,Integer> rows=new HashMap<>();

    EntityIds() {
        options.addAll(List.of(filter,group,only,phase,mergeRange,names,counts,self,radius,style,distance,
                owner,visible,tracers,tracerRange,tracerLimit,opacity,xray,background));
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

    private boolean accepts(Entity e) {
        return switch (filter.get()) {
            case "items" -> e instanceof ItemEntity;
            case "other" -> !(e instanceof ItemEntity);
            case "players" -> e instanceof PlayerEntity;
            case "mobs" -> e instanceof LivingEntity && !(e instanceof PlayerEntity);
            case "hostile" -> e instanceof Monster;
            case "passive" -> e instanceof PassiveEntity;
            case "projectiles" -> e instanceof ProjectileEntity;
            case "vehicles" -> e instanceof VehicleEntity;
            default -> true;
        };
    }

    private boolean inSight(Entity e,Vec3d eye,PlayerEntity viewer) {
        if (!visible.get()) return true;
        return !e.isInvisibleTo(viewer) && world.raycast(new RaycastContext(eye,e.getBoundingBox().getCenter(),
                RaycastContext.ShapeType.COLLIDER,RaycastContext.FluidHandling.NONE,viewer)).getType()==HitResult.Type.MISS;
    }

    private String details(Entity e,Vec3d eye) {
        String text=distance.get()?" "+Math.round(e.getPos().distanceTo(eye))+"m":"";
        if (owner.get() && (e instanceof Tameable || e instanceof Ownable)) {
            // Keep identities local: an unloaded owner never triggers profile lookup or UUID disclosure.
            var found=e instanceof Tameable pet?pet.getOwner():((Ownable)e).getOwner();
            String value=found==null || found.isRemoved() || found.getWorld()!=world
                    ?I18n.translate("mc.ui.entity_unavailable"):"#"+found.getId();
            text+=" "+I18n.translate("mc.ui.entity_owner",value);
        }
        return text;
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
        var eye=camera.getPos();
        int selected=only.get().equals("all")?-1:only.get().charAt(1)-'0';
        var requests=new ArrayList<Integer>();
        if (!phase.get() || ++sampleAge>3) phases=Map.of();
        // In third person the camera can be farther away than the selected radius.
        if (self.get() && accepts(client.player) && camera.isThirdPerson()) {
            String text="#"+client.player.getId();
            if (names.get()) text+=" "+client.player.getType().getName().getString();
            tags.add(new Tag(client.player,text+details(client.player,eye),0x82efff));
        }
        for (var e:world.getOtherEntities(client.player, Box.of(camera.getPos(), 2*range, 2*range, 2*range))) {
            if (e.isRemoved() || !accepts(e) || e.squaredDistanceTo(eye)>max) continue;
            int id=e.getId();
            if (e instanceof ItemEntity drop) {
                int g=Math.floorMod(id,4);
                if (selected>=0 && selected!=g || !inSight(e,eye,client.player)) continue;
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
                text+=details(e,eye);
                if (counts.get()) text+=" x"+stack.getCount();
                tags.add(new Tag(e,text,group.get()?COLORS[g]:0xffda75));
            } else if (inSight(e,eye,client.player)) {
                String text="#"+id;
                if (names.get()) text+=" "+e.getType().getName().getString();
                int color=e instanceof Monster?0xff817d:e instanceof PassiveEntity?0x75f3a6:
                        e instanceof ProjectileEntity?0xffcf77:0x82efff;
                tags.add(new Tag(e,text+details(e,eye),color));
            }
        }
        if (tracers.get()) tags.sort(Comparator.comparingDouble(t->t.entity.squaredDistanceTo(eye)));
        requestPhases(client,requests);
    }

    // Vanilla tryMerge queries intersecting hitboxes. Ownership and timers may be server-only.
    static Box mergeBounds(ItemEntity drop, float delta) {
        var stack=drop.getStack();
        if (!drop.isAlive() || stack.isEmpty() || stack.getCount()>=stack.getMaxCount()) return null;
        return drop.getBoundingBox().expand(.5,0,.5).offset(drop.getLerpedPos(delta).subtract(drop.getPos()));
    }

    // Only edges separating a camera-facing side from a rear side form the projected silhouette.
    private static void silhouette(Painter p,Box b,Vec3d eye,int color) {
        for (int i=0;i<8;i++) {
            double x=(i&1)==0?b.minX:b.maxX, y=(i&2)==0?b.minY:b.maxY, z=(i&4)==0?b.minZ:b.maxZ;
            boolean fx=(i&1)==0?eye.x<x:eye.x>x;
            boolean fy=(i&2)==0?eye.y<y:eye.y>y;
            boolean fz=(i&4)==0?eye.z<z:eye.z>z;
            var start=new Vec3d(x,y,z);
            if ((i&1)==0 && fy!=fz) p.line(start,new Vec3d(b.maxX,y,z),color);
            if ((i&2)==0 && fx!=fz) p.line(start,new Vec3d(x,b.maxY,z),color);
            if ((i&4)==0 && fx!=fy) p.line(start,new Vec3d(x,y,b.maxZ),color);
        }
    }

    void draw(WorldRenderContext ctx,Painter p) {
        rows.clear();
        var eye=ctx.camera().getPos();
        var start=eye.add(new Vec3d(ctx.camera().getHorizontalPlane()).multiply(.1));
        int remaining=tracers.get()?tracerLimit.get():0;
        int range=tracerRange.get();
        for (var tag:tags) {
            var e=tag.entity;
            if (e.isRemoved() || e.getWorld()!=ctx.world()
                    || e==ctx.camera().getFocusedEntity() && !ctx.camera().isThirdPerson()) continue;
            if (mergeRange.get() && e instanceof ItemEntity drop) {
                var bounds=mergeBounds(drop,ctx.tickDelta());
                if (bounds!=null && ctx.frustum().isVisible(bounds)) p.entityBox(bounds,tag.color);
            }
            var point=e.getLerpedPos(ctx.tickDelta());
            var box=e.getBoundingBox().offset(point.subtract(e.getPos()));
            if (!ctx.frustum().isVisible(box.expand(.5))) continue;
            switch (style.get()) {
                case "outline" -> silhouette(p,box,eye,tag.color);
                case "box" -> p.outline(box,tag.color);
            }
            if (remaining>0 && e!=ctx.camera().getFocusedEntity() && point.squaredDistanceTo(eye)<=range*range) {
                p.line(start,box.getCenter(),tag.color);
                remaining--;
            }
            var anchor=point.add(0,e.getHeight()+(e instanceof ItemEntity?.64:.24),0);
            int row=rows.merge(BlockPos.ofFloored(anchor),1,Integer::sum)-1;
            p.entityLabel(anchor,row,tag.text,tag.color);
        }
    }

    public void renderHud(DrawContext ctx,float delta) {
        var client=MinecraftClient.getInstance();
        if (self.get() && client.player!=null && accepts(client.player) && !client.options.hudHidden
                && !client.gameRenderer.getCamera().isThirdPerson())
            ctx.drawTextWithShadow(client.textRenderer,"ID #"+client.player.getId(),6,6,0x82efff);
    }
}
