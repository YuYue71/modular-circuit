package tw.yuyue.modularcircuit.api;

import net.minecraft.client.gui.screen.Screen;

/** Optional gear editor for structured settings that need more than inline controls. */
public interface SettingsScreenProvider {
    Screen settingsScreen(Screen parent);
}
