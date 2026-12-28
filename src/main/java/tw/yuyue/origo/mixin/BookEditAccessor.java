package tw.yuyue.origo.mixin;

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
    @Accessor("pages") List<String> origo$pages();
    @Accessor("dirty") void origo$setDirty(boolean dirty);
    @Accessor("currentPage") int origo$currentPage();
    @Accessor("currentPage") void origo$setCurrentPage(int page);
    @Invoker("changePage") void origo$changePage();
    @Invoker("updateButtons") void origo$updateButtons();
}
