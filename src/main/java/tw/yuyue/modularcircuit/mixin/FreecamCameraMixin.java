package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.render.Camera;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.BlockView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.play.Freecam;

/**
 * Freecam: after vanilla places the camera on the player, moves it to the free view and marks it third person, so
 * the world renderer draws the body (WorldRenderer skips the focused entity in first person). The focused entity
 * stays the player, so input, physics and chunk loading are untouched.
 */
@Mixin(Camera.class)
abstract class FreecamCameraMixin {
    @Shadow private boolean thirdPerson;
    @Shadow protected abstract void setPos(Vec3d pos);
    @Shadow protected abstract void setRotation(float yaw, float pitch);

    @Inject(method = "update", at = @At("TAIL"))
    private void modularCircuit$freecam(BlockView area, Entity focused, boolean third, boolean inverse, float tickDelta,
            CallbackInfo ci) {
        Vec3d view = Freecam.view(tickDelta);
        if (view == null) return;
        setRotation(Freecam.yaw(), Freecam.pitch());
        setPos(view);
        thirdPerson = true;
    }
}
