package tw.yuyue.origo.mixin;

import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import tw.yuyue.origo.play.Building;

/** Block break events for the 2.0 building and mining features (Block sync, Regrow and Vein Miner). */
@Mixin(ClientPlayerInteractionManager.class)
abstract class BuildHooksMixin {
    @Inject(method = "breakBlock", at = @At("HEAD"))
    private void origo$before(BlockPos pos, CallbackInfoReturnable<Boolean> cir) { Building.beforeBreak(pos); }

    @Inject(method = "breakBlock", at = @At("RETURN"))
    private void origo$after(BlockPos pos, CallbackInfoReturnable<Boolean> cir) { if (cir.getReturnValueZ()) Building.broken(pos); }
}
