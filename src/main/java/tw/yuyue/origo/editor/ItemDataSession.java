package tw.yuyue.origo.editor;

import java.util.*;
import java.util.function.Supplier;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.registry.Registries;
import net.minecraft.screen.slot.Slot;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import org.jetbrains.annotations.Nullable;
import tw.yuyue.origo.analysis.BlockDataPlan;
import tw.yuyue.origo.mixin.CreativeSlotAccessor;
import tw.yuyue.origo.mixin.HandledScreenAccessor;

/**
 * The item data editor's state: the slot it shows in the open container screen and that slot's stack as a tag
 * ({id, Count, tag}, as ItemStack.writeNbt writes it), with the player's unsent edits.
 * The slot is the one under the mouse; it stays when the mouse leaves it (onto the panel or between slots) until
 * another slot with an item is hovered, and stays put while edits wait. A locked slot (the cursor key and a left
 * click, see ItemDataEditor) stays whatever is hovered until it is let go or the screen closes. The slot's stack is
 * read again every tick, so an item moved or used up shows at once.
 * The data is the client's copy, which for an inventory or container the server sends whole (all of the item's
 * tag), so there is one source here, unlike the entity and block editors.
 *
 * Editing: only the player's own inventory (hotbar, inventory, armor, offhand; first version, agreed scope), in
 * one of two vanilla ways. Creative mode: the slot is set with a creative inventory packet
 * (ClientPlayerInteractionManager.clickCreativeStack), which a vanilla server takes from any creative player,
 * with no permission and no length limit, but only up to 64 items (and a BlockEntityTag that names x, y and
 * z gets the data of the block entity there, so the slot then differs from the edit). Otherwise permission level 2: one
 * "item replace entity @s <slot> with <item> <count>" command, refused here when longer than the 256 character
 * chat limit (in creative there is no limit). Either way nothing is changed locally: the slot shows the edit only
 * once the server sends it back, and when that does not come within CONFIRM_MS the game kept another value.
 * Container slots stay read only (another inventory would need block or entity data commands).
 * Depends on: HandledScreenAccessor (the hovered slot), CreativeSlotAccessor (the slot behind the creative
 * inventory tab's wrapper), TagEdits, BlockDataPlan.LIMIT. Used by: ItemDataEditor (ticks it), DataPanel
 * (through Subject). Client thread only.
 */
final class ItemDataSession implements DataPanel.Subject {
    private static final long CONFIRM_MS = 2000;
    int version;
    private @Nullable HandledScreen<?> screen;
    @Nullable Slot slot;
    // Freeze the original tag on the first edit. Slot identity alone cannot detect swaps or count changes.
    private boolean replaced;
    private Object view = new Object();
    /** The slot snapshot, or the base of the pending draft. Null for an empty slot or none. */
    @Nullable NbtCompound nbt;
    final TagEdits edits = new TagEdits();
    private @Nullable Text note;
    private boolean noteBad;
    /** The slot locked by the cursor key and a left click; null while the panel follows the mouse. */
    @Nullable Slot locked;
    /** The cursor key as stored ("LEFT_ALT"), for the hint; set by ItemDataEditor. */
    Supplier<String> lockKey = () -> "";

    /** A sent edit waiting for the server's copy of the slot: the stack asked for, how, and when. */
    private record Pending(Slot slot, ItemStack wanted, boolean creative, long at) {}
    private @Nullable Pending pending;

    /** No container screen, or the feature went off: forget the slot and the edits. */
    void reset() {
        if (screen == null && slot == null) return;
        screen = null;
        locked = null;
        retarget(null);
    }

