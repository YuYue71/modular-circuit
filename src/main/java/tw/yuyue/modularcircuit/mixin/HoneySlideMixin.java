package tw.yuyue.modularcircuit.mixin;

import net.minecraft.block.BlockState;
import net.minecraft.block.HoneyBlock;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.play.Unhindered;

/**
 * No slowdown: skips the slow slide down a honey block's side for the local player. HoneyBlock.onEntityCollision does
 * only the slide (and its particles), so the whole call is skipped.
 */
@Mixin(HoneyBlock.class)
abstract class HoneySlideMixin {
    @Inject(method = "onEntityCollision", at = @At("HEAD"), cancellable = true)
    private void modularCircuit$slide(BlockState state, World world, BlockPos pos, Entity entity, CallbackInfo ci) {
        if (Unhindered.skipHoneySlide(entity)) ci.cancel();
    }
}
