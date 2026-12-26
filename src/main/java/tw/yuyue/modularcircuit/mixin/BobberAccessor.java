package tw.yuyue.modularcircuit.mixin;

import net.minecraft.entity.projectile.FishingBobberEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Auto Fish reads the bite flag the server syncs to the bobber's tracked data. */
@Mixin(FishingBobberEntity.class)
public interface BobberAccessor {
    @Accessor("caughtFish") boolean modularCircuit$caughtFish();
}
