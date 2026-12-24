package tw.yuyue.modularcircuit.visual;

import java.util.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.ClientBossBar;
import net.minecraft.particle.ParticleEffect;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import tw.yuyue.modularcircuit.api.*;
import static tw.yuyue.modularcircuit.api.Setting.*;

/** 1.4.1 local brightness, render filters, boss bar stacking and name protection. Display only. */
public final class ScreenFilters {
    private ScreenFilters() {}
    static Fullbright bright;
    static NoRender filter;
    static BossStack bosses;
    static NameProtect names;

    static void register(FeatureRegistrar r) {
        r.register(new Fullbright());
        r.register(new NoRender());
        r.register(new BossStack());
        r.register(new NameProtect());
    }

    abstract static class Screen implements ToggleFeature {
        public String category() { return "visual"; }
    }

    static final class Fullbright extends Screen {
        // Percent on the vanilla brightness scale: 100% is the "Bright" slider end. Past a few thousand the picture stops changing.
        final Setting<Integer> level = integer("gamma", 1600, 100, 100000);
        public String id() { return "fullbright"; }
        public List<Setting<?>> settings() { return List.of(level); }
        public void onEnable() { bright = this; }
        public void onDisable() { if (bright == this) bright = null; }
    }

    /** Gamma for the lightmap only. The world light data that light overlays read is unchanged. */
    public static Object gamma(Object original) {
        var f = bright;
        return f == null ? original : Double.valueOf(f.level.get() / 100.0);
    }

    static final class NoRender extends Screen {
        final Setting<Boolean> particles = bool("particles", true), explosions = bool("explosions", false),
                fire = bool("fire", false), pumpkin = bool("pumpkin", false), underwater = bool("underwater", false),
                totem = bool("totem", false), nausea = bool("nausea", false), hurt = bool("hurt_tilt", false);
        public String id() { return "no_render"; }
        public List<Setting<?>> settings() { return List.of(particles, explosions, fire, pumpkin, underwater, totem, nausea, hurt); }
        public void onEnable() { filter = this; }
        public void onDisable() { if (filter == this) filter = null; }
    }

    public static boolean hideParticle(ParticleEffect effect) {
        var f = filter;
        if (f == null) return false;
        if (f.particles.get()) return true;
        var type = effect.getType();
        return f.explosions.get() && (type == ParticleTypes.EXPLOSION || type == ParticleTypes.EXPLOSION_EMITTER);
    }
    public static boolean hideFire() { return filter != null && filter.fire.get(); }
    public static boolean hideUnderwater() { return filter != null && filter.underwater.get(); }
    public static boolean hideTotem() { return filter != null && filter.totem.get(); }
    public static boolean hideNausea() { return filter != null && filter.nausea.get(); }
    public static boolean hideHurtTilt() { return filter != null && filter.hurt.get(); }
    private static final Identifier PUMPKIN = new Identifier("textures/misc/pumpkinblur.png"),
            SNOW = new Identifier("textures/misc/powder_snow_outline.png");
    public static boolean hideOverlay(Identifier texture) {
        return filter != null && filter.pumpkin.get() && (PUMPKIN.equals(texture) || SNOW.equals(texture));
    }

    static final class BossStack extends Screen {
        final Setting<Boolean> expand = bool("expand_mixed", true);
        public String id() { return "boss_stack"; }
        public List<Setting<?>> settings() { return List.of(expand); }
        public void onEnable() { bosses = this; }
        public void onDisable() { if (bosses == this) bosses = null; }
    }

    public interface BarDrawer { void draw(DrawContext ctx, int x, int y, ClientBossBar bar); }

    /** Returns false to let vanilla draw. Same names merge. Different progress stays separate when expand is on. */
    public static boolean drawBosses(DrawContext ctx, Collection<ClientBossBar> bars, BarDrawer drawer) {
        var stack = bosses;
        if (stack == null || bars.isEmpty()) return false;
        var groups = new LinkedHashMap<String, List<ClientBossBar>>();
        for (var bar : bars) {
            String key = bar.getName().getString();
            if (stack.expand.get()) key += "\0" + Math.round(bar.getPercent() * 100);
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(bar);
        }
        var client = MinecraftClient.getInstance();
        int width = ctx.getScaledWindowWidth(), y = 12;
        for (var group : groups.values()) {
            var bar = group.get(0);
            int x = width / 2 - 91;
            drawer.draw(ctx, x, y, bar);
            Text name = group.size() > 1 ? bar.getName().copy().append(Text.literal(" x" + group.size()).formatted(Formatting.YELLOW)) : bar.getName();
            int w = client.textRenderer.getWidth(name);
            ctx.drawTextWithShadow(client.textRenderer, name, width / 2 - w / 2, y - 9, 0xFFFFFF);
            y += 19;
            if (y >= ctx.getScaledWindowHeight() / 3) break;
        }
        return true;
    }

    static final class NameProtect extends Screen {
        final Setting<String> alias = string("alias", "Player", 32);
        public String id() { return "name_protect"; }
        public List<Setting<?>> settings() { return List.of(alias); }
        public void onEnable() { names = this; }
        public void onDisable() { if (names == this) names = null; }
    }

    /** Replaces the local player's name in drawn text. Server data and other clients are unaffected. */
    public static String protect(String text) {
        var n = names;
        if (n == null || text == null || text.isEmpty()) return text;
        String own = MinecraftClient.getInstance().getSession().getUsername();
        return own.length() < 2 || !text.contains(own) ? text : text.replace(own, n.alias.get());
    }
}
