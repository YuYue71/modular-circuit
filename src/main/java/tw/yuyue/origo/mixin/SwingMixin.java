package tw.yuyue.origo.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Arm swing under very high Haste (2.0), such as from commands or an add-on's singleplayer Haste. Vanilla getHandSwingDuration is 6 - Haste level: Haste V
 * gives 1 tick (swing progress stays 0, no visible swing), Haste VI gives 0 (tickHandSwing divides by zero, the
 * progress turns NaN and the held item vanishes), higher levels go negative (no swing). Client-side entities keep
 * at least 2 ticks, the shortest swing that still animates; Haste I to IV and Mining Fatigue are unchanged.
 * LivingEntity is common, so the integrated server's entities pass through here too; those stay vanilla.
 * Depends on: nothing.
 */
@Mixin(LivingEntity.class)
abstract class SwingMixin {
    @ModifyReturnValue(method = "getHandSwingDuration", at = @At("RETURN"))
    private int origo$swing(int ticks) {
        return ticks < 2 && ((LivingEntity) (Object) this).getWorld().isClient ? 2 : ticks;
    }
}
