package tw.yuyue.modularcircuit.api;

import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

/** Optional gear editor for structured settings that need more than inline controls. */
public interface SettingsScreenProvider {
    Screen settingsScreen(Screen parent);

    /** What the settings card calls the screen (2.1), such as "Songs, setup and stage"; null for the generic label. */
    default Text settingsScreenLabel() { return null; }
}
