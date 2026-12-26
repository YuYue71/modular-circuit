package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import tw.yuyue.modularcircuit.play.Glide;
import tw.yuyue.modularcircuit.play.Movement;

/**
 * Scales only server-sent pushes. Own movement, riptide and gliding are untouched, and position corrections still apply.
 * The unscaled values are the server's own velocity for the local player, so they also update Glide's estimate.
 */
@Mixin(ClientPlayNetworkHandler.class)
abstract class VelocityMixin {
    @Redirect(method = "onEntityVelocityUpdate", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/entity/Entity;setVelocityClient(DDD)V"))
    private void modularCircuit$knockback(Entity entity, double x, double y, double z) {
        if (entity == MinecraftClient.getInstance().player) Glide.knocked(x, y, z);
        double k = Movement.knockback(entity);
        if (k == 1) { entity.setVelocityClient(x, y, z); return; }
        var v = entity.getVelocity();
        entity.setVelocityClient(v.x + (x - v.x) * k, v.y + (y - v.y) * k, v.z + (z - v.z) * k);
    }
    @Redirect(method = "onExplosion", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/network/ClientPlayerEntity;setVelocity(Lnet/minecraft/util/math/Vec3d;)V"))
    private void modularCircuit$explosion(ClientPlayerEntity player, Vec3d value) {
        double k = Movement.explosion();
        var old = player.getVelocity();
        Glide.pushed(value.subtract(old));
        player.setVelocity(k == 1 ? value : old.add(value.subtract(old).multiply(k)));
    }
}
