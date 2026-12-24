package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleManager;
import net.minecraft.particle.ParticleEffect;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import tw.yuyue.modularcircuit.visual.Environment;
import tw.yuyue.modularcircuit.visual.ScreenFilters;

@Mixin(ParticleManager.class)
abstract class ParticleFilterMixin {
    @Inject(method = "addParticle(Lnet/minecraft/particle/ParticleEffect;DDDDDD)Lnet/minecraft/client/particle/Particle;",
            at = @At("HEAD"), cancellable = true)
    private void modularCircuit$particle(ParticleEffect effect, double x, double y, double z, double vx, double vy, double vz,
                                         CallbackInfoReturnable<Particle> cir) {
        Environment.particle(effect, x, y, z);
        if (ScreenFilters.hideParticle(effect)) cir.setReturnValue(null);
    }
}
