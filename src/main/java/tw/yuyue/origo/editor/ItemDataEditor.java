package tw.yuyue.origo.editor;

import java.util.List;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.gui.screen.recipebook.RecipeBookProvider;
import net.minecraft.screen.slot.Slot;
import tw.yuyue.origo.api.*;
import tw.yuyue.origo.core.Shortcut;
import tw.yuyue.origo.gui.ClickGui;
import tw.yuyue.origo.gui.theme.Theme;
import tw.yuyue.origo.mixin.HandledScreenAccessor;
import static tw.yuyue.origo.api.Setting.*;

/**
 * Item data editor: while it is on, every container screen (the inventory, chests, furnaces and the rest) shows a
 * panel beside the container with the data (NBT) of the item under the mouse (user decision: inside the screens,
 * no key to open it). Moving onto the panel keeps the last item, so its rows can be read, searched and copied.
 * Holding the cursor key (Cursor mode) and left clicking a slot locks the panel on that slot (user decision), so
 * the mouse can go anywhere; the same on the locked slot or off any slot lets go. The click never reaches the
 * screen, so nothing is picked up.
 * The panel takes the side with more room next to the container, leaving the recipe book alone, and is not drawn
 * when neither side is wide enough (a large GUI scale on a small window). Its title row drags it anywhere (user
 * decision, as the quick panels), kept for later sessions, where it is drawn whatever the room beside the
 * container; a right click on the title row puts it back (PanelPlace). Its bottom edge pulls it longer or shorter the
 * same way. Send at once (live, on by default, user decision) sends a switch, a button, a pick or Enter without
 * Apply.
 * Input: Fabric's screen events give the panel the mouse presses, releases, the wheel and keys over or for it
 * first; characters come through KeyboardCharMixin while a field of the panel has the keyboard, since Fabric has
 * no character event. Fabric has no drag event either: while a press the panel took is held, each frame hands the
 * pointer to the move or to the raw text's selection instead.
 * Depends on: ItemDataSession, DataPanel, PanelPlace, HandledScreenAccessor, core.Shortcut (held keys),
 * gui.ClickGui (the cursor key), Fabric screen API v1. Registered by Features.
 */
public final class ItemDataEditor implements ToggleFeature {
    /** Narrowest panel worth drawing. */
    private static final int MIN_W = 100, RECIPE_BOOK_W = 147;
    private static ItemDataEditor instance;
    private final Setting<Integer> width = integer("width", 220, 120, 400), opacity = integer("opacity", 92, 30, 100);
    private final Setting<Boolean> names = bool("translate_keys", true), live = bool("live", true);
    private final List<Setting<?>> settings = List.of(width, opacity, names, live);
    private final ItemDataSession session = new ItemDataSession();
    private final FeatureRegistrar registrar;
    private final PanelPlace place;
    /** The slot clicked to lock, as the screen shows it (the creative tab's wrapper), for its frame. */
    private Slot lockedView;
    private DataPanel panel;
    /** Whether the panel was laid out in the screen's last frame; input goes to it only then. */
    private boolean placed;
    /**
     * Set while a press the panel took is held: its release is kept from the screen too, which would otherwise read
     * a release over the panel as one outside the container (HandledScreen.mouseReleased) after a press it never saw.
     */
    private int pressed = -1;
    private boolean active;

    private ItemDataEditor(FeatureRegistrar registrar) {
        this.registrar = registrar;
        place = new PanelPlace(registrar, id());
        session.lockKey = this::cursorKey;
    }

    /** The cursor key as the settings store it ("LEFT_ALT"); "" when unbound. */
    private String cursorKey() {
        var key = ClickGui.cursor();
        String value = key == null ? null : registrar.key(key);
        return value == null ? "" : value;
    }

    private DataPanel panel() {
        if (panel == null) panel = new DataPanel(session, "item", opacity::get, names::get, live::get, null);
        return panel;
    }

