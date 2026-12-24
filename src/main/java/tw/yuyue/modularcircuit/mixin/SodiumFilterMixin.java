package tw.yuyue.modularcircuit.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.block.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import tw.yuyue.modularcircuit.visual.SelectiveRendering;

@org.spongepowered.asm.mixin.Pseudo
@Mixin(targets="me.jellysquid.mods.sodium.client.world.WorldSlice", remap=false)
abstract class SodiumFilterMixin {
    // The development runtime also names the BlockPos overload getBlockState.
    @ModifyReturnValue(method={"getBlockState(III)Lnet/minecraft/block/BlockState;",
            "getBlockState(III)Lnet/minecraft/class_2680;"}, at=@At("RETURN"), remap=false, require=0)
    private BlockState modularCircuit$filter(BlockState state, int x, int y, int z) {
        return SelectiveRendering.filter((net.minecraft.world.BlockView)(Object)this,state,x,y,z);
    }
}
