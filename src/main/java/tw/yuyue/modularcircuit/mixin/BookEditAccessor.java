package tw.yuyue.modularcircuit.mixin;

import java.util.List;
import net.minecraft.client.gui.screen.ingame.BookEditScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * Book Bot writes pages into an open book and marks it dirty, so the vanilla Done button saves it as an unsigned
 * book through the vanilla update packet (in 1.20.4 Esc closes without saving). Signing stays manual.
 * The page and cursor members let a refill, when the text editor returns to the same screen, keep a valid page
 * and move the cursor into the new text as vanilla changePage does.
 */
@Mixin(BookEditScreen.class)
public interface BookEditAccessor {
    @Accessor("pages") List<String> modularCircuit$pages();
    @Accessor("dirty") void modularCircuit$setDirty(boolean dirty);
    @Accessor("currentPage") int modularCircuit$currentPage();
    @Accessor("currentPage") void modularCircuit$setCurrentPage(int page);
    @Invoker("changePage") void modularCircuit$changePage();
    @Invoker("updateButtons") void modularCircuit$updateButtons();
}