    void tick(HandledScreen<?> open) {
        if (open != screen) { screen = open; locked = null; retarget(null); }
        Slot hovered = real(((HandledScreenAccessor) open).origo$focusedSlot());
        if (locked != null) { if (slot != locked) retarget(locked); }
        else if (!edits.dirty() && pending == null && hovered != null && hovered != slot && hovered.hasStack()) retarget(hovered);
        if (slot == null) return;
        var stack = slot.getStack();
        var p = pending;
        if (p != null) {
            if (ItemStack.areEqual(stack, p.wanted)) {
                pending = null;
                edits.clear();
                observe(snapshot(stack));
                say(false, DataPanel.t(p.creative ? "item.applied_creative" : "item.applied"));
            } else if (Util.getMeasuringTimeMs() - p.at > CONFIRM_MS) {
                pending = null;
                say(true, DataPanel.t("item.kept"));
                observe(snapshot(stack));
            }
            return;
        }
        observe(snapshot(stack));
    }

    /** Capture item id, count and the full tag, including same-id stacks with different enchantments. */
    private static @Nullable NbtCompound snapshot(ItemStack stack) {
        return stack.isEmpty() ? null : stack.writeNbt(new NbtCompound());
    }

    /** Keep the draft against its original stack until explicitly discarded, even if a slot is emptied. */
    private void observe(@Nullable NbtCompound now) {
        if (replaced || Objects.equals(now, nbt)) return;
        if (edits.dirty()) {
            replaced = true;
            say(true, DataPanel.t("item.replaced"));
        } else {
            nbt = now == null ? null : now.copy();
            version++;
        }
        view = new Object();
    }

    /**
     * The cursor key and a left click on a slot as the screen shows it: locks the panel on it, or lets go when it is
     * the locked one or there is none. Another slot is refused while edits wait or an apply runs, so nothing typed is
     * lost.
     */
    void lock(@Nullable Slot view) {
        Slot to = real(view);
        if (to == null || to == locked) {
            locked = null;
            version++;
            return;
        }
        if ((edits.dirty() || pending != null) && to != slot) { say(true, DataPanel.t("item.lock_busy")); return; }
        locked = to;
        if (to != slot) retarget(to);
        else version++;
    }

    private void retarget(@Nullable Slot to) {
        pending = null;
        slot = to;
        replaced = false;
        view = new Object();
        nbt = null;
        edits.clear();
        note = null;
        version++;
    }

    /**
     * The slot itself: the creative inventory tab wraps each slot and reports the handler's slot number as the
     * index, which for the armor would read as a hotbar slot.
     */
    private static @Nullable Slot real(@Nullable Slot s) {
        return s instanceof CreativeSlotAccessor wrapper ? wrapper.origo$slot() : s;
    }

    /** The slot as the player knows it: "Hotbar 3", "Helmet", "Container slot 5". */
    private Text where() {
        var s = slot;
        if (s == null) return Text.empty();
        if (!(s.inventory instanceof PlayerInventory)) return DataPanel.t("item.slot_container", s.getIndex() + 1);
        int i = s.getIndex();
        if (i < 9) return DataPanel.t("item.slot_hotbar", i + 1);
        if (i < 36) return DataPanel.t("item.slot_inventory", i - 8);
        return switch (i) {
            case 36 -> DataPanel.t("item.slot_feet");
            case 37 -> DataPanel.t("item.slot_legs");
            case 38 -> DataPanel.t("item.slot_chest");
            case 39 -> DataPanel.t("item.slot_head");
            case 40 -> DataPanel.t("item.slot_offhand");
            default -> DataPanel.t("item.slot_container", i + 1);
        };
    }

    /** The slot's index in the player's inventory, or -1 for a slot of another inventory. */
    private int own() {
        var s = slot;
        return s != null && s.inventory instanceof PlayerInventory ? s.getIndex() : -1;
    }

    private static boolean creative() {
        var im = MinecraftClient.getInstance().interactionManager;
        return im != null && im.getCurrentGameMode().isCreative();
    }

    private static boolean permitted() {
        var player = MinecraftClient.getInstance().player;
        return player != null && player.hasPermissionLevel(2);
    }

    /** The player screen handler's slot id the creative packet takes for an inventory index. */
    static int handlerSlot(int index) {
        if (index < 9) return 36 + index;
        if (index < 36) return index;
        if (index < 40) return 8 - (index - 36);
        return 45;
    }

