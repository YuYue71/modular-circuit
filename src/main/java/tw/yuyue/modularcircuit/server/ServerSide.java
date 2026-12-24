package tw.yuyue.modularcircuit.server;

import com.google.gson.*;
import java.nio.file.*;
import java.util.*;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.networking.v1.*;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.entity.player.PlayerAbilities;
import net.minecraft.item.Items;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import org.slf4j.LoggerFactory;
import tw.yuyue.modularcircuit.net.Hooks;
import tw.yuyue.modularcircuit.net.Protocol;

/**
 * Host-side capabilities. Runs on the integrated server of the client JAR and in the optional
 * server JAR. Nothing is granted unless the host allows it. Without this component the client stays vanilla.
 */
public final class ServerSide implements ModInitializer {
    private record State(boolean on, double value) {}
    private static final Map<UUID, Map<String, State>> STATES = new HashMap<>();
    private static final Map<String, String> RULES = new LinkedHashMap<>();
    private static boolean installed;

    @Override public void onInitialize() { install(); }

    public static synchronized void install() {
        if (installed) return;
        installed = true;
        loadRules();
        Hooks.serverDryRiptide = p -> p instanceof ServerPlayerEntity s && active(s, "dry_riptide");
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> sendCaps(handler.player));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            var player = handler.player;
            server.execute(() -> STATES.remove(player.getUuid()));
        });
        ServerPlayNetworking.registerGlobalReceiver(Protocol.STATE, (server, player, handler, buf, sender) -> {
            int version = buf.readVarInt();
            String cap = buf.readString(32);
            boolean on = buf.readBoolean();
            double value = buf.readDouble();
            server.execute(() -> apply(server, player, version, cap, on, value));
        });
    }

    private static void loadRules() {
        for (String cap : Protocol.CAPABILITIES) RULES.put(cap, "op");
        Path file = FabricLoader.getInstance().getConfigDir().resolve("modular_circuit/server.json");
        try {
            if (Files.exists(file)) {
                var json = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                for (String cap : Protocol.CAPABILITIES)
                    if (json.get(cap) instanceof JsonPrimitive p && Set.of("all", "op", "off").contains(p.getAsString()))
                        RULES.put(cap, p.getAsString());
            } else {
                Files.createDirectories(file.getParent());
                var json = new JsonObject();
                RULES.forEach(json::addProperty);
                Files.writeString(file, new GsonBuilder().setPrettyPrinting().create().toJson(json));
            }
        } catch (Exception e) {
            LoggerFactory.getLogger("Modular Circuit").warn("Server capability rules unreadable, using op only", e);
        }
    }

    /** The integrated server host always qualifies. Others follow server.json: all, op (level 2) or off. */
    public static boolean allowed(ServerPlayerEntity player, String cap) {
        MinecraftServer server = player.getServer();
        if (server == null || !RULES.containsKey(cap)) return false;
        if (!server.isDedicated() && server.isHost(player.getGameProfile())) return true;
        return switch (RULES.get(cap)) {
            case "all" -> true;
            case "op" -> player.hasPermissionLevel(2);
            default -> false;
        };
    }

    public static boolean active(ServerPlayerEntity player, String cap) {
        var state = STATES.getOrDefault(player.getUuid(), Map.of()).get(cap);
        return state != null && state.on && allowed(player, cap);
    }

    public static double value(ServerPlayerEntity player, String cap, double fallback) {
        var state = STATES.getOrDefault(player.getUuid(), Map.of()).get(cap);
        return state == null ? fallback : state.value;
    }

    private static void sendCaps(ServerPlayerEntity player) {
        if (!ServerPlayNetworking.canSend(player, Protocol.CAPS)) return;
        var buf = PacketByteBufs.create();
        buf.writeVarInt(Protocol.VERSION);
        var granted = Protocol.CAPABILITIES.stream().filter(c -> allowed(player, c)).toList();
        buf.writeVarInt(granted.size());
        granted.forEach(buf::writeString);
        ServerPlayNetworking.send(player, Protocol.CAPS, buf);
    }

    private static void apply(MinecraftServer server, ServerPlayerEntity player, int version, String cap, boolean on, double value) {
        if (version != Protocol.VERSION || !Protocol.CAPABILITIES.contains(cap)) return;
        if (on && !allowed(player, cap)) { sendCaps(player); return; }
        STATES.computeIfAbsent(player.getUuid(), k -> new HashMap<>()).put(cap, new State(on, value));
        if (cap.equals("flight")) flight(player, on, value);
    }

    private static void flight(ServerPlayerEntity player, boolean on, double speed) {
        PlayerAbilities abilities = player.getAbilities();
        boolean native_ = player.isCreative() || player.isSpectator();
        if (on) {
            abilities.allowFlying = true;
            abilities.setFlySpeed((float) Math.max(.01, Math.min(.2, speed)));
        } else {
            abilities.allowFlying = native_;
            if (!native_) abilities.flying = false;
            abilities.setFlySpeed(.05f);
        }
        player.sendAbilitiesUpdate();
    }

    /** Cooldown after a dry riptide release so a held trident cannot chain launches. */
    public static void riptideReleased(ServerPlayerEntity player) {
        if (player.isTouchingWaterOrRain() || !active(player, "dry_riptide")) return;
        int ticks = (int) Math.max(0, Math.min(200, value(player, "dry_riptide", 10)));
        if (ticks > 0) player.getItemCooldownManager().set(Items.TRIDENT, ticks);
    }
}
