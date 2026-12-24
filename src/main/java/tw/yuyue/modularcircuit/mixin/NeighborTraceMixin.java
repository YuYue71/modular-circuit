package tw.yuyue.modularcircuit.mixin;

import net.minecraft.block.AbstractBlock;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.random.Random;
import tw.yuyue.modularcircuit.visual.EventTrace;
import net.minecraft.block.Block;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.visual.CircuitViews;

@Mixin(AbstractBlock.AbstractBlockState.class)
abstract class NeighborTraceMixin {
    @Inject(method="neighborUpdate", at=@At("HEAD"))
    private void modularCircuit$observe(World world, BlockPos pos, Block source, BlockPos from,
                                        boolean notify, CallbackInfo ci) {
        if (!world.isClient) {
            CircuitViews.observe(world, from, pos);
            EventTrace.neighbor(world,from,pos,true);
        }
    }
    @Inject(method="neighborUpdate", at=@At("RETURN"))
    private void modularCircuit$end(World world,BlockPos pos,Block source,BlockPos from,boolean notify,CallbackInfo ci) {
        if(!world.isClient) EventTrace.neighbor(world,from,pos,false);
    }
    @Inject(method="scheduledTick",at=@At("HEAD"))
    private void modularCircuit$scheduled(ServerWorld world,BlockPos pos,Random random,CallbackInfo ci) {
        EventTrace.block(world,pos,"scheduled",-1,0,true);
    }
    @Inject(method="scheduledTick",at=@At("RETURN"))
    private void modularCircuit$afterTick(ServerWorld world,BlockPos pos,Random random,CallbackInfo ci) {
        EventTrace.end(world,pos);
    }
}
