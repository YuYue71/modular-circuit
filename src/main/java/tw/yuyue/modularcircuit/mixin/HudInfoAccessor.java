package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.gui.hud.InGameHud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(InGameHud.class)
public interface HudInfoAccessor {
    @Accessor("heldItemTooltipFade") int modularCircuit$heldTicks();
    @Accessor("overlayRemaining") int modularCircuit$messageTicks();
}
