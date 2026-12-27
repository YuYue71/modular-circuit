package tw.yuyue.modularcircuit.gui;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.core.FeatureManager;
import static tw.yuyue.modularcircuit.api.Setting.*;

/**
 * The 2.2 ClickGUI, opt-in: only the features the player pinned in the settings screen, on up to
 * FeatureManager.PANELS small panels of at most FeatureManager.PANEL_SIZE features each, which the player names.
 * Two features share one ClickGuiPanels (user decisions: one key shows every panel, one switch keeps them all on):
 * - quick_panel (toggle): shows the panels as a HUD element while on; play goes on as usual. Its settings hold the
 *   width, the opacity and the panel names (blank: "Quick panel N").
 * - quick_panel_cursor (child, hold or toggle): while held, ClickGuiScreen frees the mouse over the same panels
 *   and passes the movement keys through; releasing it gives the camera back. It also shows hidden panels, so
 *   this key alone gives "hold to show the panels and the cursor".
 * Neither has a default key (user decision, 2.2): common free keys clash with popular mods. Both live in the usual
 * key settings, with the usual conflict checks.
 * Depends on: FeatureManager, ClickGuiPanels, ClickGuiScreen. Registered by ModularCircuit before the config loads.
 */
public final class ClickGui {
    private ClickGui() {}

    /** The registered panel feature, for the names shown in the settings screen's pin menu. */
    private static QuickPanel instance;

    public static void register(FeatureManager manager) {
        // Brightness, accent and rainbow are read by the theme from here on (FeatureManager.uiSettings).
        tw.yuyue.modularcircuit.gui.theme.Theme.bind(manager);
        var quick = new QuickPanel(manager);
        instance = quick;
        manager.register(quick);
        manager.register(new Cursor(quick.panels));
    }

    /** A panel's name for menus: the player's name for it, or "Quick panel N". */
    public static String panelTitle(int index) {
        String custom = instance == null ? "" : instance.names.get(index).get();
        return custom.isBlank() ? Text.translatable("mc.gui.quick.title_n", index + 1).getString() : custom;
    }

    static final class QuickPanel implements ToggleFeature, HudRenderer {
        /** Down to 60 (2.2): below about 130 the open block puts each setting's controls under its caption. */
        private final Setting<Integer> width = integer("width", 150, 60, 260), opacity = integer("opacity", 80, 20, 100);
        /** name_1 to name_6, folded under their own section of the settings screen. */
        private final List<Setting<String>> names = new ArrayList<>();
        private final List<Setting<?>> settings;
        final ClickGuiPanels panels;

        QuickPanel(FeatureManager manager) {
            for (int i = 1; i <= FeatureManager.PANELS; i++) names.add(string("name_" + i, "", 32).in("names"));
            var all = new ArrayList<Setting<?>>(List.of(width, opacity));
            all.addAll(names);
            settings = List.copyOf(all);
            panels = new ClickGuiPanels(manager, width::get, opacity::get, i -> names.get(i).get());
        }

        public String id() { return "quick_panel"; }
        public String category() { return "other"; }
        public String defaultKey() { return ""; }
        public List<Setting<?>> settings() { return settings; }

        /** The HUD copy; ClickGuiScreen draws the panels itself while it is open, so they are not drawn twice. */
        @Override public void renderHud(DrawContext ctx, float delta) {
            var client = MinecraftClient.getInstance();
            if (client.currentScreen instanceof ClickGuiScreen || client.player == null) return;
            panels.layout(ctx.getScaledWindowWidth(), ctx.getScaledWindowHeight());
            panels.render(ctx, -1, -1, false);
        }
    }

    static final class Cursor implements ScreenProvider {
        private final ClickGuiPanels panel;

        Cursor(ClickGuiPanels panel) { this.panel = panel; }

        public String id() { return "quick_panel_cursor"; }
        public String category() { return "other"; }
        public String parentId() { return "quick_panel"; }
        public boolean listed() { return false; }
        public String defaultKey() { return ""; }
        public boolean requiresWorld() { return true; }
        public List<String> triggerModes() { return List.of("hold", "toggle"); }
        public Screen createScreen(Screen parent) { return new ClickGuiScreen(panel); }

        /** Opens only over the game: not over another screen, and not without a player. */
        @Override public void execute() {
            var client = MinecraftClient.getInstance();
            if (client.currentScreen != null || client.player == null) return;
            client.setScreen(createScreen(null));
        }
    }
}