    /** The /item slot name for an inventory index. */
    static String slotName(int index) {
        if (index < 9) return "hotbar." + index;
        if (index < 36) return "inventory." + (index - 9);
        return switch (index) {
            case 36 -> "armor.feet";
            case 37 -> "armor.legs";
            case 38 -> "armor.chest";
            case 39 -> "armor.head";
            default -> "weapon.offhand";
        };
    }

    /** The edited stack, or empty when the edits name no known item. */
    private ItemStack edited() {
        var tag = shown();
        return tag == null ? ItemStack.EMPTY : ItemStack.fromNbt(tag);
    }

    @Override public void say(boolean bad, Text text) {
        note = text;
        noteBad = bad;
        version++;
    }

    private void changed() {
        note = null;
        version++;
    }

    // ---- Subject ----------------------------------------------------------------------------------------------

    @Override public int version() { return version; }

    @Override public @Nullable Object target() { return slot == null ? null : view; }

    @Override public String heading() {
        if (replaced) return DataPanel.t("item.replaced").getString();
        var s = slot;
        if (s == null) return "-";
        var stack = s.getStack();
        String out = (stack.isEmpty() ? "-" : Registries.ITEM.getId(stack.getItem()) + " x" + stack.getCount()) + "  " + where().getString();
        if (locked != null) out += "  " + DataPanel.b("pinned").getString();
        if (edits.dirty()) out += "  " + DataPanel.b("changed", edits.count()).getString();
        return out;
    }

    @Override public List<Text> notes() {
        if (slot == null) {
            String key = lockKey.get();
            return key.isBlank() ? List.of(DataPanel.t("item.no_slot")) : List.of(DataPanel.t("item.no_slot"), DataPanel.t("item.lock_hint", key.replace(",", " + ")));
        }
        if (replaced) return List.of(DataPanel.t("item.replaced"));
        if (nbt == null) return List.of(DataPanel.t("item.empty"));
        var out = new ArrayList<Text>();
        if (own() < 0) out.add(DataPanel.t("item.container_read_only"));
        else if (!creative() && !permitted()) out.add(DataPanel.t("item.read_only"));
        if (edits.dirty() && edited().isEmpty()) out.add(DataPanel.t("item.unknown"));
        return out;
    }

    @Override public @Nullable NbtCompound shown() { return nbt == null ? null : edits.dirty() ? edits.on(nbt) : nbt; }

    @Override public DataSchema.Shape shape() { return nbt == null ? DataSchema.Shape.EMPTY : DataSchema.item(shown()); }

    /** The player's own slot with an item, in creative or with permission level 2, and no edit waiting. */
    @Override public boolean editable() { return !replaced && nbt != null && own() >= 0 && pending == null && (creative() || permitted()); }

    @Override public boolean touched(String top) { return edits.touched(top); }

    @Override public void set(List<Object> path, NbtElement value) { if (editable() && edits.set(nbt, path, value)) changed(); }

    @Override public void remove(List<Object> path) { if (editable() && edits.remove(nbt, path)) changed(); }

    @Override public void grow(List<Object> path) { if (editable() && edits.grow(nbt, path)) changed(); }

    @Override public void add(List<Object> path, NbtElement element) { if (editable() && edits.add(nbt, path, element)) changed(); }

    /** The stack on the mouse in this screen, else the main hand's: what "from hand" puts in; null for none. */
    @Override public @Nullable NbtCompound held() {
        var player = MinecraftClient.getInstance().player;
        if (player == null) return null;
        var stack = player.currentScreenHandler.getCursorStack();
        if (stack.isEmpty()) stack = player.getMainHandStack();
        return stack.isEmpty() ? null : stack.writeNbt(new NbtCompound());
    }

