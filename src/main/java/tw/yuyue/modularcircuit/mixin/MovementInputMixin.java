package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.input.KeyboardInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.sequence.Sequences;

@Mixin(KeyboardInput.class)
abstract class MovementInputMixin {
    @Inject(method="tick",at=@At("TAIL"))
    private void modularCircuit$follow(boolean slow, float factor, CallbackInfo ci) {
        Sequences.drive((KeyboardInput)(Object)this,slow ? factor : 1f);
    }
}
