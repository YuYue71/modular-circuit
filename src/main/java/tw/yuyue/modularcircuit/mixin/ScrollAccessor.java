package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.gui.widget.ScrollableWidget;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * The macro editor places its TAB completion list under the cursor line of a multi-line box, which needs the
 * scroll offset ScrollableWidget keeps private (EditBoxWidget extends it).
 */
@Mixin(ScrollableWidget.class)
public interface ScrollAccessor {
    @Accessor("scrollY") double modularCircuit$scrollY();
}
