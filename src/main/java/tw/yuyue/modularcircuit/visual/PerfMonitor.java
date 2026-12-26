package tw.yuyue.modularcircuit.visual;

import java.util.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.resource.language.I18n;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.core.FeatureManager;
import static tw.yuyue.modularcircuit.api.Setting.*;

/**
 * Performance monitor (2.0): the costliest running features over the last second, split into
 * tick, world render and HUD time, plus FPS. Turns on FeatureManager.profiling while enabled.
 */
public final class PerfMonitor implements ToggleFeature, HudRenderer {
    private final Setting<Integer> rows = integer("rows", 6, 1, 20);
    private final Setting<String> side = choice("side", "top_left", "top_left", "top_right");
    private List<Map.Entry<String, long[]>> shown = List.of();
    private long window = System.nanoTime(), frames;
    private int fps;

    public String id() { return "perf_monitor"; }
    public String category() { return "visual"; }
    public List<Setting<?>> settings() { return List.of(rows, side); }
    public void onEnable() { FeatureManager.profiling = true; FeatureManager.takeCosts(); window = System.nanoTime(); }
    public void onDisable() { FeatureManager.profiling = false; shown = List.of(); }

    public void renderHud(DrawContext ctx, float delta) {
        frames++;
        long now = System.nanoTime();
        if (now - window >= 1_000_000_000L) {
            double seconds = (now - window) / 1e9;
            fps = (int) Math.round(frames / seconds);
            var costs = new ArrayList<>(FeatureManager.takeCosts().entrySet());
            for (var e : costs) for (int i = 0; i < 3; i++) e.getValue()[i] = (long) (e.getValue()[i] / seconds);
            costs.sort((a, b) -> Long.compare(b.getValue()[0] + b.getValue()[1] + b.getValue()[2], a.getValue()[0] + a.getValue()[1] + a.getValue()[2]));
            shown = costs;
            window = now;
            frames = 0;
        }
        var font = MinecraftClient.getInstance().textRenderer;
        var lines = new ArrayList<String>();
        lines.add(I18n.translate("mc.ui.perf_title", fps));
        for (int i = 0; i < Math.min(rows.get(), shown.size()); i++) {
            var e = shown.get(i);
            long[] c = e.getValue();
            lines.add(String.format(Locale.ROOT, "%s  %.2f / %.2f / %.2f ms",
                    I18n.translate("mc.feature." + e.getKey() + ".name"), c[0] / 1e6, c[1] / 1e6, c[2] / 1e6));
        }
        if (shown.isEmpty()) lines.add(I18n.translate("mc.ui.perf_idle"));
        int w = 0;
        for (String l : lines) w = Math.max(w, font.getWidth(l));
        int x = side.get().equals("top_right") ? ctx.getScaledWindowWidth() - w - 8 : 4, y = 4;
        ctx.fill(x - 3, y - 2, x + w + 3, y + lines.size() * 10, 0xA0050609);
        for (int i = 0; i < lines.size(); i++) ctx.drawText(font, lines.get(i), x, y + i * 10, i == 0 ? 0xE2C28A : 0xE6EBEF, false);
    }
}
