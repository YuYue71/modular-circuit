package tw.yuyue.modularcircuit.mixin;

import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.WorldChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import tw.yuyue.modularcircuit.visual.CircuitViews;

@Mixin(WorldChunk.class)
abstract class RailWireTraceMixin {
    @Shadow public abstract World getWorld();

    // In 1.20.4 the first heightmap update follows the section write and
    // unchanged-state early exit, before block callbacks can nest other writes.
    @Inject(method="setBlockState", at=@At(value="INVOKE", ordinal=0,
            target="Lnet/minecraft/world/Heightmap;trackUpdate(IIILnet/minecraft/block/BlockState;)Z"))
    private void modularCircuit$trace(BlockPos pos, BlockState state, boolean moved,
                                       CallbackInfoReturnable<BlockState> ci) {
        CircuitViews.write(getWorld(),pos,state);
        tw.yuyue.modularcircuit.visual.EventTrace.write(getWorld(),pos,state);
    }
}
