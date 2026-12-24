package tw.yuyue.modularcircuit.mixin;

import net.minecraft.block.Block;
import net.minecraft.server.world.BlockEvent;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import tw.yuyue.modularcircuit.visual.EventTrace;

@Mixin(ServerWorld.class)
abstract class BlockEventMixin {
    @Inject(method="addSyncedBlockEvent",at=@At("HEAD"))
    private void modularCircuit$request(BlockPos pos,Block block,int type,int data,CallbackInfo ci) {
        EventTrace.block((ServerWorld)(Object)this,pos,"request",type,data,false);
    }
    @Inject(method="processBlockEvent",at=@At("HEAD"))
    private void modularCircuit$process(BlockEvent event,CallbackInfoReturnable<Boolean> ci) {
        EventTrace.block((ServerWorld)(Object)this,event.pos(),"process",event.type(),event.data(),true);
    }
    @Inject(method="processBlockEvent",at=@At("RETURN"))
    private void modularCircuit$result(BlockEvent event,CallbackInfoReturnable<Boolean> ci) {
        var world=(ServerWorld)(Object)this;
        EventTrace.block(world,event.pos(),ci.getReturnValueZ()?"accepted":"rejected",event.type(),event.data(),false);
        EventTrace.end(world,event.pos());
    }
}