    public static void register(FeatureRegistrar registrar) {
        var editor = new ItemDataEditor(registrar);
        instance = editor;
        registrar.register(editor);
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (screen instanceof HandledScreen<?> handled) editor.attach(handled);
        });
    }

    public String id() { return "item_data_editor"; }
    public String category() { return "tools"; }
    public boolean requiresWorld() { return true; }
    public List<Setting<?>> settings() { return settings; }

    /** Screen hooks outlive activation. Respect the master switch and hold/inverse bindings. */
    @Override public void onEnable() { active = true; }

    private boolean on() { return active; }

    @Override public void onDisable() {
        active = false;
        lockedView = null;
        pressed = -1;
        session.reset();
        placed = false;
        place.cancel();
        if (panel != null) panel.closed();
    }

    @Override public void tick() {
        var client = MinecraftClient.getInstance();
        if (!client.isWindowFocused() && pressed >= 0) {
            pressed = -1;
            place.cancel();
            if (panel != null) panel.closed();
        }
        if (client.currentScreen instanceof HandledScreen<?> handled) session.tick(handled);
        else session.reset();
    }

    /** Listeners for one screen; AFTER_INIT runs again on resize, and Fabric drops a screen's listeners on init. */
    private void attach(HandledScreen<?> screen) {
        ScreenEvents.afterRender(screen).register((s, ctx, mx, my, delta) -> render(screen, ctx, mx, my));
        ScreenMouseEvents.allowMouseClick(screen).register((s, mx, my, button) -> {
            if (!on()) return true;
            if (pressed >= 0) return false;
            var p = panel();
            if (placed && p.grip(mx, my) && (button == 0 || button == 1)) {
                p.closed();
                place.pressEdge(my, button, p.y, p.h);
                pressed = button;
            } else if (placed && p.head(mx, my) && (button == 0 || button == 1)) {
                p.closed();
                place.press(mx, my, button, p.x, p.y);
                pressed = button;
            } else if (button == 0 && !(placed && p.over(mx, my)) && Shortcut.held(cursorKey())) {
                // Cursor key + left click: lock on the slot under the pointer, or let go off any slot.
                var view = ((HandledScreenAccessor) screen).origo$focusedSlot();
                session.lock(view);
                lockedView = session.locked == null ? null : view;
                pressed = button;
            } else if (placed && p.press(mx, my, button)) pressed = button;
            return pressed < 0;
        });
        ScreenMouseEvents.allowMouseRelease(screen).register((s, mx, my, button) -> {
            if (pressed < 0) return true;
            if (button != pressed) return false;
            pressed = -1;
            if (place.moving()) place.release(panel().x, panel().y);
            else if (place.sizing()) place.endPull(panel().h);
            else panel().release(mx, my, button);
            return false;
        });
        ScreenMouseEvents.allowMouseScroll(screen).register((s, mx, my, h, v) -> !(placed && on() && panel().scroll(mx, my, v)));
        ScreenKeyboardEvents.allowKeyPress(screen).register((s, key, scan, mods) -> !(placed && on() && panel().keyPressed(key, scan, mods)));
        ScreenEvents.remove(screen).register(s -> {
            placed = false;
            pressed = -1;
            lockedView = null;
            place.cancel();
            if (panel != null) panel.closed();
        });
    }

    private void render(HandledScreen<?> screen, DrawContext ctx, int mx, int my) {
        placed = false;
        if (!on() || MinecraftClient.getInstance().player == null) return;
        var p = panel();
        // No drag event: a held press follows the pointer here, moving or pulling the panel or selecting in the raw text.
        if (place.moving()) place.drag(mx, my);
        else if (place.sizing()) place.pull(my, p.y);
        else if (pressed == 0) p.drag(mx, my, 0);
        var a = (HandledScreenAccessor) screen;
        int sw = screen.width, sh = screen.height, gx = a.origo$x(), gy = a.origo$y(), gw = a.origo$backgroundWidth();
        int x, y = 4, w;
        if (place.custom()) {
            w = Math.min(width.get(), sw - 8);
            x = place.x(4, w, sw);
            y = place.y(4, sh);
        } else {
            int leftEdge = 4;
            if (screen instanceof RecipeBookProvider book && book.getRecipeBookWidget().isOpen()) leftEdge = gx - RECIPE_BOOK_W - 4;
            int left = gx - 4 - leftEdge, right = sw - (gx + gw) - 8;
            int room = Math.max(left, right);
            if (room < MIN_W) return;
            w = Math.min(width.get(), room);
            x = right >= left ? gx + gw + 4 : gx - 4 - w;
        }
        p.layout(x, y, w, sh - 4 - y, place.height());
        // Above the screen's items and tooltips, so the panel is never half covered by a slot.
        ctx.getMatrices().push();
        ctx.getMatrices().translate(0, 0, 400);
        var view = lockedView;
        if (view != null && session.locked != null && screen.getScreenHandler().slots.contains(view))
            Theme.frame(ctx, gx + view.x - 1, gy + view.y - 1, 18, 18, Theme.ACCENT);
        p.render(ctx, mx, my, true);
        ctx.getMatrices().pop();
        placed = true;
    }

    /** KeyboardCharMixin: a typed character for a field of the panel; true when it took it. */
    public static boolean charTyped(char c, int modifiers) {
        var e = instance;
        return e != null && e.placed && e.on() && MinecraftClient.getInstance().currentScreen instanceof HandledScreen<?>
                && e.panel().charTyped(c, modifiers);
    }
}
