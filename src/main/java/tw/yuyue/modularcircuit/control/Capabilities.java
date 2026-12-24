package tw.yuyue.modularcircuit.control;

import java.util.*;
import net.fabricmc.fabric.api.client.networking.v1.*;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.MinecraftClient;
import tw.yuyue.modularcircuit.net.Protocol;

/**
 * Client view of what the host granted. Empty until the host answers, so a vanilla
 * server or a missing server component leaves every two-sided feature on vanilla behavior.
 */
public final class Capabilities {
    private static final Set<String> GRANTED = new HashSet<>();
    private static final Map<String, String> SENT = new HashMap<>();
    private static boolean answered;

    private Capabilities() {}

    public static void install() {
        ClientPlayNetworking.registerGlobalReceiver(Protocol.CAPS, (client, handler, buf, sender) -> {
            int version = buf.readVarInt();
            int n = Math.min(buf.readVarInt(), 32);
            var caps = new HashSet<String>();
            for (int i = 0; i < n; i++) caps.add(buf.readString(32));
            client.execute(() -> {
                GRANTED.clear();
                if (version == Protocol.VERSION) GRANTED.addAll(caps);
                answered = true;
                SENT.clear();
            });
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(Capabilities::reset));
    }

    public static void reset() { GRANTED.clear(); SENT.clear(); answered = false; }
    public static boolean answered() { return answered; }
    public static boolean has(String cap) { return GRANTED.contains(cap); }
    public static Set<String> granted() { return Set.copyOf(GRANTED); }

    /** Sends only on change. Returns whether the host is reachable and granted the capability. */
    public static boolean request(String cap, boolean on, double value) {
        if (MinecraftClient.getInstance().getNetworkHandler() == null || !ClientPlayNetworking.canSend(Protocol.STATE)) return false;
        if (on && !has(cap)) return false;
        String key = on + ":" + value;
        if (!key.equals(SENT.get(cap))) {
            var buf = PacketByteBufs.create();
            buf.writeVarInt(Protocol.VERSION);
            buf.writeString(cap);
            buf.writeBoolean(on);
            buf.writeDouble(value);
            ClientPlayNetworking.send(Protocol.STATE, buf);
            SENT.put(cap, key);
        }
        return true;
    }
}
