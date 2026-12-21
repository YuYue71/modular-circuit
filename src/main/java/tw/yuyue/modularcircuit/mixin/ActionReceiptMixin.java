package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.world.ClientWorld;
import net.minecraft.client.network.PendingUpdateManager;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.sequence.ActionReceipt;

@Mixin(ClientWorld.class)
abstract class ActionReceiptMixin implements ActionReceipt {
    @Shadow @Final private PendingUpdateManager pendingUpdateManager;
    @Unique private int modularCircuit$lastAck;
    public int modularCircuit$sent() { return pendingUpdateManager.getSequence(); }
    public int modularCircuit$acknowledged() { return modularCircuit$lastAck; }

    @Inject(method="handlePlayerActionResponse", at=@At("RETURN"))
    private void modularCircuit$ack(int sequence, CallbackInfo ci) {
        modularCircuit$lastAck=sequence;
    }
}
