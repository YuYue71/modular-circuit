package tw.yuyue.origo.mixin;

import net.minecraft.client.sound.SoundInstance;
import net.minecraft.client.sound.SoundSystem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;
import tw.yuyue.origo.play.Protection;

@Mixin(SoundSystem.class)
abstract class SoundFilterMixin {
    @Inject(method = "play(Lnet/minecraft/client/sound/SoundInstance;)V", at = @At("HEAD"), cancellable = true)
    private void origo$mute(SoundInstance sound, CallbackInfo ci) {
        Protection.heard(sound);
        if (Protection.volume(sound) <= 0) ci.cancel();
    }
    @Inject(method = "getAdjustedVolume(Lnet/minecraft/client/sound/SoundInstance;)F", at = @At("RETURN"), cancellable = true)
    private void origo$volume(SoundInstance sound, CallbackInfoReturnable<Float> cir) {
        float k = Protection.volume(sound);
        if (k != 1) cir.setReturnValue(cir.getReturnValueF() * k);
    }
}
