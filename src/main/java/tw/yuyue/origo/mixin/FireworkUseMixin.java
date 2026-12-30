package tw.yuyue.origo.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.FireworkRocketItem;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import tw.yuyue.origo.flight.FireworkBoost;
import tw.yuyue.origo.flight.FlightView;

/**
 * Elytra experience: a firework used while gliding, seen at the head of FireworkRocketItem.use, before the server
 * takes one from the stack. Vanilla calls use on the client when the key is pressed and on the server when the packet
 * arrives, so each side counts the firework at once, with no wait for the rocket (FireworkBoost explains why). On the
 * client it also starts the local player's push kick (FlightView), with the boost setting off too. The world check
 * comes first, so the server thread never touches MinecraftClient.
 * Depends on: FireworkBoost, FlightView.
 */
@Mixin(FireworkRocketItem.class)
abstract class FireworkUseMixin {
    @Inject(method = "use", at = @At("HEAD"))
    private void origo$used(World world, PlayerEntity user, Hand hand,
            CallbackInfoReturnable<TypedActionResult<ItemStack>> cir) {
        if (!user.isFallFlying()) return;
        ItemStack stack = user.getStackInHand(hand);
        if (world.isClient && user == MinecraftClient.getInstance().player)
            FlightView.fireworkKick(FireworkBoost.flight(stack));
        FireworkBoost.used(user, stack);
    }
}
