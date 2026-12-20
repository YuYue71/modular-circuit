package tw.yuyue.modularcircuit.api;

import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;

@FunctionalInterface
public interface WorldRenderer {
    void renderWorld(WorldRenderContext context);
}
