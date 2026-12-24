package tw.yuyue.modularcircuit.mixin;

import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.TridentItem;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.modularcircuit.net.Hooks;
import tw.yuyue.modularcircuit.server.ServerSide;

/** Common: both sides must agree, or the server rejects the launch. */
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
        if (!world.isClient && user instanceof ServerPlayerEntity player) ServerSide.riptideReleased(player);
        else if (world.isClient && user instanceof PlayerEntity player && player.isUsingRiptide()) Hooks.clientRiptideReleased.accept(player);
    }
}
