package tw.yuyue.origo.mixin;

import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import tw.yuyue.origo.play.Mining;

/**
 * Mining hook on the interaction manager (2.0): before attackBlock, automation gives up a break that START is about
 * to abort.
 * Depends on: Mining.beforeAttack.
 */
@Mixin(ClientPlayerInteractionManager.class)
abstract class MiningHooksMixin {
    @Inject(method = "attackBlock", at = @At("HEAD"))
    private void origo$beforeAttack(BlockPos pos, Direction direction, CallbackInfoReturnable<Boolean> cir) {
        Mining.beforeAttack(pos);
    }
}
