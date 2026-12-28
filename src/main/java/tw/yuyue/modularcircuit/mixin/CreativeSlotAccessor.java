package tw.yuyue.modularcircuit.mixin;

import net.minecraft.screen.slot.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * The creative inventory tab's slot wrapper (a package-private class, so named by string): it reports the player
 * screen handler's slot number as its index, while the slot it wraps has the inventory's own index (the item data
 * editor needs that one to name and edit the slot).
 */
@Mixin(targets = "net.minecraft.client.gui.screen.ingame.CreativeInventoryScreen$CreativeSlot")
public interface CreativeSlotAccessor {
    @Accessor("slot") Slot modularCircuit$slot();
}
