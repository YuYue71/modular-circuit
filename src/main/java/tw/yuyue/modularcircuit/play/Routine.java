package tw.yuyue.modularcircuit.play;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.multiplayer.ConnectScreen;
import net.minecraft.client.gui.screen.multiplayer.MultiplayerScreen;
import net.minecraft.client.network.ServerAddress;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.text.TranslatableTextContent;
import net.minecraft.util.Hand;
import net.minecraft.util.math.*;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.control.Control;
import static tw.yuyue.modularcircuit.api.Setting.*;

/**
 * 1.6.2 routine and connection features (2.0 release).
 * Connection features never fight the player: Auto Reconnect only waits on the disconnect screen and leaving
 * it cancels the countdown; bans, whitelist refusals, kicks and Auto Log never reconnect.
 * Effect timers run on the server, so Potion Saver works only on the integrated server (LocalServer).
 * Timing settings are milliseconds (2.0); Auto Reconnect and Anti AFK follow the system clock.
 * Depends on: Act, Control, Pace (Anti AFK), LocalServer (Potion Saver), Notebot (registered here);
 * mixins PortalScreenMixin, TimeUpdateMixin, DisconnectScreenMixin.
 * Hooks: ModularCircuit calls joined() and disconnected(); DisconnectScreenMixin calls disconnectScreen().
 */
public final class Routine {
    private Routine() {}
    static Portals portals;
    static TickMonitor ticks;
    static ConnectionDiag diag;
    private static ServerInfo lastServer;
    private static long joinedAt;
    /** Set by Auto Log so the following disconnect screen never reconnects. */
    static boolean leftOnPurpose;

