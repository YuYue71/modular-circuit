package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.screen.slot.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(HandledScreen.class)
public interface HandledScreenAccessor {
    @Accessor("x") int modularCircuit$x();
    @Accessor("y") int modularCircuit$y();
    @Accessor("backgroundWidth") int modularCircuit$backgroundWidth();
    /** The slot under the mouse as of the last frame drawn; null for none (the item data editor). */
    @Accessor("focusedSlot") Slot modularCircuit$focusedSlot();
}
