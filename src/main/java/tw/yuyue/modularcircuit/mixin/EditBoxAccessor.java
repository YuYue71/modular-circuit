package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.gui.EditBox;
import net.minecraft.client.gui.widget.EditBoxWidget;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * The Book Bot text editor reads the cursor of its multi-line box and puts it back after replacing the text
 * (a reload from disk or a resize); EditBoxWidget keeps its EditBox private and setText moves the cursor to the end.
 */
@Mixin(EditBoxWidget.class)
public interface EditBoxAccessor {
    @Accessor("editBox") EditBox modularCircuit$editBox();
}
