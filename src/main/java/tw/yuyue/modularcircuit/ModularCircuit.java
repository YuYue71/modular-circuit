package tw.yuyue.modularcircuit;

import fi.dy.masa.malilib.event.InputEventHandler;
import fi.dy.masa.malilib.hotkeys.*;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.util.ActionResult;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.*;
import net.fabricmc.fabric.api.client.rendering.v1.*;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.text.Text;
import org.jetbrains.annotations.NotNull;
import org.slf4j.LoggerFactory;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.analysis.SignalAnalysis;
import tw.yuyue.modularcircuit.visual.Scope;
import tw.yuyue.modularcircuit.visual.VisualDisplay;
import tw.yuyue.modularcircuit.sequence.Sequences;
import tw.yuyue.modularcircuit.core.FeatureManager;
import tw.yuyue.modularcircuit.core.CommandKeys;
import tw.yuyue.modularcircuit.core.CommandWheel;
import tw.yuyue.modularcircuit.core.Shortcut;
import tw.yuyue.modularcircuit.gui.CommandWheelScreen;
import tw.yuyue.modularcircuit.gui.ModularCircuitScreen;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;

public final class ModularCircuit implements ClientModInitializer, IKeybindProvider {
    private final FeatureManager manager = new FeatureManager(
        FabricLoader.getInstance().getConfigDir().resolve("modular_circuit/config.json"));
    private final CommandKeys commands = new CommandKeys(manager,
        FabricLoader.getInstance().getConfigDir().resolve("modular_circuit/commands.json"));
    private final VisualDisplay display = new VisualDisplay();
    private ClientWorld world;
    private boolean pendingMenu;
    private boolean editing;
    private Screen tool;
    private KeybindMulti toolKey;
    private boolean holdTool, wasDown;
    private boolean interrupted, suspended;
    /** Action recorder: it replays from tick() rather than as a switch, so the cheat restriction stops it there. */
    private Feature recorder;
    /** The cheat restriction's state at the last key binding, to bind again when it changes. */
    private boolean cheatsHidden;

