package tw.yuyue.modularcircuit.visual;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.*;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.block.BlockRenderType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.*;
import net.minecraft.client.render.model.BakedQuad;
import net.minecraft.client.texture.SpriteAtlasTexture;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.*;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

/** Reuse vanilla baked faces, without re-running block entity renderers or fluid simulation. */
final class GhostModels {
    private record Face(BlockPos pos,BakedQuad quad,int color) {}
    private final List<Face> faces=new ArrayList<>();
    private final BufferBuilder buffer=new BufferBuilder(65536);
    private static final Direction[] SIDES=Direction.values();
    private int delay;
    void clear() { delay=0; faces.clear(); }

    void retain(SelectiveRendering.Bounds bounds) {
        faces.removeIf(face -> !bounds.contains(face.pos.getX(),face.pos.getY(),face.pos.getZ()));
    }

    void tick(ClientWorld world,SelectiveRendering.Rule rule) {
        if(--delay>0) return;
        delay=6;
        faces.clear();
        var client=MinecraftClient.getInstance();
        var eye=client.gameRenderer.getCamera().getPos();
        var center=BlockPos.ofFloored(eye);
        var random=net.minecraft.util.math.random.Random.create();
        var cursor=new BlockPos.Mutable();
        // Keep the translucent pass local, even for selections spanning several sections.
        for(var p:BlockPos.iterateOutwards(center,16,16,16)) {
            if(!rule.bounds().contains(p.getX(),p.getY(),p.getZ()) || !world.isChunkLoaded(p)) continue;
            var state=world.getBlockState(p);
            if(state.getRenderType()!=BlockRenderType.MODEL || !rule.hidden(world,state,p.getX(),p.getY(),p.getZ())) continue;
            var model=client.getBlockRenderManager().getModel(state);
            long seed=state.getRenderingSeed(p);
            for(int i=0;i<=6;i++) {
                var side=i==6?null:SIDES[i];
                if(side!=null && !net.minecraft.block.Block.shouldDrawSide(state,world,p,side,cursor.set(p,side))) continue;
                random.setSeed(seed);
                for(var quad:model.getQuads(state,side,random)) {
                    int color=quad.hasColor()?client.getBlockColors().getColor(state,world,p,quad.getColorIndex()):0xffffff;
                    faces.add(new Face(p.toImmutable(),quad,color));
                    if(faces.size()>=8192) return;
                }
            }
        }
    }
    void draw(WorldRenderContext ctx,int percent) {
        if(faces.isEmpty()) return;
        var eye=ctx.camera().getPos();
        Matrix4f matrix=ctx.matrixStack().peek().getPositionMatrix();
        int alpha=percent*255/100;
        buffer.begin(VertexFormat.DrawMode.QUADS,VertexFormats.POSITION_TEXTURE_COLOR);
        for(var face:faces) {
            var p=face.pos;
            int[] data=face.quad.getVertexData();
            int stride=data.length/4;
            int rgb=face.color;
            for(int k=0;k<4;k++) {
                int i=k*stride;
                buffer.vertex(matrix,(float)(p.getX()-eye.x)+Float.intBitsToFloat(data[i]),
                        (float)(p.getY()-eye.y)+Float.intBitsToFloat(data[i+1]),
                        (float)(p.getZ()-eye.z)+Float.intBitsToFloat(data[i+2]))
                    .texture(Float.intBitsToFloat(data[i+4]),Float.intBitsToFloat(data[i+5]))
                    .color(rgb>>16&255,rgb>>8&255,rgb&255,alpha).next();
            }
        }
        var shader=RenderSystem.getShader();
        var texture=RenderSystem.getShaderTexture(0);
        boolean blend=GL11.glIsEnabled(GL11.GL_BLEND),depth=GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean mask=GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        try {
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(GameRenderer::getPositionTexColorProgram);
            RenderSystem.setShaderTexture(0,SpriteAtlasTexture.BLOCK_ATLAS_TEXTURE);
            BufferRenderer.drawWithGlobalProgram(buffer.end());
        } finally {
            RenderSystem.setShaderTexture(0,texture);
            RenderSystem.setShader(()->shader);
            RenderSystem.depthMask(mask);
            if(!depth) RenderSystem.disableDepthTest();
            if(!blend) RenderSystem.disableBlend();
        }
    }
}
