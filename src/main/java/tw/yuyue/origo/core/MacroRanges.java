package tw.yuyue.origo.core;

import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.arguments.ArgumentType;
import java.util.*;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.command.CommandSource;
import net.minecraft.command.argument.BlockPosArgumentType;
import net.minecraft.command.argument.ColumnPosArgumentType;
import net.minecraft.command.argument.Vec2ArgumentType;
import net.minecraft.command.argument.Vec3ArgumentType;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.text.TextColor;
import net.minecraft.text.TranslatableTextContent;
import net.minecraft.util.Formatting;
import net.minecraft.util.Util;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameRules;
import tw.yuyue.origo.visual.Draw;

/**
 * Command ranges on the client (2.0). Resolves macro commands through the dispatcher of the current connection,
 * outlines the expected regions while a macro is edited, reviewed or confirmed, and after sending outlines them
 * again with the server's reply for a few seconds.
 * Replies: the server answers a player's command with system messages in order, ServerCommandSource.sendFeedback
 * (only while the sendCommandFeedback gamerule is on) and sendError (always, wrapped in red; CommandManager adds a
 * second "command.context.here" line after parse errors). They are read through Fabric ClientReceiveMessageEvents
 * and never changed or hidden. A command without a matching reply turns silent after REPLY_MS.
 * Depends on: CommandRanges (resolution), ClientPlayNetworkHandler.getCommandDispatcher/getCommandSource (the
 * server's command tree), visual.Draw (outlines and labels). Client thread only.
 */
public final class MacroRanges {
    private static final int PREVIEW = 0x77C8F2, FOCUS = 0xFFD25C, WARN = 0xFF9F43, OK = 0x7CFC9A, FAILED = 0xFF6B6B,
            SILENT = 0xB4BEC8;
    private static final long REPLY_MS = 5000;
    private static final String LAYER = "command_keys";
    private static final int PENDING = 0, SUCCEEDED = 1, REJECTED = 2, QUIET = 3;
    /** Commands whose output is chat, not command feedback, so no reply is expected. */
    private static final Set<String> CHAT = Set.of("say", "me", "msg", "teammsg", "tellraw");

    private Screen owner;
    private List<CommandRanges.Result> preview = List.of(), focus = List.of();
    private final ArrayDeque<Shot> shots = new ArrayDeque<>();
    private int reported;

    /** One sent command: its range at sending time and what the server answered. */
    private static final class Shot {
        final ClientWorld world;
        final CommandRanges.Result range;
        final String family;
        final int run;
        final long sent;
        int state;
        long settled;
        String reply = "";

        Shot(ClientWorld world, CommandRanges.Result range, String family, int run, long sent) {
            this.world = world;
            this.range = range;
            this.family = family;
            this.run = run;
            this.sent = sent;
        }
    }

    public MacroRanges() {
        // Listen only: both callbacks return nothing, so every message stays in the chat as vanilla shows it.
        ClientReceiveMessageEvents.GAME.register(this::received);
        ClientReceiveMessageEvents.GAME_CANCELED.register(this::received);
    }

    /** A macro line as MacroPlan.compile reads it, without slash; null for directives, comments and blank lines. */
    public static String command(String row) {
        String s = row.strip();
        if (s.startsWith("/")) s = s.substring(1).strip();
        return s.isEmpty() || s.startsWith("#") || s.startsWith("@") ? null : s;
    }

    /**
     * The expected range of one command (no slash) from the player's current state; null without a connection, and for
     * the cheat lock's command, which stays in the client and is deliberately missing from the tree (it would be
     * reported as a syntax error otherwise).
     */
    public CommandRanges.Result inspect(String command) {
        var client = MinecraftClient.getInstance();
        var handler = client.getNetworkHandler();
        var player = client.player;
        var world = client.world;
        if (handler == null || player == null || world == null || command == null || command.isBlank()) return null;
        if (CheatLock.isCommand("/" + command)) return null;
        try {
            var dispatcher = handler.getCommandDispatcher();
            ParseResults<CommandSource> parse = dispatcher.parse(command, handler.getCommandSource());
            // A root the tree lacks is reported by the permission warning instead of as a syntax error.
            boolean valid = CommandRanges.complete(parse) || dispatcher.getRoot().getChild(command.split(" ", 2)[0]) == null;
            var source = new CommandRanges.Source(player.getX(), player.getY(), player.getZ(),
                    MathHelper.wrapDegrees(player.getYaw()), player.getPitch(), player.getStandingEyeHeight(), dimension(world));
            return CommandRanges.analyze(CommandRanges.frames(parse, MacroRanges::positional), source, world(client, world), valid);
        } catch (RuntimeException unexpected) {
            // Argument types parse untrusted text while typing; a failure must not break the screen.
            return null;
        }
    }

