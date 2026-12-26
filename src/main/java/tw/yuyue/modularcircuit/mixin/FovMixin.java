package tw.yuyue.modularcircuit.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import tw.yuyue.modularcircuit.play.Ground;

/**
 * Speed without the wider view: AbstractClientPlayerEntity.getFovMultiplier divides the movement speed attribute by
 * the walk speed, so Speed's multiplier would stretch the field of view with the factor. The one attribute read there
 * gets this feature's share taken out; every other read of the attribute is untouched.
 * Depends on: Ground.fovSpeed.
 */
@Mixin(AbstractClientPlayerEntity.class)
abstract class FovMixin {
    @ModifyExpressionValue(method = "getFovMultiplier", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/network/AbstractClientPlayerEntity;getAttributeValue(Lnet/minecraft/entity/attribute/EntityAttribute;)D"))
    private double modularCircuit$fov(double value) {
        return Ground.fovSpeed((AbstractClientPlayerEntity) (Object) this, value);
    }
}
