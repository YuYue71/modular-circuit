package tw.yuyue.origo.api;

import net.minecraft.client.gui.DrawContext;

@FunctionalInterface
public interface HudRenderer {
    void renderHud(DrawContext context, float tickDelta);
}