    /** Ranges of every command line of a macro source, at most MacroPlan.MAX_LINES. */
    public List<CommandRanges.Result> inspectAll(String source) {
        var out = new ArrayList<CommandRanges.Result>();
        for (String row : source.lines().toList()) {
            String command = command(row);
            if (command == null) continue;
            var r = inspect(command);
            if (r != null) out.add(r);
            if (out.size() >= MacroPlan.MAX_LINES) break;
        }
        return out;
    }

    private static boolean positional(ArgumentType<?> type) {
        return type instanceof BlockPosArgumentType || type instanceof Vec3ArgumentType
                || type instanceof ColumnPosArgumentType || type instanceof Vec2ArgumentType;
    }

    private static String dimension(ClientWorld world) { return world.getRegistryKey().getValue().toString(); }

    private static CommandRanges.World world(MinecraftClient client, ClientWorld world) {
        int limit = CommandRanges.DEFAULT_BLOCK_LIMIT;
        var server = client.getServer();
        // Singleplayer only: the integrated server's gamerule, read across threads; a stale value only moves a warning.
        if (server != null) limit = server.getGameRules().getInt(GameRules.COMMAND_MODIFICATION_BLOCK_LIMIT);
        var chunks = world.getChunkManager();
        return new CommandRanges.World(dimension(world), world.getBottomY(), world.getTopY(), limit, chunks::isChunkLoaded);
    }

    /** Shows ranges while owner is the open screen; focus ranges are drawn brighter with a label. */
    public void preview(Screen owner, List<CommandRanges.Result> all, List<CommandRanges.Result> focus) {
        this.owner = owner;
        preview = List.copyOf(all);
        this.focus = List.copyOf(focus);
    }

    /** One line describing a range for screens; null when the command has no positional effect and no problem. */
    public static Text summary(CommandRanges.Result r) {
        if (r == null) return null;
        var notes = CommandRanges.notes(r);
        if (notes.isEmpty()) return null;
        MutableText out = Text.empty();
        for (int i = 0; i < notes.size(); i++) {
            if (i > 0) out.append("; ");
            out.append(Text.translatable("mc.ui." + notes.get(i).key(), notes.get(i).args().toArray()));
        }
        return out;
    }

    public static boolean warns(CommandRanges.Result r) { return r != null && r.warns(); }

    /** Records a command the macro sends now, resolved from the state at this moment, to match its reply. */
    public void sent(String command, int run) {
        var client = MinecraftClient.getInstance();
        var range = inspect(command);
        var shot = new Shot(client.world, range, range != null ? range.family() : command.split(" ", 2)[0], run,
                Util.getMeasuringTimeMs());
        if (CHAT.contains(shot.family)) { shot.state = QUIET; shot.settled = shot.sent; }
        shots.addLast(shot);
        while (shots.size() > 256) shots.removeFirst();
    }

    /**
     * Matches a system message to the oldest waiting command: a commands.<name>. key to that command, generic
     * argument., command. and permissions. errors to the oldest one. Red messages are sendError, others feedback.
     */
    private void received(Text message, boolean overlay) {
        if (overlay || shots.isEmpty()) return;
        var keys = new ArrayList<String>();
        keys(message, keys, 0);
        // The second line of a parse error repeats the input; the first line already settled the command.
        if (keys.contains("command.context.here")) return;
        String key = null;
        for (String k : keys)
            if (k.startsWith("commands.") || k.startsWith("command.") || k.startsWith("argument.") || k.startsWith("permissions.")) {
                key = k;
                break;
            }
        if (key == null) return;
        String family = null;
        if (key.startsWith("commands.")) {
            int dot = key.indexOf('.', 9);
            family = key.substring(9, dot < 0 ? key.length() : dot);
        }
        long now = Util.getMeasuringTimeMs();
        for (var s : shots) {
            if (s.state != PENDING || now - s.sent > REPLY_MS || family != null && !family.equals(s.family)) continue;
            var color = message.getStyle().getColor();
            s.state = color != null && color.equals(TextColor.fromFormatting(Formatting.RED)) ? REJECTED : SUCCEEDED;
            s.reply = message.getString();
            s.settled = now;
            return;
        }
    }

