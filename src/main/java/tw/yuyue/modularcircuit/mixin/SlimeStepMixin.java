package tw.yuyue.modularcircuit.mixin;

import net.minecraft.block.BlockState;
import net.minecraft.block.SlimeBlock;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.play.Unhindered;

/** No slowdown: skips the slime block's damp of a walk across it for the local player. The bounce is untouched. */
@Mixin(SlimeBlock.class)
abstract class SlimeStepMixin {
    @Inject(method = "onSteppedOn", at = @At("HEAD"), cancellable = true)
    private void modularCircuit$step(World world, BlockPos pos, BlockState state, Entity entity, CallbackInfo ci) {
        if (Unhindered.skipSlime(entity)) ci.cancel();
    }
}
