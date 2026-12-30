package tw.yuyue.origo.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.feature.ElytraFeatureRenderer;
import net.minecraft.client.render.entity.model.ElytraEntityModel;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.origo.flight.ElytraExperience;
import tw.yuyue.origo.flight.FlightState;
import tw.yuyue.origo.flight.FlightView;

/**
 * Elytra experience contrails start at the real wingtips: just before vanilla draws a flying player's elytra, the
 * outer lower corner of each wing is taken through the model matrix into view space and back to the world with the
 * inverse of GameRenderer's view turn (roll, then pitch, then yaw + 180), and handed to FlightState.
 * Depends on: ElytraModelAccessor, FlightState, FlightView.
 */
@Mixin(ElytraFeatureRenderer.class)
abstract class FlightWingMixin<T extends LivingEntity> {
    @Shadow @Final private ElytraEntityModel<T> elytra;

    @Inject(method = "render(Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/VertexConsumerProvider;ILnet/minecraft/entity/LivingEntity;FFFFFF)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/render/entity/model/ElytraEntityModel;render(Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/VertexConsumer;IIFFFF)V"))
    private void origo$wingtips(MatrixStack matrices, VertexConsumerProvider consumers, int light, T entity, float limbAngle,
            float limbDistance, float tickDelta, float animationProgress, float headYaw, float headPitch, CallbackInfo ci) {
        if (!ElytraExperience.on() || !(entity instanceof PlayerEntity player)) return;
        if (!player.isFallFlying() && !player.isUsingRiptide()) return;
        var wings = (ElytraModelAccessor) elytra;
        MinecraftClient client = MinecraftClient.getInstance();
        Camera camera = client.gameRenderer.getCamera();
        Vec3d camPos = camera.getPos();
        float camRoll = FlightView.getCameraRollDeg(client);
        // The inverse of the view rotation Z(roll) X(pitch) Y(yaw + 180) that FlightRenderMixin and vanilla build.
        Matrix4f invView = new Matrix4f()
                .rotateY((float) Math.toRadians(-(camera.getYaw() + 180.0f)))
                .rotateX((float) Math.toRadians(-camera.getPitch()))
                .rotateZ((float) Math.toRadians(-camRoll));
        // Outer lower corner of each wing in its part's own pixels (elytra model: 10 x 20 wings at x -10..0 / 0..10).
        Vec3d left = tip(matrices, wings.origo$leftWing(), -1.5f / 16.0f, 19.5f / 16.0f, 1.0f / 16.0f, invView, camPos);
        Vec3d right = tip(matrices, wings.origo$rightWing(), 1.5f / 16.0f, 19.5f / 16.0f, 1.0f / 16.0f, invView, camPos);
        FlightState.recordExactWingtips(player.getUuid(), left, right);
    }

    private static Vec3d tip(MatrixStack matrices, ModelPart part, float x, float y, float z, Matrix4f invView, Vec3d camPos) {
        matrices.push();
        part.rotate(matrices);
        Vector4f view = new Vector4f(x, y, z, 1.0f).mul(matrices.peek().getPositionMatrix());
        matrices.pop();
        Vector4f offset = view.mul(invView);
        return new Vec3d(camPos.x + offset.x, camPos.y + offset.y, camPos.z + offset.z);
    }
}
