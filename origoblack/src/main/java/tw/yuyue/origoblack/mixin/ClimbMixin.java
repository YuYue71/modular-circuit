package tw.yuyue.origoblack.mixin;

import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import tw.yuyue.origoblack.play.Hooks;

/** Spider: a player pressing into a wall climbs it like a ladder. */
@Mixin(LivingEntity.class)
abstract class ClimbMixin {
    @Inject(method = "isClimbing", at = @At("HEAD"), cancellable = true)
    private void origoblack$climb(CallbackInfoReturnable<Boolean> cir) {
        if (!((Object) this instanceof PlayerEntity player) || !player.horizontalCollision) return;
        if (player.getWorld().isClient && Hooks.clientSpider.test(player)) cir.setReturnValue(true);
    }
}
