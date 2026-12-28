package tw.yuyue.origo.mixin;

import net.minecraft.client.world.ClientWorld;
import net.minecraft.client.network.PendingUpdateManager;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.origo.sequence.ActionReceipt;

@Mixin(ClientWorld.class)
abstract class ActionReceiptMixin implements ActionReceipt {
    @Shadow @Final private PendingUpdateManager pendingUpdateManager;
    @Unique private int origo$lastAck;
    public int origo$sent() { return pendingUpdateManager.getSequence(); }
    public int origo$acknowledged() { return origo$lastAck; }

    @Inject(method="handlePlayerActionResponse", at=@At("RETURN"))
    private void origo$ack(int sequence, CallbackInfo ci) {
        origo$lastAck=sequence;
    }
}