    public static void register(FeatureRegistrar r) {
        // Before Auto Reconnect's own listener, which needs Disconnect.shown already set for the same screen.
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> screenInit(screen));
        r.register(new AutoReconnect());
        r.register(new AutoLog());
        r.register(new TickMonitor());
        r.register(new ConnectionDiag());
        r.register(new Portals());
        r.register(new AntiAfk());
        r.register(new PotionSaver());
        var notebot = new Notebot();
        notebot.registrar = r;
        r.register(notebot);
        r.register(notebot.keyboard);
        r.register(notebot.stage);
        r.register(notebot.stage.build);
        r.register(notebot.stage.here);
        r.register(notebot.stage.clear);
    }

    // ---- hooks --------------------------------------------------------------------------------------------

    public static void joined(MinecraftClient client) {
        lastServer = client.getCurrentServerEntry();
        joinedAt = System.currentTimeMillis();
        leftOnPurpose = false;
        TickMonitor.reset();
        if (diag != null) diag.joined();
    }

    public static void disconnected() {
        if (diag != null) diag.disconnected();
    }

    public static boolean keepScreens() { return portals != null; }

    public static void timeUpdate(long worldTime) { TickMonitor.sample(worldTime); }

    /** Key of a disconnect reason when it is a translatable text, else its plain string. */
    static String reasonKey(Text reason) {
        if (reason == null) return "";
        return reason.getContent() instanceof TranslatableTextContent t ? t.getKey() : reason.getString();
    }

    /**
     * The last disconnect screen vanilla built, with its reason, and the screen that shows it. Another mod may
     * replace that screen from inside its init (TweakMyClient sets its own Screen subclass, not a
     * DisconnectedScreen), so Auto Reconnect and Connection Diagnostics follow the shown screen instead of
     * testing the current screen's class.
     */
    static final class Disconnect {
        final Text reason;
        Screen shown;
        Disconnect(Text reason) { this.reason = reason; }
    }
    private static Disconnect lastDisconnect;

    /** DisconnectScreenMixin, client thread: every DisconnectedScreen, including one a failed connect attempt opens. */
    public static void disconnectScreen(Text reason) { lastDisconnect = new Disconnect(reason); }

    /** ScreenEvents.AFTER_INIT: the first screen set up after the disconnect screen was built is the one shown for it. */
    private static void screenInit(Screen screen) {
        var d = lastDisconnect;
        if (d != null && d.shown == null && !(screen instanceof ConnectScreen)) d.shown = screen;
    }

    /** The last disconnect while its screen is the current one; null once the player left it or a connect runs. */
    static Disconnect showing(MinecraftClient client) {
        var d = lastDisconnect;
        return d != null && d.shown != null && client.currentScreen == d.shown && client.world == null ? d : null;
    }

    // ---- auto reconnect -----------------------------------------------------------------------------------

    static final class AutoReconnect implements ToggleFeature {
        private static final List<String> NEVER = List.of("banned", "not_whitelisted", "kicked", "duplicate_login", "banned_ip");
        private final Setting<Integer> delay = millis("delay_ms", 5000, 1000, 120000).seconds("delay");
        private final Setting<Integer> attempts = integer("attempts", 5, 1, 50);
        private Disconnect watching;
        private int tries;
        /** Whether a reconnect countdown runs, and the System.nanoTime at which it ends. */
        private boolean counting;
        private long due;
        private String state = "";
        /** The screen callback outlives a disable, so it checks this. */
        private boolean on;

        AutoReconnect() {
            ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
                // The disconnect screen as shown, which may be another mod's replacement (see Disconnect).
                var d = lastDisconnect;
                if (d != null && screen == d.shown) ScreenEvents.afterRender(screen).register((s, ctx, mx, my, delta) -> draw(ctx, w));
            });
        }
        public String id() { return "auto_reconnect"; }
        public String category() { return "other"; }
        public String subcategory() { return "system"; }
        public List<Setting<?>> settings() { return List.of(delay, attempts); }
        public void onEnable() { on = true; }
        public void onDisable() { on = false; counting = false; watching = null; }

        public void tick() {
            var client = MinecraftClient.getInstance();
            var shown = showing(client);
            if (shown == null) {
                watching = null;
                counting = false;
                if (client.world != null) tries = 0;
                return;
            }
            if (shown != watching) {
                watching = shown;
                String key = reasonKey(shown.reason).toLowerCase(Locale.ROOT);
                boolean never = leftOnPurpose || lastServer == null || NEVER.stream().anyMatch(key::contains);
                if (never) { state = leftOnPurpose ? "mc.ui.reconnect_skip_log" : "mc.ui.reconnect_skip"; counting = false; return; }
                if (tries >= attempts.get()) { state = "mc.ui.reconnect_gave_up"; counting = false; return; }
                counting = true;
                due = System.nanoTime() + delay.get() * 1_000_000L;
                state = "";
            }
            // nanoTime may be negative or wrap, so compare by difference.
            if (!counting || System.nanoTime() - due < 0) return;
            counting = false;
            tries++;
            var info = lastServer;
            ConnectScreen.connect(new MultiplayerScreen(new TitleScreen()), client, ServerAddress.parse(info.address), info, false);
        }

        /** Whole seconds left in the countdown, rounded up so it never shows 0 before reconnecting. */
        private long secondsLeft() { return (Math.max(0, due - System.nanoTime()) + 999_999_999L) / 1_000_000_000L; }

        private void draw(DrawContext ctx, int width) {
            if (!on) return;
            var tr = MinecraftClient.getInstance().textRenderer;
            String text = counting ? I18n.translate("mc.ui.reconnect_in", secondsLeft(), tries + 1, attempts.get())
                    : state.isEmpty() ? "" : I18n.translate(state);
            if (!text.isEmpty()) ctx.drawCenteredTextWithShadow(tr, text, width / 2, 12, 0xFFFF55);
        }
    }

    // ---- auto log -----------------------------------------------------------------------------------------

    /** Leaves a multiplayer server when health drops low or a listed player comes near. Never in singleplayer. */
    static final class AutoLog implements ToggleFeature {
        private final Setting<Integer> health = integer("health", 6, 0, 19);
        private final Setting<Boolean> players = bool("players_near", false);
        private final Setting<Integer> range = integer("range", 24, 4, 128);
        private final Setting<String> ignore = string("ignore", "", 512);
        private final Setting<Boolean> totem = bool("no_totem_only", false);
        public String id() { return "auto_log"; }
        public String category() { return "other"; }
        public String subcategory() { return "system"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(health, totem, players, range, ignore); }
        public void tick() {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            if (player == null || client.isIntegratedServerRunning() || client.getNetworkHandler() == null || player.isCreative()) return;
            String why = null;
            boolean hasTotem = player.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING) || player.getMainHandStack().isOf(Items.TOTEM_OF_UNDYING);
            if (health.get() > 0 && player.getHealth() <= health.get() && !(totem.get() && hasTotem))
                why = I18n.translate("mc.ui.auto_log_health", String.format(Locale.ROOT, "%.1f", player.getHealth()));
            if (why == null && players.get()) {
                var skip = new HashSet<String>();
                for (String n : ignore.get().split(",")) if (!n.isBlank()) skip.add(n.trim().toLowerCase(Locale.ROOT));
                for (PlayerEntity other : client.world.getPlayers()) {
                    if (other == player || skip.contains(other.getGameProfile().getName().toLowerCase(Locale.ROOT))) continue;
                    if (other.squaredDistanceTo(player) <= range.get() * range.get()) {
                        why = I18n.translate("mc.ui.auto_log_player", other.getGameProfile().getName());
                        break;
                    }
                }
            }
            if (why == null) return;
            leftOnPurpose = true;
            client.getNetworkHandler().getConnection().disconnect(Text.translatable("mc.ui.auto_log_reason", why));
        }
    }

    // ---- tick monitor -------------------------------------------------------------------------------------

    /** Estimates server TPS from world time packets and shows ping and how long the server has been silent. */
    static final class TickMonitor implements ToggleFeature, HudRenderer {
        private static final double[] TPS = new double[8];
        private static int count, next;
        private static long lastNanos, lastTime;
        private final Setting<String> side = choice("side", "top_right", "top_left", "top_right");
        private final Setting<Integer> warn = integer("warn_below", 15, 1, 20);
        public String id() { return "tick_monitor"; }
        public String category() { return "other"; }
        public String subcategory() { return "system"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(side, warn); }
        public void onEnable() { ticks = this; }
        public void onDisable() { if (ticks == this) ticks = null; }

        static void reset() { count = 0; next = 0; lastNanos = 0; }

        static void sample(long worldTime) {
            long now = System.nanoTime();
            if (lastNanos != 0) {
                double seconds = (now - lastNanos) / 1e9;
                long dt = worldTime - lastTime;
                // Skips /time set jumps and frozen daylight cycles that would give nonsense values.
                if (seconds > .2 && dt > 0 && dt < 200) {
                    TPS[next] = Math.min(20, dt / seconds);
                    next = (next + 1) % TPS.length;
                    count = Math.min(TPS.length, count + 1);
                }
            }
            lastNanos = now;
            lastTime = worldTime;
        }

        static double tps() {
            if (count == 0) return -1;
            double sum = 0;
            for (int i = 0; i < count; i++) sum += TPS[i];
            return sum / count;
        }

        static double silence() { return lastNanos == 0 ? 0 : (System.nanoTime() - lastNanos) / 1e9; }

        static int ping() {
            var client = MinecraftClient.getInstance();
            if (client.getNetworkHandler() == null || client.player == null) return -1;
            var entry = client.getNetworkHandler().getPlayerListEntry(client.player.getUuid());
            return entry == null ? -1 : entry.getLatency();
        }

        public void renderHud(DrawContext ctx, float delta) {
            var client = MinecraftClient.getInstance();
            if (client.options.hudHidden || client.player == null) return;
            double tps = tps(), quiet = silence();
            String text = I18n.translate("mc.ui.tick_hud", tps < 0 ? "--" : String.format(Locale.ROOT, "%.1f", tps), ping() < 0 ? "--" : ping());
            if (quiet > 3) text += "  " + I18n.translate("mc.ui.tick_silent", (int) quiet);
            // Vanilla red and green (2.2), like the rest of the interface.
            int color = quiet > 3 || tps >= 0 && tps < warn.get() ? 0xFF5555 : 0x55FF55;
            int w = client.textRenderer.getWidth(text);
            int x = side.get().equals("top_left") ? 4 : ctx.getScaledWindowWidth() - w - 4;
            ctx.fill(x - 2, 2, x + w + 2, 13, 0x80050609);
            ctx.drawText(client.textRenderer, text, x, 4, color, true);
        }
    }

    // ---- connection diagnostics ---------------------------------------------------------------------------

    /** Appends each disconnect with its reason and the link state before it to config/modular_circuit/connection.log. */
    static final class ConnectionDiag implements ToggleFeature {
        private final Setting<Boolean> report = bool("report_on_join", true);
        private String pending;
        private double lastTps = -1;
        private int lastPing = -1;
        public String id() { return "connection_diag"; }
        public String category() { return "other"; }
        public String subcategory() { return "system"; }
        public List<Setting<?>> settings() { return List.of(report); }
        public void onEnable() { diag = this; }
        public void onDisable() { if (diag == this) diag = null; }

        static Path file() { return FabricLoader.getInstance().getConfigDir().resolve("modular_circuit").resolve("connection.log"); }

        public void tick() {
            var client = MinecraftClient.getInstance();
            if (client.world != null) { lastTps = TickMonitor.tps(); lastPing = TickMonitor.ping(); }
            var shown = showing(client);
            if (pending != null && shown != null) {
                var reason = shown.reason;
                write(pending + " reason=\"" + (reason == null ? "" : reason.getString().replace('\n', ' ')) + "\" key=" + reasonKey(reason));
                pending = null;
            } else if (pending != null && client.currentScreen instanceof TitleScreen || pending != null && client.currentScreen instanceof MultiplayerScreen) {
                write(pending + " reason=\"left\"");
                pending = null;
            }
        }

        void disconnected() {
            var server = lastServer == null ? "singleplayer" : lastServer.address;
            long minutes = joinedAt == 0 ? 0 : (System.currentTimeMillis() - joinedAt) / 60000;
            pending = LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME) + " server=" + server + " session=" + minutes + "min"
                    + " tps=" + (lastTps < 0 ? "?" : String.format(Locale.ROOT, "%.1f", lastTps)) + " ping=" + lastPing
                    + " silent=" + String.format(Locale.ROOT, "%.1f", TickMonitor.silence()) + "s";
        }

        void joined() {
            if (!report.get()) return;
            try {
                if (!Files.exists(file())) return;
                var lines = Files.readAllLines(file(), StandardCharsets.UTF_8);
                if (!lines.isEmpty()) {
                    String last = lines.get(lines.size() - 1);
                    int at = last.indexOf("reason=");
                    if (at >= 0) Act.tell("mc.ui.diag_last", last.substring(at + 7));
                }
            } catch (Exception ignored) {}
        }

        private void write(String line) {
            try {
                Files.createDirectories(file().getParent());
                // Keeps the log small: the newest 500 lines.
                var lines = Files.exists(file()) ? new ArrayList<>(Files.readAllLines(file(), StandardCharsets.UTF_8)) : new ArrayList<String>();
                lines.add(line);
                while (lines.size() > 500) lines.remove(0);
                Files.write(file(), lines, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            } catch (Exception e) {
                org.slf4j.LoggerFactory.getLogger("Modular Circuit").warn("Connection log not written", e);
            }
        }
    }

    // ---- portals ------------------------------------------------------------------------------------------

    static final class Portals implements ToggleFeature {
        public String id() { return "portals"; }
        public String category() { return "other"; }
        public String subcategory() { return "survival"; }
        public void onEnable() { portals = this; }
        public void onDisable() { if (portals == this) portals = null; }
    }

    // ---- anti afk -----------------------------------------------------------------------------------------

    /**
     * After a quiet period with no input, swings, jumps or turns a little, then again after each further
     * period; any input resets the timer. The period follows the system clock like the server's own idle
     * timer, so a lagging client does not stretch it.
     */
    static final class AntiAfk implements ToggleFeature {
        private final Setting<Integer> idle = millis("idle_ms", 60000, 10000, 900000).seconds("idle_seconds");
        private final Setting<Boolean> swing = bool("swing", true), jump = bool("jump", false), turn = bool("turn", true);
        private final Pace quiet = new Pace();
        private float yaw, pitch;
        private boolean flip;
        public String id() { return "anti_afk"; }
        public String category() { return "other"; }
        public String subcategory() { return "system"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(idle, swing, jump, turn); }
        public void onEnable() { quiet.restart(idle.get()); }
        public void tick() {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            if (player == null) return;
            var o = client.options;
            boolean input = o.forwardKey.isPressed() || o.backKey.isPressed() || o.leftKey.isPressed() || o.rightKey.isPressed()
                    || o.jumpKey.isPressed() || o.attackKey.isPressed() || o.useKey.isPressed() || o.sneakKey.isPressed()
                    || Math.abs(player.getYaw() - yaw) > 1.5 || Math.abs(player.getPitch() - pitch) > 1.5;
            if (input) quiet.restart(idle.get());
            else if (quiet.ready(idle.get())) {
                if (swing.get()) player.swingHand(Hand.MAIN_HAND);
                if (jump.get() && player.isOnGround()) player.jump();
                if (turn.get() && Control.claim(id(), Control.Input.ROTATION)) {
                    player.setYaw(player.getYaw() + (flip ? 1 : -1));
                    flip = !flip;
                    Control.release(id());
                }
            }
            yaw = player.getYaw();
            pitch = player.getPitch();
        }
        public void onDisable() { Control.release(id()); }
    }

    // ---- potion saver -------------------------------------------------------------------------------------

    /**
     * Keeps the timers of beneficial effects from running down while the player stands still (LocalServer.saved
     * decides which: not harmful, beacon or infinite ones). Effects tick on the server every tick whatever the
     * client sends, so this only works on the integrated server (singleplayer or a hosted LAN world) through
     * LocalServer; on other servers it says so once and does nothing.
     */
    static final class PotionSaver implements ToggleFeature {
        private boolean warned;
        public String id() { return "potion_saver"; }
        public String category() { return "other"; }
        public String subcategory() { return "survival"; }
        public boolean requiresWorld() { return true; }
        public void tick() {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            if (player == null) { LocalServer.saveEffects(false); return; }
            if (!LocalServer.available()) {
                if (!warned) { warned = true; Act.tell("mc.ui.singleplayer_only"); }
                LocalServer.saveEffects(false);
                return;
            }
            warned = false;
            boolean still = player.isOnGround() && player.getVelocity().horizontalLengthSquared() < 1e-6
                    && !player.handSwinging && !player.isUsingItem() && client.options.forwardKey.isPressed() == false
                    && !client.options.backKey.isPressed() && !client.options.leftKey.isPressed() && !client.options.rightKey.isPressed()
                    && !client.options.jumpKey.isPressed();
            LocalServer.saveEffects(still);
        }
        public void onDisable() { warned = false; LocalServer.saveEffects(false); }
    }
}
