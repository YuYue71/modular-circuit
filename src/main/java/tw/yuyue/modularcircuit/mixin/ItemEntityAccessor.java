package tw.yuyue.modularcircuit.mixin;

import java.util.UUID;
import net.minecraft.entity.ItemEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Entity info (ServerOwners): the player who threw a dropped item, read from the server entity of an integrated server. */
@Mixin(ItemEntity.class)
public interface ItemEntityAccessor {
    /** ItemEntity.throwerUuid, NBT "Thrower": set when a player drops with retainOwnership, null for death drops. */
    @Accessor("throwerUuid") UUID modularCircuit$thrower();
}
