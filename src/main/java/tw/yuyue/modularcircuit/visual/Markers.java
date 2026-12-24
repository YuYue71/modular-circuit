package tw.yuyue.modularcircuit.visual;

import java.util.*;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.registry.RegistryKey;
import net.minecraft.text.Text;
import net.minecraft.util.math.*;
import net.minecraft.world.World;
import tw.yuyue.modularcircuit.api.*;
import static tw.yuyue.modularcircuit.api.Setting.*;

final class Markers extends Visuals.Overlay {
    private final Setting<String> shape=choice("shape","point","point","box","circle");
    private final Setting<String> title=string("title","",48), tint=color("tint","#50E3C2");
    private final Setting<Integer> radius=integer("radius",8,1,128);
    private record Mark(String shape,String title,int color,int radius,BlockPos end) {}
    private final Map<RegistryKey<World>,Map<BlockPos,Mark>> dimensions=new HashMap<>();
    private ClientPlayNetworkHandler connection;
    private BlockPos first;
    private boolean active;

    Markers() { options.addAll(List.of(shape,title,tint,radius,opacity,xray,background)); }
    public String id() { return "marker"; }
    void register(FeatureRegistrar r) {
        r.register(this);
        r.register(new ActionFeature() {
            public String id() { return "marker_place"; }
            public String category() { return "visual"; }
            public String parentId() { return "marker"; }
            public boolean listed() { return false; }
            public boolean requiresWorld() { return true; }
            public void execute() { place(); }
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler,client)->{
            if(handler==connection) { dimensions.clear();connection=null;first=null; }
        });
    }
    public void onEnable() {
        var handler=MinecraftClient.getInstance().getNetworkHandler();
        if(handler!=connection) { dimensions.clear();connection=handler; }
        active=true;
    }
    public void onDisable() { active=false;first=null; }
    public void tick() { if(!shape.get().equals("box")) first=null; }

    private void place() {
        var client=MinecraftClient.getInstance();
        if(client.world==null || client.player==null) return;
        if(!active || connection!=client.getNetworkHandler()) {
            client.player.sendMessage(Text.translatable("mc.ui.marker_off"),true);
            return;
        }
        var pos=Visuals.target();
        var marks=dimensions.computeIfAbsent(client.world.getRegistryKey(),k->new LinkedHashMap<>());
        String status;
        if(pos==null) {
            first=null;
            status="aim";
        } else if(first==null && marks.remove(pos)!=null) {
            status="removed";
        } else if(marks.size()>=64) {
            status="full";
        } else if(shape.get().equals("box") && first==null) {
            first=pos.toImmutable();
            status="second";
        } else {
            var start=shape.get().equals("box") && first!=null?first:pos;
            int rgb=Integer.parseInt(tint.get().substring(1,7),16);
            marks.put(start.toImmutable(),new Mark(shape.get(),title.get().strip(),rgb,radius.get(),pos.toImmutable()));
            first=null;
            status="added";
        }
        client.player.sendMessage(Text.translatable("mc.ui.marker_"+status,marks.size()),true);
    }

    void draw(WorldRenderContext ctx,Painter p) {
        if(ctx.world()==null || connection!=MinecraftClient.getInstance().getNetworkHandler()) return;
        if(first!=null) p.outline(new Box(first).expand(.01),0xffdc75);
        var marks=dimensions.get(ctx.world().getRegistryKey());
        if(marks==null) return;
        for(var entry:marks.entrySet()) {
            var pos=entry.getKey();
            var mark=entry.getValue();
            var center=Vec3d.ofCenter(pos).add(0,.52,0);
            switch(mark.shape) {
                case "box" -> p.outline(new Box(pos).union(new Box(mark.end)).expand(.01),mark.color);
                case "circle" -> {
                    var prev=center.add(mark.radius,0,0);
                    int steps=Math.max(32,mark.radius*2);
                    for(int i=1;i<=steps;i++) {
                        double angle=i*2*Math.PI/steps;
                        var next=center.add(Math.cos(angle)*mark.radius,0,Math.sin(angle)*mark.radius);
                        p.line(prev,next,mark.color);
                        prev=next;
                    }
                }
                default -> {
                    p.line(center,center.add(0,.55,0),mark.color);
                    p.outline(Box.of(center.add(0,.55,0),.2,.2,.2),mark.color);
                }
            }
            if(!mark.title.isBlank()) p.entityLabel(center.add(0,.85,0),0,mark.title,mark.color);
        }
    }
}
