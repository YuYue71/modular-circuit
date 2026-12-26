package tw.yuyue.modularcircuit.visual;

import java.util.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.Ownable;
import net.minecraft.entity.Tameable;
import net.minecraft.entity.passive.AbstractHorseEntity;
import net.minecraft.entity.player.PlayerEntity;
import tw.yuyue.modularcircuit.mixin.ItemEntityAccessor;
import tw.yuyue.modularcircuit.play.LocalServer;

/**
 * Owner UUIDs the client never receives, read from the server entities of the integrated server (singleplayer or
 * LAN host): the thrower of a dropped item (ItemEntity.throwerUuid), the owner of a horse (AbstractHorseEntity keeps
 * ownerUuid on the server only in 1.20.4) and the player owner of other Ownable entities. On a remote server this
 * stays empty and the labels fall back to what the client holds.
 *
 * Threading: request() runs on the client thread and posts one job to the server thread, which only reads; the
 * answer comes back through MinecraftClient.execute and is dropped when the world changed meanwhile. One job at a time.
 * Depends on: LocalServer.integrated, ItemEntityAccessor. Used by: EntityIds.
 */
final class ServerOwners {
    /** Ticks before an entity without an owner is asked again, since a horse can be tamed later. */
    private static final int RECHECK = 100;
    private final Map<Integer, UUID> owners = new HashMap<>();
    private final Map<Integer, Integer> asked = new HashMap<>();
    private boolean pending;
    private int generation, clock;

    UUID owner(int id) { return owners.get(id); }

    void clear() {
        owners.clear();
        asked.clear();
        generation++;
        pending = false;
    }

    /** Whether the server knows something the client does not for this entity. */
    static boolean relevant(Entity e) {
        // Pets (Tameable) sync their owner uuid to the client already.
        return e instanceof ItemEntity || e instanceof AbstractHorseEntity || e instanceof Ownable && !(e instanceof Tameable);
    }

    /** The owner uuid of a server entity, or null. Server thread only. */
    private static UUID ownerOf(Entity e) {
        if (e instanceof ItemEntity item) return ((ItemEntityAccessor) item).modularCircuit$thrower();
        if (e instanceof AbstractHorseEntity horse) return horse.getOwnerUuid();
        if (e instanceof Tameable pet) return pet.getOwnerUuid();
        if (e instanceof Ownable ownable && ownable.getOwner() instanceof PlayerEntity player) return player.getUuid();
        return null;
    }

    /** Client thread, once per tick: asks the server about the listed entities not asked recently, and forgets gone ones. */
    void request(ClientWorld world, Collection<Integer> ids) {
        clock++;
        var server = LocalServer.integrated();
        if (server == null) return;
        if (clock % 200 == 0) {
            asked.keySet().retainAll(ids);
            owners.keySet().retainAll(ids);
        }
        if (pending) return;
        var wanted = new ArrayList<Integer>();
        for (int id : ids) {
            Integer at = asked.get(id);
            if (at == null || !owners.containsKey(id) && clock - at >= RECHECK) wanted.add(id);
        }
        if (wanted.isEmpty()) return;
        int token = generation, now = clock;
        pending = true;
        var dimension = world.getRegistryKey();
        server.execute(() -> {
            var found = new HashMap<Integer, UUID>();
            var level = server.getWorld(dimension);
            if (level != null) for (int id : wanted) {
                var uuid = level.getEntityById(id) == null ? null : ownerOf(level.getEntityById(id));
                if (uuid != null) found.put(id, uuid);
            }
            MinecraftClient.getInstance().execute(() -> {
                if (token != generation) return;
                owners.putAll(found);
                for (int id : wanted) asked.put(id, now);
                pending = false;
            });
        });
    }
}
