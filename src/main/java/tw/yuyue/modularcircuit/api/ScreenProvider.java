package tw.yuyue.modularcircuit.api;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;

/** Tool screens receive the current screen so that closing returns to the caller. */
public interface ScreenProvider extends ActionFeature {
    Screen createScreen(Screen parent);

    @Override default void execute() {
        MinecraftClient client = MinecraftClient.getInstance();
        client.setScreen(createScreen(client.currentScreen));
    }
}
