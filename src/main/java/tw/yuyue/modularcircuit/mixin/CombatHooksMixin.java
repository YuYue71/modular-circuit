package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import tw.yuyue.modularcircuit.play.Combat;

/**
 * Combat hooks around the client's own attacks, item uses and item releases (2.0): Criticals lands again right
 * after an attack was sent, Aim assist sends its facing right before a bow is released and turns toward a target
 * right before a charged crossbow or a thrown item is used. The hook before an attack stays in BuildHooksMixin. Client class only, so nothing here runs for the integrated server's players.
 *
 * Depends on: Combat.
 */
@Mixin(ClientPlayerInteractionManager.class)
abstract class CombatHooksMixin {
    /** After the attack packet; skipped when Interaction guard cancelled the attack at HEAD (Criticals then lands on its tick). */
    @Inject(method = "attackEntity", at = @At("TAIL"))
    private void modularCircuit$attacked(PlayerEntity player, Entity target, CallbackInfo ci) { Combat.afterAttack(); }

    /** Before the use packet and the facing that goes out with it, manual or automatic. */
    @Inject(method = "interactItem", at = @At("HEAD"))
    private void modularCircuit$use(PlayerEntity player, Hand hand, CallbackInfoReturnable<ActionResult> cir) { Combat.beforeUse(player, hand); }

    /** Before the release packet, manual or automatic. */
    @Inject(method = "stopUsingItem", at = @At("HEAD"))
    private void modularCircuit$release(PlayerEntity player, CallbackInfo ci) { Combat.beforeRelease(player); }
}
