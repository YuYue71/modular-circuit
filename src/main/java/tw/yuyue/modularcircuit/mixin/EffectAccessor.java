package tw.yuyue.modularcircuit.mixin;

import net.minecraft.entity.effect.StatusEffectInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Potion Saver on the integrated server (LocalServer): holds effect timers while the host stands still. */
@Mixin(StatusEffectInstance.class)
public interface EffectAccessor {
    @Accessor("duration") void modularCircuit$setDuration(int duration);

    /** The effect of the same type waiting under this one, counted down with it; null when there is none. */
    @Accessor("hiddenEffect") StatusEffectInstance modularCircuit$hidden();
}
