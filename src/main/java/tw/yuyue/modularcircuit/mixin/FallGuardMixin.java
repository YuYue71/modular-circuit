package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.play.Safety;

/**
 * The onGround flag of every movement packet the client builds goes through Safety (fall guard, Anti Hunger).
 * Only packets built on the client thread: an integrated server decodes its LAN guests' packets on network
 * threads, and those stay untouched. Singleplayer hands packet objects to the integrated server without encoding,
 * so changing the field here reaches it the same way as a dedicated server.
 */
@Mixin(PlayerMoveC2SPacket.class)
abstract class FallGuardMixin {
    @Mutable @Shadow @Final protected boolean onGround;

    @Inject(method = "<init>(DDDFFZZZ)V", at = @At("RETURN"))
    private void modularCircuit$ground(double x, double y, double z, float yaw, float pitch, boolean ground,
                                       boolean position, boolean look, CallbackInfo ci) {
        if (MinecraftClient.getInstance().isOnThread()) onGround = Safety.ground(ground, position, y);
    }
}
