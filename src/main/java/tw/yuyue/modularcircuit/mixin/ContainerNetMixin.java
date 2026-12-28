package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.packet.s2c.play.BlockUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.CloseScreenS2CPacket;
import net.minecraft.network.packet.s2c.play.InventoryS2CPacket;
import net.minecraft.network.packet.s2c.play.NbtQueryResponseS2CPacket;
import net.minecraft.network.packet.s2c.play.OpenScreenS2CPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.editor.BlockDataSession;
import tw.yuyue.modularcircuit.editor.EntityDataSession;
import tw.yuyue.modularcircuit.play.ContainerSearch;

/**
 * Packets the container search takes part in: block NBT answers (the block and entity data editors' too), and
 * the open, contents, close and block update packets of the screens its auto open clicks (paired in order by
 * ContainerSearch).
 * Every handler first hops to the client thread
 * (NetworkThreadUtils.forceMainThread throws on the network thread and runs the method again there), so each
 * injection acts only on the client thread and leaves the network thread's first call to vanilla.
 */
@Mixin(ClientPlayNetworkHandler.class)
abstract class ContainerNetMixin {
    /**
     * Block and entity NBT answers to the search's and the block and entity data editors' own queries (each in its
     * own range of transaction ids); vanilla's single-callback DataQueryHandler never sees them.
     */
    @Inject(method = "onNbtQueryResponse", at = @At("HEAD"), cancellable = true)
    private void modularCircuit$answer(NbtQueryResponseS2CPacket packet, CallbackInfo ci) {
        if (!MinecraftClient.getInstance().isOnThread()) return;
        int id = packet.getTransactionId();
        if (ContainerSearch.answer(id, packet.getNbt()) || BlockDataSession.answer(id, packet.getNbt()) || EntityDataSession.answer(id, packet.getNbt())) ci.cancel();
    }

    /** The screen of a container the auto open clicked: its handler is built without a Screen, so nothing flickers open. */
    @Inject(method = "onOpenScreen", at = @At("HEAD"), cancellable = true)
    private void modularCircuit$silentOpen(OpenScreenS2CPacket packet, CallbackInfo ci) {
        if (MinecraftClient.getInstance().isOnThread() && ContainerSearch.claim(packet)) ci.cancel();
    }

    /** The contents of a silent screen, read before a CloseScreen that follows in the same batch of packets. */
    @Inject(method = "onInventory", at = @At("HEAD"))
    private void modularCircuit$read(InventoryS2CPacket packet, CallbackInfo ci) {
        if (MinecraftClient.getInstance().isOnThread()) ContainerSearch.inventory(packet);
    }

    /** The server closing one of our silent screens: vanilla would close the screen the player has open instead. */
    @Inject(method = "onCloseScreen", at = @At("HEAD"), cancellable = true)
    private void modularCircuit$silentClose(CloseScreenS2CPacket packet, CallbackInfo ci) {
        if (MinecraftClient.getInstance().isOnThread() && ContainerSearch.closed(packet.getSyncId())) ci.cancel();
    }

    /**
     * The block update that ends every handled interact: tells which click was answered and which was refused.
     * At HEAD, so the client still holds the state from before the packet, which tells a change from an echo.
     */
    @Inject(method = "onBlockUpdate", at = @At("HEAD"))
    private void modularCircuit$ended(BlockUpdateS2CPacket packet, CallbackInfo ci) {
        if (MinecraftClient.getInstance().isOnThread()) ContainerSearch.blockUpdate(packet.getPos(), packet.getState());
    }
}
