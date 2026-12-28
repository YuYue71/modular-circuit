package tw.yuyue.origo.mixin;

import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.screen.slot.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(HandledScreen.class)
public interface HandledScreenAccessor {
    @Accessor("x") int origo$x();
    @Accessor("y") int origo$y();
    @Accessor("backgroundWidth") int origo$backgroundWidth();
    /** The slot under the mouse as of the last frame drawn; null for none (the item data editor). */
    @Accessor("focusedSlot") Slot origo$focusedSlot();
}
