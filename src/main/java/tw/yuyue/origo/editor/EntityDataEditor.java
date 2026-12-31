package tw.yuyue.origo.editor;

import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.entity.Entity;
import tw.yuyue.origo.api.*;
import tw.yuyue.origo.gui.ClickGui;
import tw.yuyue.origo.gui.CursorLayer;
import tw.yuyue.origo.play.Act;
import tw.yuyue.origo.visual.BlockOutline;
import static tw.yuyue.origo.api.Setting.*;

/**
 * Entity data editor: the data (NBT) of the entity under the crosshair in a panel at one side of the screen, like
 * the block data editor next to it, and its hitbox outlined in the world. Anyone can look (user decision):
 * singleplayer and the LAN host show the whole tag, another server without permission only what it sends every
 * player (see EntityDataSession.Source).
 * The panel takes the mouse under the mod's one cursor key, Cursor mode, through a CursorLayer, as the block data
 * editor's does. It sits on the left by default, so both editors can be on at once; under the cursor key its title
 * row drags it anywhere and its bottom edge pulls it longer, both kept for later sessions, and a right click on
 * either puts it back (PanelPlace). Send at once (live, on by default, user decision) sends a switch, a button, a
 * pick or Enter without Apply.
 * The panel's bars choose what is shown (the crosshair's entity, the player themselves, another player) and put one
 * existing entity on another (user request); the latter also has a hotkey of its own, entity_data_editor_ride: the
 * first press takes the passenger under the crosshair, the second what it rides, and aiming at no entity means
 * the player themselves. The chosen passenger is outlined in green until it rides.
 * Not a cheat: what a player without permission sees is what the server sends them or their own world holds.
 * No default key. Depends on: EntityDataSession, DataPanel, PanelPlace, gui.ClickGui (cursor key, layers),
 * visual.BlockOutline, LocalEntities (its tick listener).
 * Registered by Features.
 */
public final class EntityDataEditor implements ToggleFeature, HudRenderer, WorldRenderer {
    /** Space above the panel, as the block data editor keeps it. */
    private static final int TOP = 28;
    private final Setting<Integer> reach = integer("reach", 32, 4, 64), width = integer("width", 230, 150, 400),
            opacity = integer("opacity", 85, 30, 100);
    private final Setting<String> side = choice("side", "left", "left", "right");
    private final Setting<Boolean> names = bool("translate_keys", true), live = bool("live", true);
    private final List<Setting<?>> settings = List.of(reach, width, opacity, side, names, live);
    private final EntityDataSession session = EntityDataSession.INSTANCE;
    private final FeatureRegistrar registrar;
    private final PanelPlace place;
    private DataPanel panel;

    /** The riding hotkey; no default key. It needs the editor on, whose tick and outline carry it. */
    private final ActionFeature ride = new ActionFeature() {
        public String id() { return "entity_data_editor_ride"; }
        public String category() { return "tools"; }
        public boolean listed() { return false; }
        public String parentId() { return "entity_data_editor"; }
        public boolean requiresWorld() { return true; }
        public void execute() {
            var client = MinecraftClient.getInstance();
            if (client.player == null) return;
            if (!active) { Act.tell("mc.ui.data.ride.off_editor"); return; }
            var aimed = EntityDataSession.pick(client, reach.get());
            session.riding.press(aimed == null ? client.player : aimed, (bad, text) -> client.player.sendMessage(text, true));
            session.version++;
        }
    };

    private EntityDataEditor(FeatureRegistrar registrar) {
        this.registrar = registrar;
        place = new PanelPlace(registrar, id());
    }

    /** Made on first use, on the render thread: the panel's text fields need the game's font. */
    private DataPanel panel() {
        if (panel == null) panel = new DataPanel(session, "entity", opacity::get, names::get, live::get, () -> {
            var key = ClickGui.cursor();
            return key == null ? "" : registrar.key(key);
        });
        return panel;
    }

    public static void register(FeatureRegistrar registrar) {
        var editor = new EntityDataEditor(registrar);
        registrar.register(editor);
        registrar.register(editor.ride);
        LocalEntities.install();
        ClickGui.addLayer(editor.new Layer());
    }

    public String id() { return "entity_data_editor"; }
    public String category() { return "tools"; }
    public boolean requiresWorld() { return true; }
    public List<Setting<?>> settings() { return settings; }

    // Cursor layers remain registered while paused. Follow actual activation, including held keys.
    private boolean active;

    @Override public void onEnable() { active = true; }

