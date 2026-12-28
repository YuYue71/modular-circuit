package tw.yuyue.modularcircuit.play;

import java.util.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.*;
import net.minecraft.registry.Registries;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Identifier;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.control.Control;
import static tw.yuyue.modularcircuit.api.Setting.*;

/**
 * 1.4.2 offhand, chest slot and totem handling. Every move uses the player screen handler,
 * one action at a time, and stops when a container is open or the cursor holds an item.
 */
public final class Gear {
    private Gear() {}
    static final int OFFHAND_BUTTON = 40, CHEST_SLOT = 6;

    public static void register(FeatureRegistrar r) {
        r.register(new Offhand());
        r.register(new ChestSwap());
        r.register(new AutoTotem());
        r.register(new AutoElytra());
    }

    static int bestChestplate(ClientPlayerEntity player) {
        int best = -1;
        for (int i = 0; i < 36; i++) {
            var s = player.getInventory().main.get(i);
            if (s.getItem() instanceof ArmorItem a && a.getSlotType() == EquipmentSlot.CHEST
                    && (best < 0 || a.getProtection() > ((ArmorItem) player.getInventory().main.get(best).getItem()).getProtection()))
                best = i;
        }
        return best;
    }

    static int usableElytra(ClientPlayerEntity player) {
        return find(player, s -> s.isOf(Items.ELYTRA) && ElytraItem.isUsable(s));
    }

    /**
     * Exchange an inventory slot with the chest slot. A hotbar item needs one SWAP packet; others need
     * three ordinary clicks, which a lagging server may only partly apply, so a hotbar source is preferred.
     */
    static void swapChest(MinecraftClient client, int inventoryIndex) {
        var player = client.player;
        int sync = player.playerScreenHandler.syncId, from = handlerSlot(inventoryIndex);
        if (inventoryIndex < 9) client.interactionManager.clickSlot(sync, CHEST_SLOT, inventoryIndex, SlotActionType.SWAP, player);
        else {
            client.interactionManager.clickSlot(sync, from, 0, SlotActionType.PICKUP, player);
            client.interactionManager.clickSlot(sync, CHEST_SLOT, 0, SlotActionType.PICKUP, player);
            client.interactionManager.clickSlot(sync, from, 0, SlotActionType.PICKUP, player);
        }
        settle(client);
    }

    /**
     * Weak network guard (2.0): after an inventory action, the next one waits roughly one round trip,
     * so a lagging server applies them in order instead of rejecting a click built on stale state.
     */
    private static long clock, nextAllowed;
    public static void tick(MinecraftClient client) { clock++; }
    static void settle(MinecraftClient client) {
        int ping = 0;
        var handler = client.getNetworkHandler();
        if (handler != null && client.player != null) {
            var entry = handler.getPlayerListEntry(client.player.getUuid());
            if (entry != null) ping = entry.getLatency();
        }
        nextAllowed = clock + Math.max(2, Math.min(40, ping / 50 + 2));
    }

    static int handlerSlot(int inventoryIndex) { return inventoryIndex < 9 ? 36 + inventoryIndex : inventoryIndex; }

    static boolean ready(MinecraftClient client) {
        var player = client.player;
        return player != null && client.interactionManager != null && clock >= nextAllowed
                && (client.currentScreen == null || client.currentScreen instanceof InventoryScreen)
                && player.currentScreenHandler == player.playerScreenHandler
                && player.playerScreenHandler.getCursorStack().isEmpty();
    }

    static int find(ClientPlayerEntity player, java.util.function.Predicate<ItemStack> test) {
        var inv = player.getInventory();
        for (int i = 0; i < 36; i++) if (test.test(inv.main.get(i))) return i;
        return -1;
    }

    static void swapOffhand(MinecraftClient client, int inventoryIndex) {
        var player = client.player;
        client.interactionManager.clickSlot(player.playerScreenHandler.syncId, handlerSlot(inventoryIndex),
                OFFHAND_BUTTON, SlotActionType.SWAP, player);
        settle(client);
    }

    static Identifier parseId(String text) {
        String s = text.strip().toLowerCase(Locale.ROOT);
        return Identifier.tryParse(s.contains(":") ? s : "minecraft:" + s);
    }

    /** Press to put the preferred item in the offhand, press again to return it to its slot. */
    static final class Offhand implements ActionFeature {
        private final Setting<String> item = string("item", "shield", 128);
        private int origin = -1;
        private Item placed;
        public String id() { return "offhand_swap"; }
        public String category() { return "other"; }
        public String subcategory() { return "inventory"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(item); }
        public void execute() {
            var client = MinecraftClient.getInstance();
            if (!ready(client)) { Protection.tell("mc.ui.gear_busy"); return; }
            if (!Control.free(Control.Input.OFFHAND, id())) { Protection.tell("mc.ui.control_busy", Control.owner(Control.Input.OFFHAND)); return; }
            var player = client.player;
            var wanted = parseId(item.get());
            var offhand = player.getOffHandStack();
            if (origin >= 0 && placed != null && offhand.isOf(placed)) {
                // Restore only when the original slot did not receive something else meanwhile.
                var back = player.getInventory().main.get(origin);
                if (back.isEmpty() || !back.isOf(placed)) { swapOffhand(client, origin); Protection.tell("mc.ui.offhand_back"); }
                origin = -1;
                placed = null;
                return;
            }
            if (wanted == null || !Registries.ITEM.containsId(wanted)) { Protection.tell("mc.ui.offhand_missing", item.get()); return; }
            var target = Registries.ITEM.get(wanted);
            if (offhand.isOf(target)) return;
            int slot = find(player, s -> s.isOf(target));
            if (slot < 0) { Protection.tell("mc.ui.offhand_missing", wanted.getPath()); return; }
            swapOffhand(client, slot);
            origin = slot;
            placed = target;
        }
    }

