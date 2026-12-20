package tw.yuyue.modularcircuit;

import fi.dy.masa.malilib.event.InputEventHandler;
import fi.dy.masa.malilib.hotkeys.*;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.*;
import net.fabricmc.fabric.api.client.rendering.v1.*;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.text.Text;
import org.slf4j.LoggerFactory;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.core.FeatureManager;
import tw.yuyue.modularcircuit.gui.ModularCircuitScreen;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;

public final class ModularCircuit implements ClientModInitializer, IKeybindProvider {
    private final FeatureManager manager = new FeatureManager(
        FabricLoader.getInstance().getConfigDir().resolve("modular_circuit/config.json"));
    private ClientWorld world;
    private boolean pendingMenu;
    private boolean editing;
    private Screen tool;

    @Override
    public void onInitializeClient() {
        manager.setErrorHandler((id, error) -> {
            LoggerFactory.getLogger("Modular Circuit").error("Failure in " + id, error);
            var player = MinecraftClient.getInstance().player;
            if (player != null) player.sendMessage(Text.translatable("mc.failure", id), false);
        });
        Features.register(manager);
        manager.setScreenListener(() -> tool = MinecraftClient.getInstance().currentScreen);
        manager.load();
        InputEventHandler.getKeybindManager().registerKeybindProvider(this);
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) ->
            dispatcher.register(literal("modularcircuit").executes(ctx -> {
                pendingMenu = true;
                return 1;
            })));
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> manager.shutdown());
        HudRenderCallback.EVENT.register((draw, delta) ->
            manager.dispatch(HudRenderer.class, r -> r.renderHud(draw, delta)));
        WorldRenderEvents.LAST.register(ctx ->
            manager.dispatch(WorldRenderer.class, r -> r.renderWorld(ctx)));
    }

    private void tick(MinecraftClient client) {
        if (world != client.world) {
            if (world != null) manager.leaveWorld();
            world = client.world;
        }
        if (pendingMenu) {
            pendingMenu = false;
            client.setScreen(new ModularCircuitScreen(null, manager));
        }
        if (client.currentScreen != null || !client.isWindowFocused()) manager.releaseAll();
        if (client.currentScreen instanceof ModularCircuitScreen) editing = true;
        if (editing && client.currentScreen == null) {
            editing = false;
            manager.save();
            InputEventHandler.getKeybindManager().updateUsedKeys();
        }
        if (client.currentScreen != tool) tool = null;
        if (!manager.master() && tool != null) tool.close();
        manager.tick(world != null);
    }

    @Override public void addHotkeys(IKeybindManager target) {}

    @Override public void addKeysToMap(IKeybindManager target) {
        bind(target, manager.menuKey(), null, () -> pendingMenu = true);
        Runnable master = () -> {
            manager.setMaster(!manager.master());
            var player = MinecraftClient.getInstance().player;
            if (player != null) player.sendMessage(Text.translatable(
                manager.master() ? "mc.power.on" : "mc.power.off"), true);
        };
        bind(target, manager.masterKey(), null, master);
        if (!manager.masterKey().isBlank()) {
            var shortcut = KeybindMulti.fromStorageString(manager.masterKey(), KeybindSettings.GUI);
            shortcut.setCallback((action, ignored) -> {
                if (tool == null || MinecraftClient.getInstance().currentScreen != tool
                        || tool.getFocused() instanceof TextFieldWidget) return false;
                master.run();
                return true;
            });
            target.addKeybindToMap(shortcut);
        }
        for (Feature f : manager.features())
            bind(target, manager.key(f), f, () -> manager.trigger(f));
    }

    private void bind(IKeybindManager target, String value, Feature feature, Runnable press) {
        if (value.isBlank()) return;
        var key = KeybindMulti.fromStorageString(value, KeybindSettings.INGAME_BOTH);
        key.setCallback((action, ignored) -> {
            if (action == KeyAction.RELEASE) {
                if (feature != null) manager.release(feature);
                return false;
            }
            var client = MinecraftClient.getInstance();
            if (client.currentScreen != null || !client.isWindowFocused()
                    || (feature != null && !manager.master())) return false;
            press.run();
            return true;
        });
        target.addKeybindToMap(key);
    }
}
