package tw.yuyue.modularcircuit.mixin;

import net.minecraft.block.BlockState;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.play.ContainerSearch;

/** Tells the container search about every client block change, so its cache entry at that position is dropped or flagged. */
@Mixin(ClientWorld.class)
abstract class ContainerChangeMixin {
    @Inject(method = "updateListeners", at = @At("HEAD"))
    private void modularCircuit$changed(BlockPos pos, BlockState old, BlockState now, int flags, CallbackInfo ci) {
        if (old != now) ContainerSearch.blockChanged(pos, old, now);
    }
}
