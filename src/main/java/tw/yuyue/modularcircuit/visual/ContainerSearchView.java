package tw.yuyue.modularcircuit.visual;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Box;
import tw.yuyue.modularcircuit.analysis.ContainerContents.Query;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.play.Act;
import tw.yuyue.modularcircuit.play.ContainerSearch;
import tw.yuyue.modularcircuit.play.ContainerSearch.Result;
import tw.yuyue.modularcircuit.play.ContainerSearch.State;
import static tw.yuyue.modularcircuit.api.Setting.*;

/**
 * "Rummage" feature (2.0, id container_search; named Container search up to 2.3.0): settings, markers and the HUD
 * list. The search text takes item ids or whole item names in the game's language (see ContainerContents.Query).
 * The data, the sources and the rules of what a vanilla server allows live in play.ContainerSearch; this class
 * turns the search text into a query and the engine's snapshot into outlines with a count label (visible through
 * blocks like the other overlays) and a short list of the nearest matches.
 * Marker looks: green full frame for fresh data, an amber and slightly larger frame for stale data, a small grey
 * cube for containers whose contents are unknown (optional).
 * Depends on: play.ContainerSearch, ContainerContents.Query, Registries.ITEM (ids and names), Painter, FrameStyle,
 * OverlayStyle, Act (messages). Client and render thread only.
 */
public final class ContainerSearchView implements ToggleFeature, WorldRenderer, HudRenderer {
    private static final int FRESH = 0x7CFF6B, STALE = 0xFFB347, UNKNOWN = 0x9AA5B1;
    private static final String LAYER = "container_search";

    private final Setting<String> target = string("target", "", 256);
    private final Setting<Integer> radius = integer("radius", 24, 4, 64), limit = integer("marker_limit", 64, 1, 256),
            hudCount = integer("hud_count", 5, 1, 10);
    private final Setting<Integer> interval = millis("query_interval_ms", 100, 20, 5000),
            stale = millis("stale_ms", 30000, 1000, 600000),
            openPause = millis("open_pause_ms", 0, 0, 5000);
    private final Setting<Integer> openFlight = integer("opens_in_flight", 2, 1, 4);
    private final Setting<Boolean> autoOpen = bool("auto_open", false), unknown = bool("show_unknown", false),
            hud = bool("hud", true), xray = bool("xray", true);
    private final Setting<Integer> opacity = integer("opacity", 85, 10, 100), background = integer("background", 47, 0, 100);
    private final FrameStyle style = FrameStyle.create(LAYER);
    private final List<Setting<?>> settings;

    /** Sets the search text to the item in hand, for a quick key. */
    public final ActionFeature pick = new ActionFeature() {
        public String id() { return "container_search_target"; }
        public String category() { return "visual"; }
        public boolean listed() { return false; }
        public String parentId() { return "container_search"; }
        public boolean requiresWorld() { return true; }
        public void execute() {
            var player = MinecraftClient.getInstance().player;
            if (player == null) return;
            var stack = player.getMainHandStack().isEmpty() ? player.getOffHandStack() : player.getMainHandStack();
            if (stack.isEmpty()) { Act.tell("mc.ui.container_search_no_item"); return; }
            var id = Registries.ITEM.getId(stack.getItem()).toString();
            target.parse(id);
            Act.tell("mc.ui.container_search_target", stack.getName());
        }
    };

    /** The search text and game language the query was parsed with; names resolve in the language. */
    private String parsedText = null, parsedLanguage = null;
    private Query query = Query.NONE;

    /** Tells a switch-off by the player from a pause (another world object, the master switch, a locked tier). */
    private final FeatureRegistrar registrar;

    ContainerSearchView(FeatureRegistrar registrar) {
        this.registrar = registrar;
        var list = new ArrayList<Setting<?>>(List.of(target, radius, autoOpen, openPause, openFlight, interval, stale, limit, unknown, hud, hudCount,
                opacity, xray, background));
        list.addAll(style.settings());
        settings = List.copyOf(list);
    }

    /** Registers the feature and its quick key, and the engine's client events. */
    public static void register(FeatureRegistrar registrar) {
        ContainerSearch.install();
        var view = new ContainerSearchView(registrar);
        registrar.register(view);
        registrar.register(view.pick);
    }

    public String id() { return "container_search"; }
    public String category() { return "visual"; }
    public boolean requiresWorld() { return true; }
    public List<Setting<?>> settings() { return settings; }

    private static String tr(String key, Object... args) {
        return I18n.translate("mc.feature.container_search." + key, args);
    }

    public void onEnable() {
        if (target.get().isBlank()) Act.tell("mc.ui.container_search_no_target");
    }

