package tw.yuyue.modularcircuit.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.block.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import tw.yuyue.modularcircuit.visual.SelectiveRendering;

@Mixin(net.minecraft.client.render.chunk.ChunkRendererRegion.class)
abstract class RegionFilterMixin {
    @ModifyReturnValue(method="getBlockState", at=@At("RETURN"))
    private BlockState modularCircuit$filter(BlockState state, net.minecraft.util.math.BlockPos pos) {
        return SelectiveRendering.filter((net.minecraft.world.BlockView)(Object)this,state,pos.getX(),pos.getY(),pos.getZ());
    }
}
