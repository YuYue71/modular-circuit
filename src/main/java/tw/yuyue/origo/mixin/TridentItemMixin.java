package tw.yuyue.origo.mixin;

import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.TridentItem;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.origo.net.Hooks;

/**
 * Dry Riptide on the client. The class is common, so the integrated server's copy is patched too; Hooks answer
 * only for the local player in the client world, so the server stays vanilla. An add-on may patch the launch itself
 * (a different call in onStoppedUsing) with a mixin of its own.
 */
@Mixin(TridentItem.class)
abstract class TridentItemMixin {
    @Redirect(method = {"use", "onStoppedUsing"}, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/entity/player/PlayerEntity;isTouchingWaterOrRain()Z"))
    private boolean origo$dry(PlayerEntity player) {
        return player.isTouchingWaterOrRain() || Hooks.dryRiptide(player);
    }

    @Inject(method = "onStoppedUsing", at = @At("TAIL"))
    private void origo$cooldown(ItemStack stack, World world, LivingEntity user, int left, CallbackInfo ci) {
        if (world.isClient && user instanceof PlayerEntity player && player.isUsingRiptide()) Hooks.clientRiptideReleased.accept(player);
    }
}
