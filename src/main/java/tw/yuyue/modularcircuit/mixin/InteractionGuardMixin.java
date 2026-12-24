package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;
import tw.yuyue.modularcircuit.play.Protection;

/** Protection runs before anything is sent, so a blocked action never reaches the server. */
@Mixin(ClientPlayerInteractionManager.class)
abstract class InteractionGuardMixin {
    @Inject(method = "interactBlock", at = @At("HEAD"), cancellable = true)
    private void modularCircuit$use(ClientPlayerEntity player, Hand hand, BlockHitResult hit, CallbackInfoReturnable<ActionResult> cir) {
        if (Protection.denyUse(hit)) cir.setReturnValue(ActionResult.FAIL);
    }
    @Inject(method = {"attackBlock", "updateBlockBreakingProgress"}, at = @At("HEAD"), cancellable = true)
    private void modularCircuit$mine(BlockPos pos, Direction side, CallbackInfoReturnable<Boolean> cir) {
        if (Protection.denyMine(pos)) cir.setReturnValue(false);
    }
    @Inject(method = "attackEntity", at = @At("HEAD"), cancellable = true)
    private void modularCircuit$attack(PlayerEntity player, Entity target, CallbackInfo ci) {
        if (Protection.denyAttack(target)) ci.cancel();
    }
}