    /**
     * Switched off by the player: everything read is forgotten, so switching on again reads anew. Paused while it
     * stays switched on (FeatureManager.leaveWorld runs on every new world object, a portal trip included, and the
     * master switch and the tier locks pause too): only the work in flight stops and the memory stays.
     */
    public void onDisable() {
        if (registrar.enabled(this)) ContainerSearch.pause();
        else ContainerSearch.reset();
    }

    public void tick() {
        String text = target.get();
        String language = MinecraftClient.getInstance().getLanguageManager().getLanguage();
        if (!text.equals(parsedText) || !language.equals(parsedLanguage)) {
            parsedText = text;
            parsedLanguage = language;
            // Built on the first token that needs it, at most once per parse.
            var named = new Object() { Map<String, Set<String>> map; };
            query = Query.parse(text, id -> {
                var ident = Identifier.tryParse(id);
                return ident != null && Registries.ITEM.containsId(ident);
            }, name -> {
                if (named.map == null) named.map = itemNames();
                return named.map.getOrDefault(name, Set.of());
            });
        }
        ContainerSearch.tick(new ContainerSearch.Config(radius.get(), interval.get(), stale.get(), limit.get(),
                autoOpen.get(), openPause.get(), openFlight.get(), unknown.get(), query));
    }

    /**
     * Every item's display name in the current game language (trimmed, lower case) to the ids that carry it, so a
     * whole name in the search text means exactly those items. Built only when a parse meets a token that is not an
     * id: about 1300 items, a translation lookup each. Names that depend on the stack (potions, heads) use the
     * item's plain name.
     */
    private static Map<String, Set<String>> itemNames() {
        var out = new HashMap<String, Set<String>>();
        for (var item : Registries.ITEM) {
            if (item == Items.AIR) continue;
            String name = item.getName().getString().trim().toLowerCase(Locale.ROOT);
            if (!name.isEmpty()) out.computeIfAbsent(name, k -> new LinkedHashSet<>()).add(Registries.ITEM.getId(item).toString());
        }
        return out;
    }

    public void renderWorld(WorldRenderContext ctx) {
        var client = MinecraftClient.getInstance();
        if (client.options.hudHidden || client.player == null) return;
        var snapshot = ContainerSearch.snapshot();
        if (snapshot.matches().isEmpty() && snapshot.unknown().isEmpty()) return;
        try (var p = new Painter(ctx, OverlayStyle.xray(xray.get()), OverlayStyle.opacity(opacity.get()),
                OverlayStyle.background(background.get()))) {
            p.layer = LAYER;
            for (var r : snapshot.unknown()) {
                p.outline(box(r).contract(.3), UNKNOWN);
                p.label(r.pos(), 1.15, 0, r.loot() ? tr("loot") : "?", UNKNOWN);
            }
            for (var r : snapshot.matches()) {
                boolean old = r.state() == State.STALE;
                int color = old ? STALE : FRESH;
                p.outline(old ? box(r).expand(.03) : box(r), color);
                p.label(r.pos(), 1.25, 0, "x" + r.count() + (r.partial() ? "+" : "") + (old ? " ?" : ""), color);
            }
        }
    }

    /** The block, or both blocks of a double chest, with edges a hair outside so they show on solid surfaces. */
    private static Box box(Result r) {
        var box = new Box(r.pos());
        if (r.partner() != null) box = box.union(new Box(r.partner()));
        return box.expand(.02);
    }

    public void renderHud(DrawContext ctx, float tickDelta) {
        var client = MinecraftClient.getInstance();
        if (!hud.get() || client.options.hudHidden || client.player == null) return;
        var snapshot = ContainerSearch.snapshot();
        var font = client.textRenderer;
        int y = 40;
        ctx.drawText(font, tr("hud_line", tr("source." + snapshot.source().key()), snapshot.known(), snapshot.total(),
                snapshot.matches().size()), 4, y, 0xB0E6EBEF, true);
        int shown = Math.min(hudCount.get(), snapshot.matches().size());
        for (int i = 0; i < shown; i++) {
            var r = snapshot.matches().get(i);
            y += font.fontHeight + 2;
            String line = String.format(Locale.ROOT, "%d %d %d  %s  x%d%s  %.0fm", r.pos().getX(), r.pos().getY(), r.pos().getZ(),
                    tr("kind." + r.kind().key()), r.count(), r.partial() ? "+" : "", r.distance());
            ctx.drawText(font, line, 4, y, (r.state() == State.STALE ? STALE : FRESH) | 0xFF000000, true);
        }
    }
}