    /** Translation keys of a message: content first, then its arguments and siblings, bounded in depth and count. */
    private static void keys(Text text, List<String> out, int depth) {
        if (depth > 4 || out.size() > 16) return;
        if (text.getContent() instanceof TranslatableTextContent t) {
            out.add(t.getKey());
            for (Object arg : t.getArgs()) if (arg instanceof Text a) keys(a, out, depth + 1);
        }
        for (Text sibling : text.getSiblings()) keys(sibling, out, depth + 1);
    }

    /**
     * Turns overdue commands silent and drops old ones. Returns {ok, failed, silent} once every command of the
     * oldest finished run (not the active one) is settled, null otherwise.
     */
    public int[] settle(int active) {
        long now = Util.getMeasuringTimeMs();
        for (var s : shots)
            if (s.state == PENDING && now - s.sent > REPLY_MS) { s.state = QUIET; s.settled = now; }
        while (!shots.isEmpty() && shots.peekFirst().state != PENDING && shots.peekFirst().run <= reported
                && now - shots.peekFirst().settled > 60_000) shots.removeFirst();
        int run = -1;
        int[] counts = new int[3];
        for (var s : shots) {
            if (s.run <= reported || s.run == active) continue;
            if (run < 0) run = s.run;
            else if (s.run != run) break;
            if (s.state == PENDING) return null;
            counts[s.state == SUCCEEDED ? 0 : s.state == REJECTED ? 1 : 2]++;
        }
        if (run < 0) return null;
        reported = run;
        return counts;
    }

    public void clear() {
        shots.clear();
        owner = null;
        preview = focus = List.of();
    }

    /** Draws the preview of the open screen and the recent results; through walls, so buried regions stay visible. */
    public void render(WorldRenderContext ctx, boolean showPreview, boolean showResults, int showMs) {
        var client = MinecraftClient.getInstance();
        if (showPreview && owner != null && client.currentScreen == owner) {
            for (var r : preview) draw(ctx, r, PREVIEW, null);
            for (var r : focus) {
                var text = summary(r);
                draw(ctx, r, r.warns() ? WARN : FOCUS, text == null ? null : fit(text.getString()));
            }
        }
        if (!showResults) return;
        long now = Util.getMeasuringTimeMs();
        for (var s : shots) {
            if (s.range == null || s.world != client.world || s.state != PENDING && now - s.settled > showMs) continue;
            int rgb = switch (s.state) { case PENDING -> FOCUS; case SUCCEEDED -> OK; case REJECTED -> FAILED; default -> SILENT; };
            String label = switch (s.state) {
                case PENDING -> "...";
                case QUIET -> Text.translatable("mc.ui.range_no_reply").getString();
                default -> fit(s.reply);
            };
            draw(ctx, s.range, rgb, label);
        }
    }

    private static String fit(String text) { return text.length() > 64 ? text.substring(0, 61) + "..." : text; }

    private static void draw(WorldRenderContext ctx, CommandRanges.Result r, int rgb, String label) {
        var boxes = new ArrayList<Box>();
        Vec3d anchor = null;
        for (var g : r.regions()) {
            if (g.elsewhere()) continue;
            switch (g.kind()) {
                case SPHERE -> Draw.sphere(ctx, new Vec3d(g.centerX(), g.centerY(), g.centerZ()), (g.maxX() - g.minX()) / 2, rgb, true, LAYER);
                case POINT -> boxes.add(new Box(g.minX() - .15, g.minY(), g.minZ() - .15, g.maxX() + .15, g.maxY() + .3, g.maxZ() + .15));
                default -> boxes.add(new Box(g.minX(), g.minY(), g.minZ(), g.maxX(), g.maxY(), g.maxZ()).expand(.01));
            }
            // Chunk columns span the build height; keep their label at eye level.
            if (anchor == null) anchor = new Vec3d(g.centerX(),
                    g.kind() == CommandRanges.Kind.CHUNKS ? ctx.camera().getPos().y : g.maxY() + .4, g.centerZ());
        }
        Draw.outlines(ctx, boxes, rgb, true, LAYER);
        if (label != null && !label.isEmpty() && anchor != null) Draw.label(ctx, anchor, label, rgb);
    }
}
