package tw.yuyue.origo.editor;

import java.util.ArrayDeque;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import org.jetbrains.annotations.Nullable;
import tw.yuyue.origo.play.LocalServer;

/**
 * Putting one existing entity on another in the entity data editor (user request: any entity, players and the player
 * themselves included, on either side): first the passenger is chosen, then what it rides, by the panel's buttons
 * or by the hotkey.
 * How: on the integrated server directly (LocalEntities), where a player can carry too; on another server with
 * /ride. A passenger that already rides something gets off first, since /ride refuses it otherwise. Vanilla's /ride
 * refuses a player as the vehicle; servers with a mod that lifts this take it, so it is sent all the same.
 * Whether it worked is read from this client's own copy of the world, which the server tells who rides whom. No
 * answer within WAIT_MS counts as refused, with the likely reason; the server's own words are in the chat.
 * Needs permission level 2, like the editor's other changes. One command per tick.
 * Depends on: LocalServer, LocalEntities. Used by: EntityDataSession (ticks it, buttons), EntityDataEditor (hotkey,
 * outline). Client thread only.
 */
final class EntityRiding {
    private static final long WAIT_MS = 3000;

    /** Where results are shown: the panel's foot line, and over the hotbar while the hotkey is used. */
    interface Report { void say(boolean bad, Text text); }

    /** The passenger chosen and not yet put on anything. */
    private @Nullable Entity passenger;

    /** A ride under way: vehicle null for getting off. */
    private record Going(Entity passenger, @Nullable Entity vehicle, @Nullable CompletableFuture<String> local, Report report, long until) {}

    private @Nullable Going going;
    private final ArrayDeque<String> commands = new ArrayDeque<>();

    @Nullable Entity passenger() { return passenger; }

    boolean busy() { return going != null; }

    void clear() {
        passenger = null;
        going = null;
        commands.clear();
    }

    void tick(MinecraftClient client) {
        if (passenger != null && (passenger.isRemoved() || passenger.getWorld() != client.world)) passenger = null;
        var g = going;
        if (g == null || client.player == null) return;
        if (!commands.isEmpty()) { client.player.networkHandler.sendChatCommand(commands.poll()); return; }
        if (g.passenger.getVehicle() == g.vehicle) {
            going = null;
            g.report.say(false, g.vehicle == null ? DataPanel.t("ride.off", g.passenger.getName()) : DataPanel.t("ride.on", g.passenger.getName(), g.vehicle.getName()));
            return;
        }
        String reason = g.local != null && g.local.isDone() ? g.local.join() : null;
        if (reason == null && Util.getMeasuringTimeMs() < g.until) return;
        going = null;
        if (reason == null) reason = g.vehicle instanceof PlayerEntity && g.local == null ? "refused_player" : "refused";
        g.report.say(true, DataPanel.t("ride." + reason));
    }

    /** The first step: who is going to ride. */
    void choose(Entity e, Report report) {
        if (!allowed(report)) return;
        passenger = e;
        report.say(false, DataPanel.t("ride.chosen", e.getName()));
    }

    void cancel(Report report) {
        passenger = null;
        report.say(false, DataPanel.t("ride.cancelled"));
    }

    /** The second step: puts the chosen passenger on this entity. */
    void mount(Entity vehicle, Report report) {
        var rider = passenger;
        if (rider == null || !allowed(report)) return;
        for (Entity e = vehicle; e != null; e = e.getVehicle()) if (e == rider) { report.say(true, DataPanel.t(e == vehicle ? "ride.itself" : "ride.loop")); return; }
        passenger = null;
        if (rider.getVehicle() == vehicle) { report.say(false, DataPanel.t("ride.on", rider.getName(), vehicle.getName())); return; }
        start(rider, vehicle, report);
    }

    /** Lets an entity off what it rides. */
    void off(Entity rider, Report report) {
        if (!allowed(report)) return;
        if (!rider.hasVehicle()) { report.say(true, DataPanel.t("ride.not_riding", rider.getName())); return; }
        if (passenger == rider) passenger = null;
        start(rider, null, report);
    }

    /**
     * The hotkey: the first press chooses the passenger, the second what it rides. Choosing the same one again lets
     * it off when it rides something, and otherwise takes the choice back.
     */
    void press(Entity target, Report report) {
        if (passenger == null) choose(target, report);
        else if (passenger != target) mount(target, report);
        else if (target.hasVehicle()) off(target, report);
        else cancel(report);
    }

    private boolean allowed(Report report) {
        var player = MinecraftClient.getInstance().player;
        if (player == null || !player.hasPermissionLevel(2)) { report.say(true, DataPanel.t("ride.permission")); return false; }
        if (going != null) { report.say(true, DataPanel.t("ride.busy")); return false; }
        return true;
    }

    private void start(Entity rider, @Nullable Entity vehicle, Report report) {
        var server = LocalServer.integrated();
        CompletableFuture<String> local = null;
        commands.clear();
        if (server != null) local = vehicle == null ? LocalEntities.dismount(server, rider.getUuid()) : LocalEntities.ride(server, rider.getUuid(), vehicle.getUuid());
        else {
            if (rider.hasVehicle()) commands.add("ride " + rider.getUuidAsString() + " dismount");
            if (vehicle != null) commands.add("ride " + rider.getUuidAsString() + " mount " + vehicle.getUuidAsString());
        }
        going = new Going(rider, vehicle, local, report, Util.getMeasuringTimeMs() + WAIT_MS);
    }
}
