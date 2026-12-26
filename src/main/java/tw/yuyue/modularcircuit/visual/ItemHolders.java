package tw.yuyue.modularcircuit.visual;

import java.util.*;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.Vec3d;

/**
 * Remembers who last held each dropped item, for the thrower line of entity info. The thrower is server-only data,
 * so on a remote server the client infers it when the item entity appears: PlayerEntity.dropItem creates the item
 * at the player's x and z with y = eyeY - 0.3 (a Q or inventory drop, and a death drop, since the dead player held
 * the stack). The item is matched to the player standing there, from that player's last position the server sent
 * (Entity.getTrackedPosition); the local player is known exactly. The match is stored per entity id and cleared
 * with the entity or when the connection ends.
 * Risks: a guess, not server data. An item that merely enters tracking range right next to a player at chest
 * height can be credited to that player; two players standing on one spot are told apart only by distance.
 * Depends on: Fabric ClientEntityEvents and ClientPlayConnectionEvents. Used by: EntityIds.
 */
final class ItemHolders {
    private ItemHolders() {}
    /** Horizontal reach and vertical tolerance of the spawn match, in blocks. */
    static final double HORIZONTAL = .5, VERTICAL = .5;
    private static final Map<Integer, UUID> holders = new HashMap<>();
    private static boolean installed;

    /** A player that may have dropped an item: where he stood (feet) and how high his eyes were above that. */
    record Candidate(UUID id, double x, double y, double z, double eye) {}

    /** Registers the listeners once, from client init or the first overlay construction. */
    static void install() {
        if (installed) return;
        installed = true;
        ClientEntityEvents.ENTITY_LOAD.register((entity, world) -> {
            if (!(entity instanceof ItemEntity item)) return;
            var found = match(item.getX(), item.getY(), item.getZ(), candidates());
            if (found != null) holders.put(item.getId(), found);
        });
        ClientEntityEvents.ENTITY_UNLOAD.register((entity, world) -> { if (entity instanceof ItemEntity) holders.remove(entity.getId()); });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> holders.clear());
    }

    /** The last holder matched for an entity id, or null when unknown. */
    static UUID holder(int id) { return holders.get(id); }

    /**
     * The candidate whose drop point lies closest (horizontally) to the item, within HORIZONTAL blocks in x/z and
     * VERTICAL blocks of eyeY - 0.3; null when none does. Ties on distance keep the first candidate.
     */
    static UUID match(double x, double y, double z, List<Candidate> candidates) {
        UUID best = null;
        double bestDistance = Double.MAX_VALUE;
        for (var c : candidates) {
            double dx = x - c.x, dz = z - c.z;
            double horizontal = Math.sqrt(dx * dx + dz * dz);
            if (horizontal > HORIZONTAL || Math.abs(y - (c.y + c.eye - .3)) >= VERTICAL) continue;
            if (horizontal < bestDistance) { bestDistance = horizontal; best = c.id; }
        }
        return best;
    }

    /**
     * Players near the spawn: others at their last server position (the vanilla tracked position, read through
     * TrackedPosition.subtract(ZERO) = -position); the local player at both its current and its previous tick
     * position, since the server dropped the item up to a few ticks ago.
     */
    private static List<Candidate> candidates() {
        var client = MinecraftClient.getInstance();
        var list = new ArrayList<Candidate>();
        if (client.world == null) return list;
        for (PlayerEntity player : client.world.getPlayers()) {
            double eye = player.getEyeHeight(player.getPose());
            if (player == client.player) {
                list.add(new Candidate(player.getUuid(), player.getX(), player.getY(), player.getZ(), eye));
                list.add(new Candidate(player.getUuid(), player.prevX, player.prevY, player.prevZ, eye));
            } else {
                Vec3d tracked = Vec3d.ZERO.subtract(player.getTrackedPosition().subtract(Vec3d.ZERO));
                list.add(new Candidate(player.getUuid(), tracked.x, tracked.y, tracked.z, eye));
            }
        }
        return list;
    }
}
