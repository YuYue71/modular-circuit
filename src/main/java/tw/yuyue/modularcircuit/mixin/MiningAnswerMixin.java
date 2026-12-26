package tw.yuyue.modularcircuit.mixin;

import net.minecraft.block.BlockState;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.play.Mining;

/**
 * The server's answer to each client block prediction, for Speed Mine (2.0). Vanilla calls processPendingUpdate for
 * every predicted block once the server acknowledged its action sequence, with the state the server sent for that
 * block meanwhile, or the state from before the prediction when it sent none (a refused break), and then puts that
 * state into the world. HEAD sees it before the world changes.
 * Depends on: Mining.answered.
 */
@Mixin(ClientWorld.class)
abstract class MiningAnswerMixin {
    @Inject(method = "processPendingUpdate", at = @At("HEAD"))
    private void modularCircuit$answered(BlockPos pos, BlockState state, Vec3d playerPos, CallbackInfo ci) {
        Mining.answered(pos, state);
    }
}
