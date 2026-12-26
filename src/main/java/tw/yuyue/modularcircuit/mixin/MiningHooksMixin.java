package tw.yuyue.modularcircuit.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import tw.yuyue.modularcircuit.play.Mining;

/**
 * Mining hooks on the interaction manager (2.0). Around attackBlock: automation gives up a break that START is about
 * to abort, Speed Mine picks the tool before START and the start time of a new survival break is noted. Inside
 * updateBlockBreakingProgress: Speed Mine may finish the block as soon as a vanilla server accepts it.
 * Depends on: Mining (beforeAttack, afterAttack, breakDelta).
 */
@Mixin(ClientPlayerInteractionManager.class)
abstract class MiningHooksMixin {
    @Shadow private BlockPos currentBreakingPos;
    @Shadow private float currentBreakingProgress;

    @Inject(method = "attackBlock", at = @At("HEAD"))
    private void modularCircuit$beforeAttack(BlockPos pos, Direction direction, CallbackInfoReturnable<Boolean> cir) {
        Mining.beforeAttack(pos);
    }

    @Inject(method = "attackBlock", at = @At("RETURN"))
    private void modularCircuit$afterAttack(BlockPos pos, Direction direction, CallbackInfoReturnable<Boolean> cir) {
        Mining.afterAttack(pos, cir.getReturnValueZ());
    }

    // The method's only delta call. It runs after isCurrentlyBreaking(pos) passed, so currentBreakingPos is the target
    // and currentBreakingProgress still holds the progress before this tick's addition.
    @ModifyExpressionValue(method = "updateBlockBreakingProgress", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/block/BlockState;calcBlockBreakingDelta(Lnet/minecraft/entity/player/PlayerEntity;Lnet/minecraft/world/BlockView;Lnet/minecraft/util/math/BlockPos;)F"))
    private float modularCircuit$delta(float delta) {
        return Mining.breakDelta(delta, currentBreakingProgress, currentBreakingPos);
    }
}
