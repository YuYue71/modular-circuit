package tw.yuyue.origo.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.function.Predicate;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.projectile.FireworkRocketEntity;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import tw.yuyue.origo.flight.FireworkBoost;

/**
 * Elytra experience firework boost: the velocity a rocket gives its gliding shooter in FireworkRocketEntity.tick is
 * swapped for FireworkBoost.push's, which keeps the speed and only steers; the gain itself comes from the use
 * (FireworkUseMixin) and the glide step (FireworkGlideMixin), since at high speed rockets reach the client late. The
 * class is common, so the integrated server's copy is patched too; FireworkBoost.ours answers only for the local
 * player in the client world and the host's own player on the integrated server, and everyone else keeps vanilla's.
 * A rocket riding its shooter past FireworkBoost.skipsCollision's speed also skips vanilla's collision check, which
 * walks the whole tick's path of the shooter (see origo$collision).
 * Depends on: FireworkBoost.
 */
@Mixin(FireworkRocketEntity.class)
abstract class FireworkBoostMixin {
    @Shadow @Nullable private LivingEntity shooter;

    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/entity/LivingEntity;setVelocity(Lnet/minecraft/util/math/Vec3d;)V"))
    private void origo$boost(LivingEntity shooter, Vec3d vanilla, Operation<Void> original) {
        Vec3d pushed = FireworkBoost.ours(shooter)
                ? FireworkBoost.push(shooter, shooter.getRotationVector(), shooter.getVelocity(), vanilla) : null;
        original.call(shooter, pushed == null ? vanilla : pushed);
    }

    /**
     * The rocket's collision for the tick: a miss, so nothing is hit, when FireworkBoost.skipsCollision says the
     * rocket rides its shooter too fast. Vanilla casts a block ray and searches for entities along the rocket's
     * velocity every tick, and a riding rocket takes the shooter's velocity, so at millions of blocks a second each
     * rocket walks a hundred thousand blocks and more a tick (user report 2026-12-30: sudden lag from about
     * 10 million km/h, with fireworks used one after another).
     */
    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/entity/projectile/ProjectileUtil;getCollision(Lnet/minecraft/entity/Entity;Ljava/util/function/Predicate;)Lnet/minecraft/util/hit/HitResult;"))
    private HitResult origo$collision(Entity rocket, Predicate<Entity> predicate, Operation<HitResult> original) {
        if (FireworkBoost.skipsCollision(rocket, shooter))
            return BlockHitResult.createMissed(rocket.getPos(), Direction.UP, rocket.getBlockPos());
        return original.call(rocket, predicate);
    }
}
