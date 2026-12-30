package tw.yuyue.origo.mixin;

import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.origo.flight.FireworkBoost;

/**
 * Elytra experience hyperspeed cruise, the integrated server's side: while the host's player is parked
 * (FireworkBoost.parked) its move packets are dropped, so the server neither moves it along a path of millions of
 * blocks nor asks for the chunks there. Only the integrated server of the client that runs the cruise ever parks a
 * player; a remote server does not have this code. At the head, before forceMainThread hands the packet to the
 * server thread, so a dropped packet costs nothing there; the cruise's end syncs the position on the server thread
 * before it lets packets through again.
 * Depends on: FireworkBoost.
 */
@Mixin(ServerPlayNetworkHandler.class)
abstract class CruiseServerMixin {
    @Shadow
    public ServerPlayerEntity player;

    @Inject(method = "onPlayerMove", at = @At("HEAD"), cancellable = true)
    private void origo$parked(PlayerMoveC2SPacket packet, CallbackInfo ci) {
        if (FireworkBoost.parked(player)) ci.cancel();
    }
}
