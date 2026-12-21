package tw.yuyue.modularcircuit.visual;

import java.util.*;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.registry.RegistryKey;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/** Only the integrated server writes events. A trace belongs to one directed path. */
final class PathTrace {
    private static volatile PathTrace current;
    private final RegistryKey<World> dimension;
    private final BlockPos origin;
    private final boolean reverse;
    private final Set<BlockPos> positions;
    private final Map<BlockPos,Node> nodes=new HashMap<>();
    private long tick=Long.MIN_VALUE;
    private long ordinal;

    private PathTrace(ClientWorld world,BlockPos origin,boolean reverse,Set<BlockPos> positions) {
        this.dimension=world.getRegistryKey();
        this.origin=origin;
        this.reverse=reverse;
        this.positions=Set.copyOf(positions);
    }

    static void start(ClientWorld world,BlockPos origin,boolean reverse,Set<BlockPos> positions) {
        var trace=current;
        if (trace==null || trace.dimension!=world.getRegistryKey() || !trace.origin.equals(origin)
                || trace.reverse!=reverse || !trace.positions.equals(positions))
            current=new PathTrace(world,origin,reverse,positions);
    }

    static void stop() { current=null; }

    static void event(World world,BlockPos pos,boolean write) {
        var trace=current;
        if (trace!=null && !world.isClient && trace.dimension==world.getRegistryKey() && trace.positions.contains(pos))
            trace.record(world.getTime(),pos,write);
    }

    private synchronized void record(long time,BlockPos pos,boolean write) {
        if (tick!=time) { tick=time; ordinal=0; }
        var node=nodes.get(pos);
        if (node==null) {
            node=new Node();
            nodes.put(pos.toImmutable(),node);
        }
        (write?node.writes:node.notifications).add(time,++ordinal);
    }

    private static final class Node {
        final Stamp notifications=new Stamp(), writes=new Stamp();
    }

    // Keep the first ordinal and count for each kind in its latest active GT.
    // Notification and state-write events share a counter, including nested calls.
    private static final class Stamp {
        long time=Long.MIN_VALUE, first, count;
        void add(long gt,long ordinal) {
            if (time!=gt) { time=gt; first=ordinal; count=0; }
            count++;
        }
        String label(String kind,long now,int lifetime) {
            return count==0 || now-time>lifetime ? "" : kind+time+":"+first+(count>1?"x"+count:"");
        }
    }

    static Map<BlockPos,String> snapshot(long now,int lifetime) {
        var trace=current;
        if (trace==null) return Map.of();
        var result=new HashMap<BlockPos,String>();
        synchronized (trace) {
            trace.nodes.forEach((pos,node)->{
                String n=node.notifications.label("N",now,lifetime);
                String w=node.writes.label("W",now,lifetime);
                if (!n.isEmpty() || !w.isEmpty()) result.put(pos,n.isEmpty()?w:w.isEmpty()?n:n+" "+w);
            });
        }
        return result;
    }
}
