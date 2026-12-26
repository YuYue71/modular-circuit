package tw.yuyue.modularcircuit.mixin;

import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.TridentItem;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.net.Hooks;

/**
 * Dry Riptide and Trident Boost on the client. The class is common, so the integrated server's copy is
 * patched too; Hooks answer only for the local player in the client world, so the server stays vanilla.
 */
@Mixin(TridentItem.class)
abstract class TridentItemMixin {
    @Redirect(method = {"use", "onStoppedUsing"}, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/entity/player/PlayerEntity;isTouchingWaterOrRain()Z"))
    private boolean modularCircuit$dry(PlayerEntity player) {
        return player.isTouchingWaterOrRain() || Hooks.dryRiptide(player);
    }

    @Redirect(method = "onStoppedUsing", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/entity/player/PlayerEntity;addVelocity(DDD)V"))
    private void modularCircuit$boost(PlayerEntity player, double x, double y, double z) {
        double k = player.getWorld().isClient ? Hooks.clientTridentBoost.applyAsDouble(player) : 1;
        player.addVelocity(x * k, y * k, z * k);
    }

    @Inject(method = "onStoppedUsing", at = @At("TAIL"))
    private void modularCircuit$cooldown(ItemStack stack, World world, LivingEntity user, int left, CallbackInfo ci) {
        if (world.isClient && user instanceof PlayerEntity player && player.isUsingRiptide()) Hooks.clientRiptideReleased.accept(player);
    }
}