    @Override
    public void onInitializeClient() {
        manager.setErrorHandler((id, error) -> {
            LoggerFactory.getLogger("Modular Circuit").error("Failure in " + id, error);
            var player = MinecraftClient.getInstance().player;
            if (player != null) player.sendMessage(Text.translatable("mc.failure", id), false);
        });
        tw.yuyue.modularcircuit.play.LocalServer.install();
        Features.register(manager, commands);
        tw.yuyue.modularcircuit.gui.ClickGui.register(manager);
        tw.yuyue.modularcircuit.calculator.ContainerCalculator.registerPreview(manager);
        display.register(manager);
        manager.setScreenListener(() -> {
            tool = MinecraftClient.getInstance().currentScreen;
            toolKey = null;
            holdTool = false;
        });
        // The cheat restriction counts the cheat tab's features, children with their parent (Catalog, the one source).
        // Every feature is registered by now, so the set is fixed.
        var byId = new java.util.HashMap<String, Feature>();
        for (Feature f : manager.features()) byId.put(f.id(), f);
        var cheats = new java.util.HashSet<String>();
        for (Feature f : byId.values()) if (tw.yuyue.modularcircuit.gui.Catalog.cheat(f, byId)) cheats.add(f.id());
        manager.setCheatTest(f -> cheats.contains(f.id()));
        recorder = byId.get("sequence_replay");
        manager.load();
        cheatsHidden = manager.cheatsHidden();
        commands.load();
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.JOIN.register((handler, sender, client) ->
            client.execute(() -> {
                tw.yuyue.modularcircuit.play.Routine.joined(client);
                InputEventHandler.getKeybindManager().updateUsedKeys();
            }));
        manager.setCommandKeys(commands::keys);
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (level instanceof ClientWorld local && manager.master())
                SignalAnalysis.observeUse(local, hit.getBlockPos());
            return ActionResult.PASS;
        });
        InputEventHandler.getKeybindManager().registerKeybindProvider(this);
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) ->
            dispatcher.register(literal("modularcircuit").then(literal("cancel").executes(ctx -> {
                commands.cancel();
                return 1;
            })).executes(ctx -> {
                pendingMenu = true;
                return 1;
            })));
        // /Modular_Circuit CheatingRestrictions true|false, the name and spelling the user chose: true hides the cheat
        // tab from players below permission level 2, false shows it to everyone; saved, so it lasts until changed.
        // A client command: it runs here and never reaches the server. Without a value it reports the current state.
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) ->
            dispatcher.register(literal("Modular_Circuit").then(literal("CheatingRestrictions")
                .then(argument("state", com.mojang.brigadier.arguments.BoolArgumentType.bool()).executes(ctx -> {
                    manager.setCheatRestrictions(com.mojang.brigadier.arguments.BoolArgumentType.getBool(ctx, "state"));
                    ctx.getSource().sendFeedback(restrictionText());
                    return 1;
                }))
                .executes(ctx -> {
                    ctx.getSource().sendFeedback(restrictionText());
                    return 1;
                }))));
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register((handler,client)->{
            commands.onDisable();
            tw.yuyue.modularcircuit.control.Control.clear();
            tw.yuyue.modularcircuit.play.Safety.reset();
            tw.yuyue.modularcircuit.play.Routine.disconnected();
            Sequences.clear();
            display.clear();
            Scope.clear();
            manager.invalidateInput();
            pendingMenu=false;
        });
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        ClientChunkEvents.CHUNK_LOAD.register((w, chunk) -> tw.yuyue.modularcircuit.visual.WorldChanges.chunk(chunk.getPos().x, chunk.getPos().z));
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> manager.shutdown());
        HudRenderCallback.EVENT.register((draw, delta) -> {
            if (manager.master() && !display.hidden()) {
                manager.dispatch(HudRenderer.class, r -> r.renderHud(draw, delta));
                display.hud(draw);
            }
        });
        WorldRenderEvents.LAST.register(ctx -> {
            if (!manager.master() || display.hidden()) return;
            display.begin(ctx);
            try { manager.dispatch(WorldRenderer.class, r -> r.renderWorld(ctx)); }
            finally { display.finish(); }
        });
    }

    private void tick(MinecraftClient client) {
        if (world != client.world || !manager.master() && !suspended) {
            tw.yuyue.modularcircuit.control.Control.clear();
            display.clear();
            Scope.clear();
            Sequences.clear();
        }
        suspended = !manager.master();
        if (world != client.world) {
            if (world != null) {
                manager.leaveWorld();
                if (client.currentScreen instanceof CommandWheelScreen wheel) wheel.close();
            }
            world = client.world;
        }
        if (pendingMenu) {
            pendingMenu = false;
            client.setScreen(new ModularCircuitScreen(null, manager));
        }
        boolean blocked = client.currentScreen != null || !client.isWindowFocused();
        if (blocked && !interrupted) manager.invalidateInput();
        interrupted = blocked;
        if (client.currentScreen instanceof ModularCircuitScreen) editing = true;
        if (editing && client.currentScreen == null) {
            editing = false;
            manager.save();
            InputEventHandler.getKeybindManager().updateUsedKeys();
        }
        if (client.currentScreen != tool) {
            tool = null;
            toolKey = null;
        }
        if (tool != null) {
            boolean down = toolKey != null && Shortcut.down(toolKey);
            // A field of a typing tool screen keeps the keyboard: the key's letter goes into it, and in hold mode
            // the screen stays open after the release until the field lets go.
            boolean typing = tool instanceof tw.yuyue.modularcircuit.gui.TypingScreen t && t.typing();
            // Hold mode, key let go while typing: the screen stays, and from then on the next press closes it, as
            // in toggle mode, so a value can be typed and applied without holding the key down.
            if (holdTool && typing && toolKey != null && !down) holdTool = false;
            if (!manager.master() || !client.isWindowFocused() && holdTool && !typing) tool.close();
            else if (toolKey != null && !typing && (holdTool ? !down : down && !wasDown)) {
                if (tool instanceof CommandWheelScreen wheel) wheel.accept();
                else tool.close();
            }
            wasDown = down;
        }
        tw.yuyue.modularcircuit.control.Control.tick(client);
        tw.yuyue.modularcircuit.play.Gear.tick(client);
        tw.yuyue.modularcircuit.play.Safety.tick(client);
        tw.yuyue.modularcircuit.play.LocalServer.sync(client);
        // Permission level 2 or higher (user decision; the level of commands such as /gamemode); without a player
        // (title screen) there is none.
        manager.setPermitted(client.player != null && client.player.hasPermissionLevel(2));
        // A withheld feature counts as absent in key conflicts, so a visible feature sharing its key is bound only
        // while it is hidden: bind again whenever that changes.
        if (cheatsHidden != manager.cheatsHidden()) {
            cheatsHidden = manager.cheatsHidden();
            InputEventHandler.getKeybindManager().updateUsedKeys();
        }
        if (manager.master()) {
            SignalAnalysis.tick(client);
            // A recording or replay under way stops at once when the restriction withholds the recorder.
            if (recorder != null && manager.withheld(recorder)) { if (Sequences.active()) Sequences.clear(); }
            else Sequences.tick(client);
            Scope.sample(client);
        }
        else SignalAnalysis.clear();
        manager.tick(world != null);
    }

    @Override public void addHotkeys(IKeybindManager target) {}

    @Override public void addKeysToMap(IKeybindManager target) {
        if (!manager.menuKey().isBlank())
            target.addKeybindToMap(Shortcut.bind(manager, manager.menuKey(), "press", () -> true,
                    key -> { pendingMenu = true; return true; }, () -> {}));
        Runnable master = () -> {
            manager.setMaster(!manager.master());
            var player = MinecraftClient.getInstance().player;
            if (player != null) player.sendMessage(Text.translatable(
                manager.master() ? "mc.power.on" : "mc.power.off"), true);
        };
        if (!manager.masterKey().isBlank() && !FeatureManager.sameKeys(manager.masterKey(), manager.menuKey())) {
            target.addKeybindToMap(Shortcut.bind(manager, manager.masterKey(), "press", () -> true,
                    key -> { master.run(); return true; }, () -> {}));
            var shortcut = KeybindMulti.fromStorageString(manager.masterKey(), KeybindSettings.GUI);
            shortcut.setCallback((action, ignored) -> {
                if (tool == null || MinecraftClient.getInstance().currentScreen != tool
                        || tool.getFocused() instanceof TextFieldWidget
                        || tool instanceof tw.yuyue.modularcircuit.gui.TypingScreen t && t.typing()) return false;
                master.run();
                return true;
            });
            target.addKeybindToMap(shortcut);
        }
        for (Feature f : manager.features()) {
            String key = manager.key(f), mode = manager.mode(f);
            if (key.isBlank() || manager.conflict(f, key)) continue;
            target.addKeybindToMap(Shortcut.bind(manager, key, mode, manager::master,
                    binding -> activate(f, mode, binding), () -> manager.release(f)));
        }
        commands.bind(target);
    }

    private boolean activate(Feature feature, @NotNull String mode, KeybindMulti key) {
        boolean hold = mode.equals("hold");
        if (feature instanceof ContinuousFeature && (hold || mode.equals("inverse"))) {
            manager.hold(feature);
        } else if (feature instanceof CommandWheel wheel) {
            if (!commands.ready()) {
                var player = MinecraftClient.getInstance().player;
                if (player != null) player.sendMessage(Text.translatable("mc.wheel.disabled"), true);
                return false;
            }
            wheel.open(hold, () -> Shortcut.down(key));
            if (MinecraftClient.getInstance().currentScreen instanceof CommandWheelScreen screen) {
                tool = screen;
                toolKey = hold ? null : key;
                wasDown = true;
                holdTool = hold;
            }
        } else {
            manager.trigger(feature);
            if (feature instanceof ScreenProvider && tool != null) {
                holdTool = hold;
                toolKey = hold || mode.equals("toggle") ? key : null;
                wasDown = true;
            }
        }
        return true;
    }

    /** The cheat restriction's state as the command reports it. */
    private Text restrictionText() {
        return Text.translatable(manager.cheatRestrictions() ? "mc.ui.cheat_restrictions.on" : "mc.ui.cheat_restrictions.off");
    }
}
