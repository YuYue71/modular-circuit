package tw.yuyue.origo.visual;

import java.util.*;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.Ownable;
import net.minecraft.entity.Tameable;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.passive.AbstractHorseEntity;
import net.minecraft.entity.passive.PassiveEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.entity.vehicle.VehicleEntity;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.registry.Registries;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import tw.yuyue.origo.analysis.Exact;
import tw.yuyue.origo.api.HudRenderer;
import tw.yuyue.origo.api.Setting;
import static tw.yuyue.origo.api.Setting.*;

/**
 * Entity info overlay: ids, owners, coordinates, hitbox outlines and distance-shaded tracers. An entity's label is a
 * stack of lines placed as one unit: the main line, then one compact coordinate line below it (LabelStack).
 * Labels of alike entities close together can share one (combine, LabelGroups); outlines and tracers stay per entity.
 * The nearby census (a HUD line at the top left) counts every entity but the player this client holds within the radius by group,
 * whatever the filter shows: a server sends only the entities it tracks for the player (items about 64 blocks away).
 * Owner names come from PlayerNames (uuid to name), ServerOwners (integrated server data) and ItemHolders (last
 * holder of a dropped item, inferred from where it appeared).
 * Depends on: Painter (label stacks, silhouettes, 1 px hairlines), LabelStack (line layout, short coordinates),
 * LabelGroups, PlayerNames, ServerOwners, ItemHolders, Exact (lossless coordinate text), Visuals.Overlay.
 */
final class EntityIds extends Visuals.Overlay implements HudRenderer {
    private final Setting<String> filter=choice("filter","all","all","items","other","players","mobs",
            "hostile","passive","projectiles","vehicles");
    private final Setting<String> style=choice("style","outline","label","outline","box");
    private final Setting<Boolean> owner=bool("owner",false), distance=bool("distance",true),
            visible=bool("visible",false), tracers=bool("tracers",false), tracerFade=bool("tracer_fade",true);
    // coords: the HUD panel shows the targeted entity's position; "all" also adds a coordinate line to every label.
    // precision: short rounds to 2 decimals; exact and shortest print the full double (Exact).
    // panel: where the one-line coordinate panel sits, top center or top left under the own id.
    private final Setting<String> coords=choice("coords","target","off","target","all"),
            precision=choice("precision","short","short","exact","shortest"),
            panel=choice("panel","top","top","left");
    private final Setting<Integer> tracerRange=integer("tracer_range",128,1,512),
            tracerLimit=integer("tracer_limit",128,1,128);
    // ownerLookup: whether an unknown owner may be looked up at the Mojang profile service (PlayerNames).
    private final Setting<Boolean> ownerLookup=bool("owner_lookup",true), combine=bool("combine",true);
    // combineRadius: blocks within which alike entities share one label, measured from the group's closest entity.
    private final Setting<Double> combineRadius=decimal("combine_radius",1,.25,8);
    private final Setting<Boolean> group=bool("group",true), phase=bool("phase",true);
    private final Setting<Boolean> mergeRange=bool("merge_range",false);
    private final Setting<String> only=choice("only","all","all","g0","g1","g2","g3");
    private final Setting<Boolean> names=bool("names",true), counts=bool("counts",true),
            self=bool("self",true), nearby=bool("nearby",true);
    // Up to 512 (2.3): a vanilla server tracks players at most 512 blocks away, less with its view distance.
    private final Setting<Integer> radius=integer("radius",128,1,512);
    private static final int[] COLORS={0x75f3a6,0xffdc75,0x8ab8ff,0xff99cf};
    private ClientWorld world;
    private Map<Integer,Integer> phases=Map.of();
    private int generation, sampleAge;
    private boolean pending;
    /** key: what must match for labels to combine (null never combines); label: whether this tag draws the label. */
    private record Tag(Entity entity,String text,int color,String coords,String key,boolean label) {}
    /** Placeholders of the per-entity parts in a label template (entity id, distance); the key keeps them unresolved. */
    private static final String ID_MARK="\u0001", DISTANCE_MARK="\u0002";
    private final ServerOwners serverOwners=new ServerOwners();
    /** Text scales: Painter.entityLabel's .018 for the main line, a smaller one for the coordinate line. */
    private static final float MAIN_SCALE=.018f, COORD_SCALE=.013f, PANEL_SCALE=.75f;
    /** Entity shown in the coordinate panel: under the crosshair, else closest to the view direction. */
    private Entity target;
    private final List<Tag> tags=new ArrayList<>();
    /** Nearby census of the last tick, per census() group, and its total. */
    private final int[] census=new int[6];
    private int censusTotal;
    /** Top edge, in world units above the anchor, of the label stacks already drawn at each anchor block. */
    private final Map<BlockPos,Double> used=new HashMap<>();

