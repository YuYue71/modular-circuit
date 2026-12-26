package tw.yuyue.modularcircuit.visual;

import java.util.*;
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtElement;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.MathHelper;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.mixin.HandledScreenAccessor;
import static tw.yuyue.modularcircuit.api.Setting.*;

/** 1.4.2 tooltip lines and inventory slot highlights. Neither moves items. */
public final class ItemViews {
    private ItemViews() {}
    static Info info;
    static Highlight highlight;

    static void register(FeatureRegistrar r) {
        r.register(new Info());
        r.register(new Highlight());
        ItemTooltipCallback.EVENT.register((stack, context, lines) -> {
            var i = info;
            if (i != null && !stack.isEmpty()) i.append(stack, lines);
        });
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (!(screen instanceof HandledScreen<?> handled)) return;
            ScreenEvents.afterRender(screen).register((s, ctx, mx, my, delta) -> {
                var hl = highlight;
                if (hl == null) return;
                var at = (HandledScreenAccessor) handled;
                int rgb = Integer.parseInt(hl.tint.get().substring(1, 7), 16), alpha = hl.alpha.get() * 255 / 100;
                ctx.getMatrices().push();
                ctx.getMatrices().translate(0, 0, 300);
                for (var slot : handled.getScreenHandler().slots) {
                    if (!slot.hasStack() || !hl.matches(slot.getStack())) continue;
                    int x = at.modularCircuit$x() + slot.x, y = at.modularCircuit$y() + slot.y;
                    ctx.fill(x, y, x + 16, y + 16, alpha << 24 | rgb);
                }
                ctx.getMatrices().pop();
            });
        });
    }

    static final class Info implements ToggleFeature {
        final Setting<Boolean> ratio = bool("ratio", true), signal = bool("signal", true);
        public String id() { return "item_info"; }
        public String category() { return "visual"; }
        public List<Setting<?>> settings() { return List.of(ratio, signal); }
        public void onEnable() { info = this; }
        public void onDisable() { if (info == this) info = null; }
        void append(ItemStack stack, List<Text> lines) {
            if (ratio.get() && stack.getMaxCount() > 1)
                lines.add(Text.translatable("mc.ui.stack_ratio", stack.getCount(), stack.getMaxCount(),
                        stack.getCount() * 100 / stack.getMaxCount()).formatted(Formatting.GRAY));
            if (!signal.get() || !(stack.getItem() instanceof BlockItem)) return;
            var nbt = BlockItem.getBlockEntityNbt(stack);
            if (nbt == null || !nbt.contains("Items", NbtElement.LIST_TYPE)) return;
            var items = nbt.getList("Items", NbtElement.COMPOUND_TYPE);
            int level = signal(items.stream().map(e -> ItemStack.fromNbt((net.minecraft.nbt.NbtCompound) e)).toList(), 27);
            lines.add(Text.translatable("mc.ui.container_signal", level).formatted(Formatting.RED));
        }
    }

    /** Comparator output, as ScreenHandler.calculateComparatorOutput. */
    public static int signal(List<ItemStack> stacks, int size) {
        float fill = 0;
        int used = 0;
        for (var s : stacks) {
            if (s.isEmpty()) continue;
            fill += s.getCount() / (float) Math.min(64, s.getMaxCount());
            used++;
        }
        return used == 0 ? 0 : MathHelper.floor(fill / size * 14) + 1;
    }

    static final class Highlight implements ToggleFeature {
        final Setting<String> items = string("items", "redstone,repeater,comparator,observer,piston,sticky_piston", 4096),
                tint = color("tint", "#FFD24D");
        final Setting<Integer> alpha = integer("opacity", 30, 10, 90).was("alpha");
        private Set<String> ids = Set.of();
        private String cache = "";
        public String id() { return "item_highlight"; }
        public String category() { return "visual"; }
        public List<Setting<?>> settings() { return List.of(items, tint, alpha); }
        public void onEnable() { highlight = this; }
        public void onDisable() { if (highlight == this) highlight = null; }
        boolean matches(ItemStack stack) {
            if (!items.get().equals(cache)) {
                cache = items.get();
                var out = new HashSet<String>();
                for (String p : cache.split(",")) {
                    String id = p.strip().toLowerCase(Locale.ROOT);
                    if (!id.isEmpty()) out.add(id.contains(":") ? id : "minecraft:" + id);
                }
                ids = out;
            }
            return ids.contains(Registries.ITEM.getId(stack.getItem()).toString());
        }
    }
}
