package tw.yuyue.origo;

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
import tw.yuyue.origo.api.*;
import tw.yuyue.origo.analysis.SignalAnalysis;
import tw.yuyue.origo.visual.Scope;
import tw.yuyue.origo.visual.VisualDisplay;
import tw.yuyue.origo.sequence.Sequences;
import tw.yuyue.origo.core.FeatureManager;
import tw.yuyue.origo.core.CommandKeys;
import tw.yuyue.origo.core.CommandWheel;
import tw.yuyue.origo.core.Shortcut;
import tw.yuyue.origo.gui.CommandWheelScreen;
import tw.yuyue.origo.gui.OrigoScreen;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;

public final class Origo implements ClientModInitializer, IKeybindProvider {
    private final FeatureManager manager = new FeatureManager(
        tw.yuyue.origo.core.ConfigDir.get().resolve("config.json"));
    private final CommandKeys commands = new CommandKeys(manager,
        tw.yuyue.origo.core.ConfigDir.get().resolve("commands.json"));
    private final VisualDisplay display = new VisualDisplay();
    private ClientWorld world;
    private boolean pendingMenu;
    private boolean editing;
    private Screen tool;
    private KeybindMulti toolKey;
    private boolean holdTool, wasDown;
    private boolean interrupted, suspended;
    /** FeatureManager.gates at the last key binding: a change of what add-ons withhold binds the keys again. */
    private int gates;
    /** Add-on hooks (OrigoHost.onTick, onDisconnect); filled at start while add-ons register, read on the client thread. */
    private final java.util.List<java.util.function.Consumer<MinecraftClient>> addonTicks = new java.util.ArrayList<>();
    private final java.util.List<Runnable> addonDisconnects = new java.util.ArrayList<>();

    @Override
    public void onInitializeClient() {
        manager.setErrorHandler((id, error) -> {
            LoggerFactory.getLogger("Origo").error("Failure in " + id, error);
            var player = MinecraftClient.getInstance().player;
            if (player != null) player.sendMessage(Text.translatable("mc.failure", id), false);
        });
        Features.register(manager, commands);
        tw.yuyue.origo.gui.ClickGui.register(manager);
        tw.yuyue.origo.calculator.ContainerCalculator.registerPreview(manager);
        display.register(manager);
        manager.setScreenListener(() -> {
            tool = MinecraftClient.getInstance().currentScreen;
            toolKey = null;
            holdTool = false;
        });
        registerAddons();
        manager.load();
        gates = manager.gates();
        commands.load();
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.JOIN.register((handler, sender, client) ->
            client.execute(() -> {
                tw.yuyue.origo.play.Routine.joined(client);
                InputEventHandler.getKeybindManager().updateUsedKeys();
            }));
        manager.setCommandKeys(commands::keys);
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (level instanceof ClientWorld local && manager.master())
                SignalAnalysis.observeUse(local, hit.getBlockPos());
            return ActionResult.PASS;
        });
        InputEventHandler.getKeybindManager().registerKeybindProvider(this);
        // /origo opens the menu and /origo cancel stops a running macro. The mod was called Modular Circuit before
        // (renamed to Origo: user decision), so /modularcircuit stays as a second name for the same
        // command and typed habits and saved notes keep working.
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> {
            for (String name : new String[]{"origo", "modularcircuit"})
                dispatcher.register(literal(name).then(literal("cancel").executes(ctx -> {
                    commands.cancel();
                    return 1;
                })).executes(ctx -> {
                    pendingMenu = true;
                    return 1;
                }));
        });
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register((handler,client)->{
            commands.onDisable();
            tw.yuyue.origo.control.Control.clear();
            tw.yuyue.origo.play.Routine.disconnected();
            Sequences.clear();
            display.clear();
            Scope.clear();
            manager.invalidateInput();
            pendingMenu=false;
            for (Runnable run : addonDisconnects) run.run();
        });
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        ClientChunkEvents.CHUNK_LOAD.register((w, chunk) -> tw.yuyue.origo.visual.WorldChanges.chunk(chunk.getPos().x, chunk.getPos().z));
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
            tw.yuyue.origo.control.Control.clear();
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
            client.setScreen(new OrigoScreen(null, manager));
        }
        boolean blocked = client.currentScreen != null || !client.isWindowFocused();
        if (blocked && !interrupted) manager.invalidateInput();
        interrupted = blocked;
        if (client.currentScreen instanceof OrigoScreen) editing = true;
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
            boolean typing = tool instanceof tw.yuyue.origo.gui.TypingScreen t && t.typing();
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
        tw.yuyue.origo.control.Control.tick(client);
        tw.yuyue.origo.play.Gear.tick(client);
        for (var tick : addonTicks) tick.accept(client);
        // A withheld feature counts as absent in key conflicts, so a visible feature sharing its key is bound only
        // while it is withheld: bind again whenever that changes (an add-on's regate).
        if (gates != manager.gates()) {
            gates = manager.gates();
            InputEventHandler.getKeybindManager().updateUsedKeys();
        }
        if (manager.master()) {
            SignalAnalysis.tick(client);
            Sequences.tick(client);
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
                        || tool instanceof tw.yuyue.origo.gui.TypingScreen t && t.typing()) return false;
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

    /**
     * Lets every add-on (fabric.mod.json entrypoint "origo", OrigoAddon) register, once at start: after the built-in
     * features, before the configuration loads. An add-on that throws is logged and skipped, with what it registered
     * before the failure kept; Origo itself goes on.
     */
    private void registerAddons() {
        OrigoHost host = new OrigoHost() {
            public FeatureRegistrar features() { return manager; }
            public void tab(String id, java.util.List<java.util.List<String>> order) { tw.yuyue.origo.gui.Catalog.addTab(id, order); }
            public void withhold(java.util.function.Predicate<Feature> test) { manager.addWithhold(test); }
            public void regate() { manager.regate(); }
            public void onTick(java.util.function.Consumer<MinecraftClient> tick) { addonTicks.add(java.util.Objects.requireNonNull(tick)); }
            public void onDisconnect(Runnable run) { addonDisconnects.add(java.util.Objects.requireNonNull(run)); }
            public void unlockTuning(String label) { tw.yuyue.origo.core.Tuning.unlock(label); }
        };
        for (var container : FabricLoader.getInstance().getEntrypointContainers("origo", OrigoAddon.class)) {
            try { container.getEntrypoint().register(host); }
            catch (Throwable e) {
                LoggerFactory.getLogger("Origo").error("Add-on " + container.getProvider().getMetadata().getId() + " failed to register", e);
            }
        }
    }
}
