package tw.yuyue.origoblack.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import tw.yuyue.origoblack.play.Traverse;

/**
 * High Jump. LivingEntity is a common class, so the integrated server's entities pass through here too;
 * Traverse answers vanilla for everything but the local player of the client world.
 */
@Mixin(LivingEntity.class)
abstract class TraverseMixin {
    @ModifyReturnValue(method = "getJumpVelocity", at = @At("RETURN"))
    private float origoblack$jump(float vanilla) {
        return Traverse.jumpVelocity((LivingEntity) (Object) this, vanilla);
    }
}
