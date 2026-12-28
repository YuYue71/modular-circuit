package tw.yuyue.modularcircuit.mixin;

import net.minecraft.client.gui.widget.TextFieldWidget;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * The other end of a text field's selection (the cursor is getCursor), which the data editors' text toolbar needs to
 * style the selected part. Read only. Used by: editor.DataPanel.
 */
@Mixin(TextFieldWidget.class)
public interface TextFieldWidgetAccessor {
    @Accessor("selectionEnd") int modularCircuit$selectionEnd();
}
