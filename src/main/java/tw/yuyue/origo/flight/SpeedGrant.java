package tw.yuyue.origo.flight;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.util.Identifier;

/**
 * The speed a multiplayer server lets this client fly at (user decision 2026-12-31): a server running High Speed
 * Chunk Guard 1.1.0 or later with client-speed-limit set sends it on CHANNEL, and FireworkBoost then uses it in that
 * server's world in place of the multiplayer limit (server_cap, Mach 1 by default). Without it nothing changes, so
 * Origo still needs nothing on the server. It is not a way around the server's checks: the server decides, and it
 * only grants where it parks a fast player itself (its movement check no longer runs for a parked player), so the
 * player is not pulled back.
 * Wire format, version 1: a VarInt format version, then a double: above 0 and finite the speed in blocks per second,
 * +Infinity for no limit, anything else for none (the server takes a grant back this way). A later version may only
 * append fields, so any version from 1 on is read the same.
 * Registering the receiver also tells the server, through vanilla's channel registration, that this client listens.
 * Threads: the packet is read on the network thread and the value read on the client thread, so one volatile field;
 * a new connection and a disconnect clear it, so a grant never carries over to another server.
 * Depends on: Fabric networking API. Used by: FireworkBoost.
 */
final class SpeedGrant {
    private SpeedGrant() {}

    /** The channel High Speed Chunk Guard sends on; its mod id is the namespace. */
    static final Identifier CHANNEL = new Identifier("highspeedchunkguard", "speed_limit");

    /** Blocks per second granted, +Infinity for no limit, NaN for none. */
    private static volatile double grant = Double.NaN;
    private static boolean registered;

    /** Once, from ElytraExperience.register: the receiver and the resets. Client thread. */
    static void register() {
        if (registered) return;
        registered = true;
        ClientPlayNetworking.registerGlobalReceiver(CHANNEL, (client, handler, buf, sender) -> {
            // Risk: the bytes come from the server; a short or broken packet is ignored, never thrown out of here.
            try {
                int version = buf.readVarInt();
                if (version < 1 || buf.readableBytes() < Double.BYTES) return;
                double value = buf.readDouble();
                grant = value > 0 ? value : Double.NaN;
            } catch (RuntimeException e) {
                // Keep the grant as it was.
            }
        });
        // INIT comes before any play packet of the new connection, so a grant sent right at join survives it.
        ClientPlayConnectionEvents.INIT.register((handler, client) -> grant = Double.NaN);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> grant = Double.NaN);
    }

    /** The speed granted in blocks per second: +Infinity for no limit, NaN when the server granted none. */
    static double get() { return grant; }
}
