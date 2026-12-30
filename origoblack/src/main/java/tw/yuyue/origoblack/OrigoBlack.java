package tw.yuyue.origoblack;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import org.slf4j.LoggerFactory;
import tw.yuyue.origo.api.*;
import tw.yuyue.origoblack.play.*;

/**
 * OrigoBlack, the optional add-on of Origo: its features, its tab, the permission restriction that guards them, and the
 * unlock of Origo's balance values (user decision 2026-12-30: tuned only with this add-on, defaults without it).
 * The restriction (user decision, 4.0.0): while it is on, the add-on's features are
 * held back below permission level 2 (the level of commands such as /gamemode); anyone may turn it off or on again
 * with /origo restrict off|on, and the choice is kept in config/origo/origoblack.json. It starts on.
 * Depends on: Origo's add-on API (OrigoHost), Fabric client commands, the play classes of this mod.
 * Called by: Origo at start through the "origo" entrypoint.
 */
public final class OrigoBlack implements OrigoAddon {
    /** The add-on's tab and its display order: runs of related features, drawn with a small gap between runs. */
    private static final List<List<String>> ORDER = List.of(
            List.of("client_timer", "auto_log"),
            List.of("hitboxes", "kill_aura", "criticals", "bow_aimbot", "crystal_aura", "bed_aura", "anchor_aura"),
            List.of("flight", "elytra_cruise", "trident_boost", "no_fall", "velocity", "speed", "high_jump", "spider", "step",
                    "water_walk", "no_slow", "fluid_free", "blink"),
            List.of("scaffold", "fast_use", "reach", "ghost_hand", "speed_mine"),
            List.of("anti_hunger", "potion_saver"));
    private static final String TAB = "cheat";

    /** Every feature this add-on registered, by identity, for the withhold test. */
    private final Set<Feature> ours = Collections.newSetFromMap(new IdentityHashMap<>());
    private boolean restricted = true, permitted;
    private OrigoHost host;

    @Override
    public void register(OrigoHost host) {
        this.host = host;
        restricted = loadRestricted();
        FeatureRegistrar origo = host.features();
        // Delegates everything to Origo's registrar and only notes which features are this add-on's.
        FeatureRegistrar r = new FeatureRegistrar() {
            public void register(Feature f) { ours.add(f); origo.register(f); }
            public void setEnabled(Feature f, boolean on) { origo.setEnabled(f, on); }
            public boolean enabled(Feature f) { return origo.enabled(f); }
            public String key(Feature f) { return origo.key(f); }
            public int[] place(String panel) { return origo.place(panel); }
            public void setPlace(String panel, int[] at) { origo.setPlace(panel, at); }
            public int height(String panel) { return origo.height(panel); }
            public void setHeight(String panel, int height) { origo.setHeight(panel, height); }
        };
        Movement.register(r);
        Ground.register(r);
        Building.register(r);
        Mining.register(r);
        Routine.register(r);
        Combat.register(r);
        Traverse.register(r);
        Unhindered.register(r);
        ClientTimer.register(r);
        HostPerks.install();
        host.tab(TAB, ORDER);
        // Origo's balance values (such as the firework boost of the Elytra experience) are tuned only with this add-on.
        host.unlockTuning("OrigoBlack");
        host.withhold(f -> restricted && !permitted && ours.contains(f));
        host.onTick(this::tick);
        host.onDisconnect(Safety::reset);
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> dispatcher.register(literal("origo")
                .then(literal("restrict")
                        .executes(ctx -> { tell(ctx.getSource()); return 1; })
                        .then(literal("on").executes(ctx -> { set(ctx.getSource(), true); return 1; }))
                        .then(literal("off").executes(ctx -> { set(ctx.getSource(), false); return 1; })))));
    }

    /**
     * Every client tick, before the features tick: notes the permission level and keeps the add-on's own bookkeeping.
     * Without a player the level counts as below 2.
     */
    private void tick(MinecraftClient client) {
        boolean now = client.player != null && client.player.hasPermissionLevel(2);
        if (now != permitted) {
            permitted = now;
            host.regate();
        }
        Safety.tick(client);
        HostPerks.sync(client);
    }

    private void set(FabricClientCommandSource source, boolean on) {
        if (restricted != on) {
            restricted = on;
            saveRestricted(on);
            host.regate();
        }
        tell(source);
        if (!on) source.sendFeedback(Text.translatable("mc.ui.origoblack.restrict_warning").formatted(Formatting.GOLD));
    }

    private void tell(FabricClientCommandSource source) {
        source.sendFeedback(Text.translatable(restricted ? "mc.ui.origoblack.restrict_on" : "mc.ui.origoblack.restrict_off"));
    }

    private static Path file() { return FabricLoader.getInstance().getConfigDir().resolve("origo").resolve("origoblack.json"); }

    /** The saved restriction; on when the file is missing or unreadable, so a damaged file never lifts it. */
    private static boolean loadRestricted() {
        try {
            Path p = file();
            if (!Files.exists(p)) return true;
            JsonObject o = JsonParser.parseString(Files.readString(p, StandardCharsets.UTF_8)).getAsJsonObject();
            return !o.has("restricted") || o.get("restricted").getAsBoolean();
        } catch (Exception e) {
            LoggerFactory.getLogger("OrigoBlack").warn("Could not read the restriction setting; it stays on", e);
            return true;
        }
    }

    /** Writes the restriction through a temporary file, so a crash mid-write leaves the old file whole. */
    private static void saveRestricted(boolean on) {
        try {
            Path p = file();
            Files.createDirectories(p.getParent());
            var o = new JsonObject();
            o.addProperty("restricted", on);
            Path tmp = p.resolveSibling("origoblack.json.tmp");
            Files.writeString(tmp, o + "\n", StandardCharsets.UTF_8);
            Files.move(tmp, p, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception e) {
            LoggerFactory.getLogger("OrigoBlack").warn("Could not save the restriction setting", e);
        }
    }
}
