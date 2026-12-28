package tw.yuyue.origo.mixin;

import net.minecraft.client.gui.hud.InGameHud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(InGameHud.class)
public interface HudInfoAccessor {
    @Accessor("heldItemTooltipFade") int origo$heldTicks();
    @Accessor("overlayRemaining") int origo$messageTicks();
}