    EntityIds() {
        ItemHolders.install();
        options.addAll(List.of(filter,group,only,phase,mergeRange,names,counts,self,nearby,radius,combine,combineRadius,style,distance,
                owner,ownerLookup,coords,precision,panel,visible,tracers,tracerRange,tracerLimit,tracerFade,opacity,xray,background));
    }
    public String id() { return "entity_ids"; }
    public void onDisable() {
        tags.clear();
        used.clear();
        target=null;
        Arrays.fill(census,0);
        censusTotal=0;
        phases=Map.of();
        generation++;
        pending=false;
        world=null;
        serverOwners.clear();
        PlayerNames.flush(true);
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

    /**
     * The owner line of an entity, empty when nothing is known and nothing should be said. A dropped item shows its
     * last holder: the server's thrower on an integrated server, else the player it was matched to when it appeared
     * (ItemHolders). Other owners come from what the client has: TameableEntity syncs OWNER_UUID, Ownable.getOwner
     * returns an entity only while it is loaded (ProjectileEntity via its spawn packet), and ServerOwners adds the
     * integrated server's view (horses and others keep the owner on the server only). A player uuid is turned into
     * a name by PlayerNames, so an owner who is offline or far away still has a name.
     */
    private String ownerText(Entity e) {
        if (e instanceof ItemEntity) {
            UUID holder=serverOwners.owner(e.getId());
            if (holder==null) holder=ItemHolders.holder(e.getId());
            return holder==null?"":" "+I18n.translate("mc.ui.entity_thrower",PlayerNames.name(holder));
        }
        if (!(e instanceof Tameable || e instanceof Ownable || e instanceof AbstractHorseEntity)) return "";
        Entity found=null;
        UUID uuid=null;
        if (e instanceof Tameable pet) {
            found=pet.getOwner();
            uuid=pet.getOwnerUuid();
        } else if (e instanceof Ownable ownable) found=ownable.getOwner();
        if (found!=null && !found.isRemoved() && found.getWorld()==world) {
            if (!(found instanceof PlayerEntity)) return " "+I18n.translate("mc.ui.entity_owner",found.getName().getString());
            uuid=found.getUuid();
        }
        if (uuid==null) uuid=serverOwners.owner(e.getId());
        if (uuid!=null) return " "+I18n.translate("mc.ui.entity_owner",PlayerNames.name(uuid));
        // A horse's owner is server-only: say nothing rather than "unknown" on every horse.
        return e instanceof AbstractHorseEntity?"":" "+I18n.translate("mc.ui.entity_owner",I18n.translate("mc.ui.entity_unavailable"));
    }

    /** Label tail: distance and owner. The distance stays a placeholder, resolved in tag(). */
    private String details(Entity e) {
        String text=distance.get()?" "+DISTANCE_MARK:"";
        return owner.get()?text+ownerText(e):text;
    }

    private String number(double value) {
        return precision.get().equals("exact")?Exact.exact(value):Exact.shortest(value);
    }

    /** "x, y, z" in the chosen precision. */
    private String position(Vec3d at) {
        if (precision.get().equals("short")) return LabelStack.coordinates(at.x,at.y,at.z,2);
        return number(at.x)+", "+number(at.y)+", "+number(at.z);
    }

    /**
     * Builds a tag from a label template containing ID_MARK and DISTANCE_MARK. The combine key is the template with
     * the marks left in, so labels differing only in id or distance share a key; extra tells apart what the text
     * does not show (the item type and its data).
     */
    private Tag tag(Entity e,String template,int color,Vec3d eye,String extra) {
        String text=template.replace(ID_MARK,""+e.getId()).replace(DISTANCE_MARK,Math.round(e.getPos().distanceTo(eye))+"m");
        String key=extra==null?null:e.getType().getTranslationKey()+"|"+color+"|"+extra+"|"+template;
        return new Tag(e,text,color,coords.get().equals("all")?position(e.getPos()):null,key,true);
    }

    /** One label per group of alike entities close together: the closest to the camera keeps it, with the group size appended. */
    private void combineTags(Vec3d eye) {
        var items=new ArrayList<LabelGroups.Item>(tags.size());
        for (var t:tags) {
            var at=t.entity.getPos();
            items.add(new LabelGroups.Item(t.key,at.x,at.y,at.z,at.squaredDistanceTo(eye)));
        }
        var result=LabelGroups.group(items,combineRadius.get());
        var merged=new ArrayList<Tag>(tags.size());
        for (int i=0;i<tags.size();i++) {
            var t=tags.get(i);
            boolean lead=result.rep()[i]==i;
            merged.add(new Tag(t.entity,lead?LabelGroups.text(t.text,result.size()[i]):t.text,t.color,t.coords,t.key,lead));
        }
        tags.clear();
        tags.addAll(merged);
    }

    public void tick() {
        var client=MinecraftClient.getInstance();
        if (world!=client.world) {
            onDisable();
            world=client.world;
        }
        if (world==null || client.player==null) return;
        PlayerNames.allowLookups(ownerLookup.get());
        PlayerNames.tick(client);
        tags.clear();
        Arrays.fill(census,0);
        censusTotal=0;
        var camera=client.gameRenderer.getCamera();
        int range=radius.get();
        double max=range*range;
        var eye=camera.getPos();
        int selected=only.get().equals("all")?-1:only.get().charAt(1)-'0';
        var requests=new ArrayList<Integer>();
        var ownerIds=new ArrayList<Integer>();
        if (!phase.get() || ++sampleAge>3) phases=Map.of();
        // In third person the camera can be farther away than the selected radius.
        if (self.get() && accepts(client.player) && camera.isThirdPerson()) {
            String text="#"+ID_MARK;
            if (names.get()) text+=" "+client.player.getType().getName().getString();
            tags.add(tag(client.player,text+details(client.player),0x82efff,eye,null));
        }
        for (var e:world.getOtherEntities(client.player, Box.of(camera.getPos(), 2*range, 2*range, 2*range))) {
            if (e.isRemoved() || e.squaredDistanceTo(eye)>max) continue;
            if (nearby.get()) {
                census[census(e)]++;
                censusTotal++;
            }
            if (!accepts(e)) continue;
            int id=e.getId();
            if (owner.get() && ServerOwners.relevant(e)) ownerIds.add(id);
            if (e instanceof ItemEntity drop) {
                int g=Math.floorMod(id,4);
                if (selected>=0 && selected!=g || !inSight(e,eye,client.player)) continue;
                var stack=drop.getStack();
                String text="#"+ID_MARK;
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
                text+=details(e);
                if (counts.get()) text+=" x"+stack.getCount();
                // Different items or item data must not combine even when the text does not show them.
                tags.add(tag(e,text,group.get()?COLORS[g]:0xffda75,eye,Registries.ITEM.getId(stack.getItem())+"#"+Objects.hashCode(stack.getNbt())));
            } else if (inSight(e,eye,client.player)) {
                String text="#"+ID_MARK;
                if (names.get()) text+=" "+e.getType().getName().getString();
                int color=e instanceof Monster?0xff817d:e instanceof PassiveEntity?0x75f3a6:
                        e instanceof ProjectileEntity?0xffcf77:0x82efff;
                tags.add(tag(e,text+details(e),color,eye,""));
            }
        }
        serverOwners.request(world,owner.get()?ownerIds:List.of());
        if (combine.get() && tags.size()>1) combineTags(eye);
        if (tracers.get()) tags.sort(Comparator.comparingDouble(t->t.entity.squaredDistanceTo(eye)));
        target=coords.get().equals("off")?null:pick(client,camera,eye);
        requestPhases(client,requests);
    }

    /** Census groups, in display order: players, hostile, passive, other living things, dropped items, the rest. */
    private static int census(Entity e) {
        if (e instanceof PlayerEntity) return 0;
        if (e instanceof Monster) return 1;
        if (e instanceof PassiveEntity) return 2;
        if (e instanceof LivingEntity && !(e instanceof ArmorStandEntity)) return 3;
        if (e instanceof ItemEntity) return 4;
        return 5;
    }

    /** The census line: the radius and total, then each group that has any. */
    private String censusText() {
        var text=new StringBuilder(I18n.translate("mc.feature.entity_ids.census",radius.get(),censusTotal));
        String sep=": ";
        for (int i=0;i<census.length;i++) if (census[i]>0) {
            text.append(sep).append(I18n.translate("mc.feature.entity_ids.census."+i,census[i]));
            sep=", ";
        }
        return text.toString();
    }

    /** The crosshair entity when the filter accepts it, else the listed entity closest to the view direction. */
    private Entity pick(MinecraftClient client,net.minecraft.client.render.Camera camera,Vec3d eye) {
        if (client.crosshairTarget instanceof EntityHitResult hit && accepts(hit.getEntity())) return hit.getEntity();
        var look=Vec3d.fromPolar(camera.getPitch(),camera.getYaw());
        Entity best=null;
        double bestDot=0;
        for (var t:tags) {
            if (t.entity==client.player) continue;
            var offset=t.entity.getBoundingBox().getCenter().subtract(eye);
            double length=offset.length();
            double dot=length<1e-6?0:offset.dotProduct(look)/length;
            if (dot>bestDot) {
                bestDot=dot;
                best=t.entity;
            }
        }
        return best;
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
        used.clear();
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
                // Hairline: a real 1 px line without halo or smoothing. Lines to far entities turn lighter.
                double far=tracerFade.get()?Math.min(1,point.distanceTo(eye)/range):0;
                p.hairline(start,box.getCenter(),tag.color,far);
                remaining--;
            }
            if (!tag.label) continue;
            var anchor=point.add(0,e.getHeight()+(e instanceof ItemEntity?.64:.24),0);
            // Bottom line first: the coordinates sit last, under the main line.
            var texts=tag.coords==null?new String[]{tag.text}:new String[]{tag.coords,tag.text};
            var scales=tag.coords==null?new float[]{MAIN_SCALE}:new float[]{COORD_SCALE,MAIN_SCALE};
            double rise=LabelStack.stackRise(used.get(BlockPos.ofFloored(anchor)),scales);
            used.put(BlockPos.ofFloored(anchor),LabelStack.stackTop(rise,scales));
            p.entityStack(anchor,rise,texts,scales,tag.color);
        }
    }

    public void renderHud(DrawContext ctx,float delta) {
        var client=MinecraftClient.getInstance();
        if (client.player==null || client.options.hudHidden) return;
        int top=6;
        if (self.get() && accepts(client.player) && !client.gameRenderer.getCamera().isThirdPerson()) {
            ctx.drawTextWithShadow(client.textRenderer,"ID #"+client.player.getId(),6,6,0x82efff);
            top=18;
        }
        if (nearby.get()) {
            // At the coordinate panel's 3/4 scale, cut to the screen; the coordinate panel on the left goes below it.
            var font=client.textRenderer;
            String line=censusText();
            int available=(int)((ctx.getScaledWindowWidth()-12)/PANEL_SCALE);
            if (font.getWidth(line)>available) line=font.trimToWidth(line,Math.max(0,available-font.getWidth("...")))+"...";
            ctx.getMatrices().push();
            ctx.getMatrices().translate(6,top,0);
            ctx.getMatrices().scale(PANEL_SCALE,PANEL_SCALE,1);
            ctx.fill(-2,-2,font.getWidth(line)+2,9,0x90000000);
            ctx.drawTextWithShadow(font,line,0,0,0xd8e6f0);
            ctx.getMatrices().pop();
            top+=10;
        }
        var e=target;
        if (e==null || e.isRemoved() || e.getWorld()!=client.world || coords.get().equals("off")) return;
        // One compact line: the entity and its position as this client holds it, at 3/4 scale. A value wider than the
        // screen even when shrunk continues on the next row instead of being cut.
        var font=client.textRenderer;
        var header=e.getType().getName().getString()+" #"+e.getId()+"  "+position(e.getPos());
        int limit=ctx.getScaledWindowWidth()-16;
        float k=font.getWidth(header)*PANEL_SCALE>limit?Math.max(.4f,limit/(float)font.getWidth(header)):PANEL_SCALE;
        int wrap=(int)(limit/k);
        var rows=new ArrayList<String>();
        var line=header;
        while (font.getWidth(line)>wrap) {
            int cut=Math.max(1,font.trimToWidth(line,wrap).length());
            rows.add(line.substring(0,cut));
            line="  "+line.substring(cut);
        }
        rows.add(line);
        int width=0;
        for (var row:rows) width=Math.max(width,font.getWidth(row));
        boolean center=panel.get().equals("top");
        float x=center?(ctx.getScaledWindowWidth()-width*k)/2:6, y=center?2:top;
        ctx.getMatrices().push();
        ctx.getMatrices().translate(x,y,0);
        ctx.getMatrices().scale(k,k,1);
        ctx.fill(-2,-2,width+2,rows.size()*10,0x90000000);
        for (int i=0;i<rows.size();i++)
            ctx.drawTextWithShadow(font,rows.get(i),0,i*10,0x82efff);
        ctx.getMatrices().pop();
    }
}