    /** Swap the chest slot between the best chestplate and an elytra. */
    static final class ChestSwap implements ActionFeature {
        private final Setting<Boolean> guard = bool("keep_in_flight", true);
        public String id() { return "chest_swap"; }
        public String category() { return "other"; }
        public String subcategory() { return "inventory"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(guard); }
        public void execute() {
            var client = MinecraftClient.getInstance();
            if (!ready(client)) { Protection.tell("mc.ui.gear_busy"); return; }
            var player = client.player;
            var chest = player.getEquippedStack(EquipmentSlot.CHEST);
            boolean wearingElytra = chest.isOf(Items.ELYTRA);
            if (wearingElytra && player.isFallFlying() && guard.get()) { Protection.tell("mc.ui.chest_flying"); return; }
            int slot = wearingElytra ? bestChestplate(player) : usableElytra(player);
            if (slot < 0) { Protection.tell(wearingElytra ? "mc.ui.chest_missing" : "mc.ui.elytra_missing"); return; }
            swapChest(client, slot);
        }
    }

    /** Totem first when health is low or a fall is dangerous. Leaves the offhand alone afterwards. */
    static final class AutoTotem implements ToggleFeature {
        private final Setting<Integer> health = integer("health", 10, 1, 19), release = integer("release", 14, 2, 20),
                fall = integer("fall", 8, 3, 64);
        private final Setting<Boolean> always = bool("always", false);
        private boolean risk;
        private int wait;
        public String id() { return "auto_totem"; }
        public String category() { return "other"; }
        public String subcategory() { return "combat"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(health, release, fall, always); }
        public void onDisable() { risk = false; Control.release(id()); }
        public void tick() {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            if (player == null) return;
            float hp = player.getHealth() + player.getAbsorptionAmount();
            if (always.get() || hp <= health.get() || player.fallDistance >= fall.get() && !player.isFallFlying()) risk = true;
            else if (hp >= Math.max(release.get(), health.get() + 1)) risk = false;
            if (!risk) { Control.release(id()); return; }
            if (wait > 0) { wait--; return; }
            if (player.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING) || !ready(client)) return;
            if (!Control.claim(id(), Control.Input.OFFHAND)) return;
            int slot = find(player, s -> s.isOf(Items.TOTEM_OF_UNDYING));
            if (slot < 0) return;
            swapOffhand(client, slot);
            wait = 4;
        }
    }

    /**
     * Jump in mid-air: put on the elytra and start gliding. Landing puts the chestplate back
     * into the chest slot, but only after a swap this feature made. Listed under Elytra / chestplate swap (user
     * decision: one entry for both); it stays a switch of its own beside that one-shot action, so its key keeps its
     * meaning.
     */
    static final class AutoElytra implements ToggleFeature {
        private final Setting<Boolean> back = bool("return_on_land", true);
        private final Setting<Integer> fall = integer("min_fall", 0, 0, 16);
        private boolean jumpWas, glideNext;
        private int swappedSlot = -1, wait;
        public String id() { return "auto_elytra"; }
        public String category() { return "other"; }
        public String parentId() { return "chest_swap"; }
        public String subcategory() { return "movement"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(back, fall); }
        public void onDisable() { swappedSlot = -1; glideNext = false; }
        public void tick() {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            if (player == null || client.interactionManager == null) return;
            boolean jump = client.options.jumpKey.isPressed(), pressed = jump && !jumpWas;
            jumpWas = jump;
            if (wait > 0) { wait--; return; }
            boolean wearing = player.getEquippedStack(EquipmentSlot.CHEST).isOf(Items.ELYTRA);
            if (glideNext) {
                glideNext = false;
                if (wearing && player.checkFallFlying())
                    player.networkHandler.sendPacket(new net.minecraft.network.packet.c2s.play.ClientCommandC2SPacket(player,
                            net.minecraft.network.packet.c2s.play.ClientCommandC2SPacket.Mode.START_FALL_FLYING));
                return;
            }
            boolean airborne = !player.isOnGround() && !player.isTouchingWater() && !player.isClimbing()
                    && !player.hasVehicle() && !player.getAbilities().flying;
            if (pressed && airborne && !wearing && !player.isFallFlying() && player.fallDistance >= fall.get() && ready(client)) {
                int slot = usableElytra(player);
                if (slot < 0) { Protection.tell("mc.ui.elytra_missing"); return; }
                swapChest(client, slot);
                swappedSlot = slot;
                glideNext = true;
                return;
            }
            if (back.get() && swappedSlot >= 0 && wearing && !player.isFallFlying()
                    && (player.isOnGround() || player.isTouchingWater()) && ready(client)) {
                var stack = player.getInventory().main.get(swappedSlot);
                int slot = stack.getItem() instanceof ArmorItem a && a.getSlotType() == EquipmentSlot.CHEST ? swappedSlot : bestChestplate(player);
                swappedSlot = -1;
                if (slot >= 0) { swapChest(client, slot); wait = 5; }
            }
            if (!wearing && !glideNext) swappedSlot = -1;
        }
    }
}
