package tw.yuyue.modularcircuit.editor;

import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.gui.ClickGui;
import tw.yuyue.modularcircuit.gui.CursorLayer;
import tw.yuyue.modularcircuit.visual.BlockOutline;
import static tw.yuyue.modularcircuit.api.Setting.*;

/**
 * Block data editor: F3+I's copy, paste and edit in chat as a panel. Anyone can look (user decision): with
 * permission level 2 (an op; singleplayer needs cheats on) the server's whole tag is read and edits are applied;
 * without it the panel is read only, with the integrated server's whole tag in singleplayer and on the LAN host,
 * and on another server only the part the server sends every player (see BlockDataSession.Source).
 * - block_data_editor (toggle): the panel at one side of the screen, following the block under the crosshair (or
 *   typed coordinates) and outlining it in the world; play goes on as usual.
 * - Editing takes the mod's one cursor key, Cursor mode (ClickGui's quick_panel_cursor, user decision: no key per
 *   feature): this feature adds its panel as a CursorLayer, so the cursor screen brings it up with the quick panels.
 * Setting names: state properties and tag keys are shown in the game's language where the lang files name them
 * (mc.ui.block_data.key.*), values never; the switch shows the raw names instead.
 * Cheat tier VANILLA: everything goes through vanilla commands the server checks (CheatTier's default), and what a
 * player without permission sees is what the server sends them or their own world holds.
 * No default key. Depends on: BlockDataSession, BlockDataPanel, gui.ClickGui (cursor key, layers),
 * visual.BlockOutline. Registered by Features.
 */
public final class BlockDataEditor implements ToggleFeature, HudRenderer, WorldRenderer {
    private final Setting<Integer> reach = integer("reach", 32, 4, 64), width = integer("width", 230, 150, 400),
            opacity = integer("opacity", 85, 30, 100);
    private final Setting<String> side = choice("side", "right", "right", "left");
    private final Setting<Boolean> names = bool("translate_keys", true);
    private final List<Setting<?>> settings = List.of(reach, width, opacity, side, names);
    private final BlockDataSession session = BlockDataSession.INSTANCE;
    private final FeatureRegistrar registrar;
    private BlockDataPanel panel;

    private BlockDataEditor(FeatureRegistrar registrar) { this.registrar = registrar; }

    /**
     * Made on first use, on the render thread: the panel's text fields keep the game's font, which does not exist
     * yet while features register at mod start.
     */
    private BlockDataPanel panel() {
        if (panel == null)
            panel = new BlockDataPanel(session, width::get, opacity::get, reach::get, () -> side.get().equals("left"), names::get, () -> {
                var key = ClickGui.cursor();
                return key == null ? "" : registrar.key(key);
            });
        return panel;
    }

    public static void register(FeatureRegistrar registrar) {
        var editor = new BlockDataEditor(registrar);
        registrar.register(editor);
        ClickGui.addLayer(editor.new Layer());
    }

    public String id() { return "block_data_editor"; }
    public String category() { return "tools"; }
    public boolean requiresWorld() { return true; }
    public List<Setting<?>> settings() { return settings; }

    /**
     * Off, paused (another world object, the master switch, a locked tier) or left: the session forgets the block,
     * the unsent edits and what Restore would put back, and the panel lets go of the keyboard. An open cursor
     * screen stays for the quick panels; the layer leaves it with this feature.
     */
    @Override public void onDisable() {
        session.reset();
        if (panel != null) panel.closed();
    }

    @Override public void tick() { session.tick(MinecraftClient.getInstance(), reach.get()); }

    /** The HUD copy; the cursor screen draws the panel itself while it is open, so it is not drawn twice. */
    @Override public void renderHud(DrawContext ctx, float tickDelta) {
        var client = MinecraftClient.getInstance();
        if (client.options.hudHidden || client.player == null || ClickGui.cursorOpen()) return;
        var p = panel();
        p.layout(ctx.getScaledWindowWidth(), ctx.getScaledWindowHeight());
        p.render(ctx, -1, -1, false);
    }

    /** The shown block's outline, through walls: amber while edits wait, else the theme's light blue. */
    @Override public void renderWorld(WorldRenderContext ctx) {
        var client = MinecraftClient.getInstance();
        if (client.options.hudHidden || client.player == null || session.pos == null || session.state == null) return;
        BlockOutline.draw(ctx, session.pos, session.dirty() || session.applying() ? 0xFFB040 : 0x60C8FF);
    }

    /** The panel under the cursor key, while this feature is on; the crosshair target stays put while it is open. */
    private final class Layer implements CursorLayer {
        @Override public boolean shown() { return registrar.enabled(BlockDataEditor.this) && MinecraftClient.getInstance().player != null; }
        @Override public void layout(int w, int h) { panel().layout(w, h); }
        @Override public void render(DrawContext ctx, int mx, int my) { panel().render(ctx, mx, my, true); }
        @Override public boolean press(double mx, double my, int button) { return panel().press(mx, my, button); }
        @Override public void pressedElsewhere() { panel().closed(); }
        @Override public void drag(double mx, double my, int button) { panel().drag(mx, my, button); }
        @Override public void release(double mx, double my, int button) { panel().release(mx, my, button); }
        @Override public boolean scroll(double mx, double my, double amount, boolean shift) { return panel().scroll(mx, my, amount, shift); }
        @Override public boolean keyPressed(int keyCode, int scanCode, int modifiers) { return panel().keyPressed(keyCode, scanCode, modifiers); }
        @Override public boolean charTyped(char chr, int modifiers) { return panel().charTyped(chr, modifiers); }
        @Override public boolean typing() { return panel().typing(); }
        @Override public void opened() { session.screenOpen = true; }
        @Override public void closed() {
            session.screenOpen = false;
            panel().closed();
        }
    }
}