    /**
     * A stack inside the item (a crossbow's projectile, a shulker box's content) set from hand, sent with the rest
     * when now; in a list whose stacks name their slot (a shulker box's Items) it keeps the slot of the one it replaces.
     */
    @Override public void fill(List<Object> path, boolean now) {
        if (!editable()) return;
        var held = held();
        if (held == null) { say(true, DataPanel.t("fill_none")); return; }
        if (edits.set(nbt, path, TagEdits.keepSlot(held, TagEdits.at(shown(), path)))) {
            changed();
            if (now) apply();
        }
    }

    @Override public void clear(List<Object> path, boolean now) {
        if (editable() && edits.set(nbt, path, new NbtCompound())) {
            changed();
            if (now) apply();
        }
    }

    @Override public void revert(String top) {
        if (!editable()) return;
        edits.revert(top);
        changed();
    }

    /** The raw text: the whole stack, which must still name a known item. */
    @Override public @Nullable Text replace(NbtCompound whole) {
        if (!editable()) return null;
        edits.replace(nbt, whole);
        changed();
        return ItemStack.fromNbt(whole).isEmpty() ? DataPanel.t("item.unknown") : null;
    }

    @Override public boolean dirty() { return edits.dirty(); }

    @Override public void discard() {
        edits.clear();
        replaced = false;
        if (slot != null) observe(snapshot(slot.getStack()));
        changed();
    }

    @Override public boolean canApply() { return editable() && edits.dirty() && !edited().isEmpty(); }

    @Override public void apply() {
        if (!canApply() || slot == null || screen != MinecraftClient.getInstance().currentScreen) return;
        // Clicks and queued sends may arrive between ticks. Never write a draft onto a replacement.
        observe(snapshot(slot.getStack()));
        if (replaced) return;
        var stack = edited();
        int index = own();
        var client = MinecraftClient.getInstance();
        var player = client.player;
        if (player == null || client.interactionManager == null) return;
        if (creative()) {
            client.interactionManager.clickCreativeStack(stack.copy(), handlerSlot(index));
            pending = new Pending(slot, stack, true, Util.getMeasuringTimeMs());
        } else {
            var data = stack.getNbt();
            String command = "item replace entity @s " + slotName(index) + " with " + Registries.ITEM.getId(stack.getItem())
                    + (data == null ? "" : data.toString()) + " " + stack.getCount();
            if (command.length() > BlockDataPlan.LIMIT) { say(true, DataPanel.t("item.too_long", command.length())); return; }
            player.networkHandler.sendChatCommand(command);
            pending = new Pending(slot, stack, false, Util.getMeasuringTimeMs());
        }
        note = null;
        version++;
    }

    @Override public boolean applying() { return pending != null; }

    @Override public Text applyLabel() { return pending != null ? DataPanel.b("sending", "1/1") : DataPanel.b("apply"); }

    @Override public @Nullable Text note() { return note; }

    /** The foot line's quiet hint (user decision: the lock where it is met while working): how to lock or let go. */
    @Override public @Nullable Text hint() {
        String key = lockKey.get();
        if (key.isBlank()) return null;
        return DataPanel.t(locked != null ? "item.unlock_hint" : "item.lock_hint", key.replace(",", " + "));
    }

    @Override public boolean noteBad() { return noteBad; }

    /** "/give @s minecraft:diamond_sword{...} 1": the stack shown as a give command. */
    @Override public @Nullable String copyText() {
        var tag = shown();
        if (tag == null) return null;
        var stack = ItemStack.fromNbt(tag);
        if (stack.isEmpty()) return null;
        var data = stack.getNbt();
        return "/give @s " + Registries.ITEM.getId(stack.getItem()) + (data == null ? "" : data.toString()) + " " + stack.getCount();
    }

    @Override public void copied(String text) {
        // The chat line takes 256 characters without the slash; longer commands only fit a command block.
        note = DataPanel.b(text.length() - 1 > tw.yuyue.origo.analysis.BlockDataPlan.LIMIT ? "copied_long" : "copied", text.length());
        noteBad = false;
        version++;
    }
}
