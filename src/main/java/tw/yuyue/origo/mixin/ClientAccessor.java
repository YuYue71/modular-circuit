package tw.yuyue.origo.mixin;

import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Vanilla's held-use repeat delay (MinecraftClient.itemUseCooldown, in ticks). Air Place sets the 4 ticks doItemUse
 * would have set when it takes a press; add-ons may read and hold it too (public for them).
 */
@Mixin(MinecraftClient.class)
public interface ClientAccessor {
    @Accessor("itemUseCooldown") int origo$useCooldown();
    @Accessor("itemUseCooldown") void origo$setUseCooldown(int ticks);
}