    @Override public void onDisable() {
        active = false;
        place.cancel();
        session.reset();
        if (panel != null) panel.closed();
    }

    @Override public void tick() { session.tick(MinecraftClient.getInstance(), reach.get()); }

    /**
     * Never past the middle of the screen, so the crosshair and what it points at stay clear of the panel; at its
     * own place on the left it ends above the chat (its height as the chat settings make it, 40 px over the bottom
     * as vanilla draws it), keeping at least a few rows in a small window. Moved or pulled longer, it reaches down
     * to the bottom.
     */
    private void layout(int sw, int sh) {
        int w = Math.max(150, Math.min(width.get(), sw / 2 - 14));
        boolean left = side.get().equals("left");
        int x = place.x(left ? 4 : sw - w - 4, w, sw), y = place.y(TOP, sh);
        int bottom = sh - 6, chosen = place.height();
        if (left && !place.custom() && chosen <= 0) {
            var chat = MinecraftClient.getInstance().inGameHud.getChatHud();
            bottom = sh - 40 - (int) Math.ceil(chat.getHeight() * chat.getChatScale()) - 4;
        }
        panel().layout(x, y, w, bottom - y, chosen);
    }

    @Override public void renderHud(DrawContext ctx, float tickDelta) {
        var client = MinecraftClient.getInstance();
        if (client.options.hudHidden || client.player == null || ClickGui.cursorOpen()) return;
        layout(ctx.getScaledWindowWidth(), ctx.getScaledWindowHeight());
        panel().render(ctx, -1, -1, false);
    }

    /** The shown entity's hitbox where it is drawn this frame, through walls, and the chosen passenger's. */
    @Override public void renderWorld(WorldRenderContext ctx) {
        var client = MinecraftClient.getInstance();
        if (client.options.hudHidden || client.player == null) return;
        var rider = session.riding.passenger();
        if (rider != session.entity) outline(ctx, session.entity, session.outline());
        outline(ctx, rider, EntityDataSession.RIDER);
    }

    private static void outline(WorldRenderContext ctx, Entity e, int rgb) {
        var client = MinecraftClient.getInstance();
        if (e == null || e.isRemoved()) return;
        // The player's own box in first person is around the camera: lines across the view, and nothing to find.
        if (e == client.getCameraEntity() && client.options.getPerspective().isFirstPerson()) return;
        var lerped = e.getLerpedPos(ctx.tickDelta());
        BlockOutline.draw(ctx, e.getBoundingBox().offset(lerped.subtract(e.getPos())), rgb);
    }

    private final class Layer implements CursorLayer {
        @Override public boolean shown() { return active && MinecraftClient.getInstance().player != null; }
        @Override public void layout(int w, int h) { EntityDataEditor.this.layout(w, h); }
        @Override public void render(DrawContext ctx, int mx, int my) { panel().render(ctx, mx, my, true); }
        /**
         * The bottom edge pulls the panel (left) or gives it back its own height (right), the title row moves it or
         * puts it back; the rest goes to the panel.
         */
        @Override public boolean press(double mx, double my, int button) {
            var p = panel();
            if (p.grip(mx, my) && (button == 0 || button == 1)) {
                p.closed();
                place.pressEdge(my, button, p.y, p.h);
                return true;
            }
            if (p.head(mx, my) && (button == 0 || button == 1)) {
                p.closed();
                place.press(mx, my, button, p.x, p.y);
                return true;
            }
            return p.press(mx, my, button);
        }
        @Override public void pressedElsewhere() { panel().closed(); }
        @Override public void drag(double mx, double my, int button) {
            if (place.moving()) place.drag(mx, my);
            else if (place.sizing()) place.pull(my, panel().y);
            else panel().drag(mx, my, button);
        }
        @Override public void release(double mx, double my, int button) {
            if (place.moving()) place.release(panel().x, panel().y);
            else if (place.sizing()) place.endPull(panel().h);
            else panel().release(mx, my, button);
        }
        @Override public boolean scroll(double mx, double my, double amount, boolean shift) { return panel().scroll(mx, my, amount); }
        @Override public boolean keyPressed(int keyCode, int scanCode, int modifiers) { return panel().keyPressed(keyCode, scanCode, modifiers); }
        @Override public boolean charTyped(char chr, int modifiers) { return panel().charTyped(chr, modifiers); }
        @Override public boolean typing() { return panel().typing(); }
        @Override public void opened() { session.screenOpen = true; }
        @Override public void closed() {
            session.screenOpen = false;
            place.cancel();
            panel().closed();
        }
    }
}
