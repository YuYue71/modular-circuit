package tw.yuyue.modularcircuit.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.BlockState;
import net.minecraft.block.ShapeContext;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.BlockView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import tw.yuyue.modularcircuit.play.Traverse;

/**
 * Water Walk: adds a collision floor at the fluid surface for the local player. Targets the context overload of
 * AbstractBlockState.getCollisionShape, which BlockCollisionSpliterator calls for every block a moving entity may
 * touch; the two argument overload serves cached shapes without a context and is left alone. Hot path: Traverse
 * returns vanilla after a null check and an entity identity test for everything but the local player.
 */
@Mixin(AbstractBlock.AbstractBlockState.class)
abstract class FluidFloorMixin {
    @ModifyReturnValue(method = "getCollisionShape(Lnet/minecraft/world/BlockView;Lnet/minecraft/util/math/BlockPos;Lnet/minecraft/block/ShapeContext;)Lnet/minecraft/util/shape/VoxelShape;",
            at = @At("RETURN"))
    private VoxelShape modularCircuit$fluidFloor(VoxelShape vanilla, BlockView world, BlockPos pos, ShapeContext context) {
        return Traverse.fluidFloor(vanilla, (BlockState) (Object) this, world, pos, context);
    }
}
