package tw.yuyue.modularcircuit.analysis;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.block.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.LecternScreen;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.item.WrittenBookItem;
import net.minecraft.screen.LecternScreenHandler;
import net.minecraft.util.math.BlockPos;

/** Client-thread observations only. Screen packets carry a sync id but no position. */
final class LecternReadings {
    private static final Map<BlockPos, Page> pages = new LinkedHashMap<>();
    private static BlockPos waiting, open;
    private static LecternScreenHandler handler;
    private static int waitTicks;
    private record Page(int signal, boolean powered) {}

    static void clear() {
        pages.clear();
        waiting = open = null;
        handler = null;
    }

    static void use(ClientWorld world, BlockPos pos) {
        var state = world.getBlockState(pos);
        waiting = state.isOf(Blocks.LECTERN) && state.get(LecternBlock.HAS_BOOK) ? pos.toImmutable() : null;
        waitTicks = 80;
    }

    static void tick(MinecraftClient client) {
        var world = client.world;
        if (world == null) { clear(); return; }
        if (waiting != null && --waitTicks <= 0) waiting = null;
        if (client.currentScreen instanceof LecternScreen screen) {
            var next = screen.getScreenHandler();
            if (next != handler) {
                handler = next;
                open = waiting;
                waiting = null;
            }
        } else {
            handler = null;
            open = null;
            if (client.currentScreen != null) waiting = null;
        }

        // A remote page turn gives observers a power pulse, but not the new page number.
        pages.entrySet().removeIf(entry -> {
            var pos = entry.getKey();
            if (!world.isChunkLoaded(pos)) return true;
            var state = world.getBlockState(pos);
            if (!state.isOf(Blocks.LECTERN) || !state.get(LecternBlock.HAS_BOOK)) return true;
            boolean powered = state.get(LecternBlock.POWERED);
            if (powered && !entry.getValue().powered) return true;
            if (!powered && entry.getValue().powered) entry.setValue(new Page(entry.getValue().signal, false));
            return false;
        });
        if (open == null || !world.isChunkLoaded(open)) return;
        var state = world.getBlockState(open);
        if (!state.isOf(Blocks.LECTERN) || !state.get(LecternBlock.HAS_BOOK)) { open = null; return; }
        var book = handler.getBookItem();
        if (book.isEmpty()) { pages.remove(open); return; }
        int page = handler.getPage(), count = WrittenBookItem.getPageCount(book);
        if (page < 0 || page >= Math.max(1, count)) { pages.remove(open); return; }
        // Match LecternBlockEntity.getComparatorOutput, including single-page books.
        int signal = count <= 1 ? 15 : 1 + (int)(14.0f * (page / (count - 1.0f)));
        pages.put(open, new Page(signal, state.get(LecternBlock.POWERED)));
        if (pages.size() > 128) pages.remove(pages.keySet().iterator().next());
    }

    static int observed(BlockPos pos) {
        var page = pages.get(pos);
        return page == null ? -1 : page.signal;
    }
}
