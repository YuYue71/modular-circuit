package tw.yuyue.modularcircuit.visual;

import java.util.List;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;
import tw.yuyue.modularcircuit.api.*;
import static tw.yuyue.modularcircuit.api.Setting.*;

/** HUD list of the overlays drawing right now, each with its frame shape and color. */
final class OverlayLegend implements ToggleFeature, HudRenderer {
    private final Setting<String> side = choice("side", "left", "left", "right");
    private final Setting<Integer> scale = integer("scale", 100, 50, 200);
    final Solo solo = new Solo();

    public String id() { return "overlay_legend"; }
    public String category() { return "visual"; }
    public boolean requiresWorld() { return true; }
    public List<Setting<?>> settings() { return List.of(side, scale); }

    public void renderHud(DrawContext ctx, float delta) {
        var client = MinecraftClient.getInstance();
        if (client.options.hudHidden) return;
        var rows = FrameStyle.active();
        var font = client.textRenderer;
        String solo = FrameStyle.solo;
        float k = scale.get() / 100f;
        var title = Text.translatable(solo == null ? "mc.ui.legend" : "mc.ui.legend_solo");
        int width = font.getWidth(title);
        for (var s : rows) width = Math.max(width, 20 + font.getWidth(Text.translatable("mc.feature." + s.layer + ".name")));
        int h = 12 + Math.max(1, rows.size()) * 11;
        int screenW = (int) (ctx.getScaledWindowWidth() / k), screenH = (int) (ctx.getScaledWindowHeight() / k);
        int x = side.get().equals("right") ? screenW - width - 8 : 4, y = Math.max(4, screenH / 3 - h / 2);
        ctx.getMatrices().push();
        ctx.getMatrices().scale(k, k, 1);
        ctx.fill(x - 2, y - 2, x + width + 4, y + h, 0x88000000);
        ctx.drawTextWithShadow(font, title, x, y, 0xFFD24D);
        if (rows.isEmpty()) ctx.drawTextWithShadow(font, Text.translatable("mc.ui.legend_empty"), x, y + 12, 0x9A9A9A);
        int row = y + 12;
        for (var s : rows) {
            boolean faded = solo != null && !solo.equals(s.layer);
            int rgb = s.sample(), color = (faded ? 0x55000000 : 0xFF000000) | rgb;
            swatch(ctx, x, row, s, color);
            ctx.drawTextWithShadow(font, Text.translatable("mc.feature." + s.layer + ".name"), x + 20, row,
                    faded ? 0x707070 : solo != null ? 0xFFFFFF : 0xE0E0E0);
            row += 11;
        }
        ctx.getMatrices().pop();
    }

    /** A 14 x 8 picture of the frame shape. */
    private static void swatch(DrawContext ctx, int x, int y, FrameStyle s, int c) {
        int l = x, t = y, r = x + 14, b = y + 8;
        if (s.glows()) {
            ctx.fill(l - 2, t - 2, r + 2, b + 2, (c & 0xFFFFFF) | 0x22000000);
            ctx.fill(l - 1, t - 1, r + 1, b + 1, (c & 0xFFFFFF) | 0x33000000);
            c = (c & 0xFF000000) | FrameStyle.core(c & 0xFFFFFF);
        }
        switch (s.frame()) {
            case DASHED -> {
                for (int i = l; i < r; i += 4) { ctx.fill(i, t, Math.min(i + 2, r), t + 1, c); ctx.fill(i, b - 1, Math.min(i + 2, r), b, c); }
                for (int j = t; j < b; j += 4) { ctx.fill(l, j, l + 1, Math.min(j + 2, b), c); ctx.fill(r - 1, j, r, Math.min(j + 2, b), c); }
            }
            case CORNERS -> {
                for (int[] p : new int[][]{{l, t, 1, 1}, {r, t, -1, 1}, {l, b, 1, -1}, {r, b, -1, -1}}) {
                    int px = p[0], py = p[1];
                    ctx.fill(Math.min(px, px + 4 * p[2]), p[3] > 0 ? py : py - 1, Math.max(px, px + 4 * p[2]), p[3] > 0 ? py + 1 : py, c);
                    ctx.fill(p[2] > 0 ? px : px - 1, Math.min(py, py + 3 * p[3]), p[2] > 0 ? px + 1 : px, Math.max(py, py + 3 * p[3]), c);
                }
            }
            case FILL -> { ctx.fill(l, t, r, b, (c & 0xFFFFFF) | 0x55000000); outline(ctx, l, t, r, b, c); }
            case INSET -> { outline(ctx, l, t, r, b, (c & 0xFFFFFF) | 0x40000000); outline(ctx, l + 4, t + 2, r - 4, b - 2, c); }
            default -> outline(ctx, l, t, r, b, c);
        }
    }

    private static void outline(DrawContext ctx, int l, int t, int r, int b, int c) {
        ctx.fill(l, t, r, t + 1, c); ctx.fill(l, b - 1, r, b, c);
        ctx.fill(l, t, l + 1, b, c); ctx.fill(r - 1, t, r, b, c);
    }

    /** Each press shows the next drawing overlay alone and fades the rest. After the last one, all return. */
    static final class Solo implements ActionFeature {
        public String id() { return "overlay_solo"; }
        public String category() { return "visual"; }
        public boolean listed() { return false; }
        public String parentId() { return "overlay_legend"; }
        public boolean requiresWorld() { return true; }
        public void execute() {
            var rows = FrameStyle.active();
            String current = FrameStyle.solo, next = null;
            if (current == null) { if (!rows.isEmpty()) next = rows.get(0).layer; }
            else for (int i = 0; i < rows.size(); i++)
                if (rows.get(i).layer.equals(current)) { next = i + 1 < rows.size() ? rows.get(i + 1).layer : null; break; }
            FrameStyle.solo = next;
            var player = MinecraftClient.getInstance().player;
            if (player != null) player.sendMessage(next == null ? Text.translatable("mc.ui.solo_off")
                    : Text.translatable("mc.ui.solo_on", Text.translatable("mc.feature." + next + ".name")), true);
        }
    }
}
