package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Vanilla's held-use repeat delay (MinecraftClient.itemUseCooldown, in ticks). Fast Use holds it while it makes the
 * repeats itself; Air Place sets the 4 ticks doItemUse would have set when it takes a press.
 */
@Mixin(MinecraftClient.class)
public interface ClientAccessor {
    @Accessor("itemUseCooldown") int modularCircuit$useCooldown();
    @Accessor("itemUseCooldown") void modularCircuit$setUseCooldown(int ticks);
}
