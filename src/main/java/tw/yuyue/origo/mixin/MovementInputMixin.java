package tw.yuyue.origo.mixin;

import net.minecraft.client.input.KeyboardInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.origo.play.Freecam;
import tw.yuyue.origo.sequence.Sequences;

@Mixin(KeyboardInput.class)
abstract class MovementInputMixin {
    @Inject(method="tick",at=@At("TAIL"))
    private void origo$follow(boolean slow, float factor, CallbackInfo ci) {
        // Freecam zeroes the keys first, so a running macro still drives the body.
        Freecam.input((KeyboardInput)(Object)this);
        Sequences.drive((KeyboardInput)(Object)this,slow ? factor : 1f);
    }
}
