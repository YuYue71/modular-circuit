package tw.yuyue.origo.mixin;

import net.minecraft.block.BlockState;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.origo.visual.WorldChanges;

/** Records every client block change for change-driven area scans. */
@Mixin(ClientWorld.class)
abstract class WorldChangeMixin {
    @Inject(method = "updateListeners", at = @At("HEAD"))
    private void origo$changed(BlockPos pos, BlockState old, BlockState now, int flags, CallbackInfo ci) {
        if (old != now) WorldChanges.block(pos);
    }
}
