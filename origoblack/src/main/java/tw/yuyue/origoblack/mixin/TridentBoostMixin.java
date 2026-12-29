package tw.yuyue.origoblack.mixin;

import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.TridentItem;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.origoblack.play.Hooks;

/**
 * Trident Boost on the client: scales the local player's riptide launch, and after the release protects the harder
 * landing. The class is common, so the integrated server's copy is patched too; Hooks answer only for the local player
 * in the client world. Origo's own TridentItemMixin redirects a different call (the water check) of the same methods.
 */
@Mixin(TridentItem.class)
abstract class TridentBoostMixin {
    @Redirect(method = "onStoppedUsing", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/entity/player/PlayerEntity;addVelocity(DDD)V"))
    private void origoblack$boost(PlayerEntity player, double x, double y, double z) {
        double k = player.getWorld().isClient ? Hooks.clientTridentBoost.applyAsDouble(player) : 1;
        player.addVelocity(x * k, y * k, z * k);
    }

    @Inject(method = "onStoppedUsing", at = @At("TAIL"))
    private void origoblack$released(ItemStack stack, World world, LivingEntity user, int left, CallbackInfo ci) {
        if (world.isClient && user instanceof PlayerEntity player && player.isUsingRiptide()) Hooks.clientBoostReleased.accept(player);
    }
}
