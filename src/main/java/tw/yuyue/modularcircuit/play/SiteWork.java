package tw.yuyue.modularcircuit.play;

import java.util.*;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.AbstractSignEditScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.util.Hand;
import net.minecraft.util.Util;
import net.minecraft.util.math.*;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.control.Control;
import tw.yuyue.modularcircuit.mixin.BobberAccessor;
import tw.yuyue.modularcircuit.mixin.SignEditAccessor;
import tw.yuyue.modularcircuit.visual.Draw;
import static tw.yuyue.modularcircuit.api.Setting.*;

/**
 * 1.6.1 site work and templates (2.0 release): filling liquids, spawn proofing (SpawnProofer), sign templates,
 * name tags and fishing; the book bot lives in BookBot and is registered here.
 * Rules: placing features preview first; Spawn Proofer places only after its confirm key; nothing is placed
 * next to a redstone component; the player's own input always wins over automation (Control). Timing settings
 * are milliseconds paced by Pace, so an interval below one tick places several blocks in the same tick.
 * Depends on: Act, Control, Pace, Draw, SpawnProofer, BookBot; mixins SignEditAccessor, BobberAccessor.
 */
public final class SiteWork {
    private SiteWork() {}

    /** Most placements in one tick, however short the interval, so a slow tick never fires a long backlog. */
    static final int BURST = 8;

    public static void register(FeatureRegistrar r) {
        r.register(new LiquidFiller());
        var proofer = new SpawnProofer();
        r.register(proofer);
        r.register(proofer.confirm);
        r.register(new AutoSign());
        r.register(new BookBot());
        r.register(new AutoNametag());
        r.register(new AutoFish());
    }

    /** Whether manual building or a replay should pause the placing features. */
    static boolean paused(MinecraftClient client) {
        return client.player == null || client.currentScreen != null || tw.yuyue.modularcircuit.sequence.Sequences.active()
                || client.options.useKey.isPressed() || client.options.attackKey.isPressed();
    }

    /** Places the first hotbar block that passes usable at pos, keeping the selected slot afterwards. */
    static boolean place(String owner, BlockPos pos, Predicate<ItemStack> usable) {
        var player = Act.mc().player;
        int slot = Act.hotbar(s -> s.getItem() instanceof BlockItem && usable.test(s));
        if (player == null || slot < 0 || !Control.claim(owner, Control.Input.SLOT, Control.Input.USE)) return false;
        int previous = player.getInventory().selectedSlot;
        Act.select(slot);
        boolean placed = Act.placeAgainst(pos, Hand.MAIN_HAND);
        Act.select(previous);
        return placed;
    }

    // ---- liquid filler ------------------------------------------------------------------------------------

    /** Fills liquid source blocks within reach, optionally only lava, one block per placement interval. */
    static final class LiquidFiller implements ToggleFeature, WorldRenderer {
        private final Setting<String> liquids = choice("liquids", "both", "both", "water", "lava");
        private final Setting<String> blocks = string("blocks", "cobblestone,netherrack,dirt,stone", 512);
        private final Setting<Integer> interval = millis("interval_ms", 50, 10, 1000).perTick("per_tick");
        private final Setting<Boolean> sources = bool("sources_only", true);
        private final Pace pace = new Pace();
        private final List<BlockPos> targets = new ArrayList<>();
        public String id() { return "liquid_filler"; }
        public String category() { return "other"; }
        public String subcategory() { return "building"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(liquids, sources, blocks, interval); }

        public void tick() {
            var client = MinecraftClient.getInstance();
            targets.clear();
            if (client.player == null || client.world == null) return;
            int r = (int) Math.ceil(Act.reach());
            var origin = client.player.getBlockPos();
            for (var pos : BlockPos.iterateOutwards(origin, r, r, r)) {
                var fluid = client.world.getFluidState(pos);
                if (fluid.isEmpty() || sources.get() && !fluid.isStill()) continue;
                boolean lava = fluid.isIn(net.minecraft.registry.tag.FluidTags.LAVA);
                if (liquids.get().equals("water") && lava || liquids.get().equals("lava") && !lava) continue;
                if (!client.world.getBlockState(pos).isReplaceable() || Act.nearCircuit(pos)) continue;
                if (!Act.inReach(Vec3d.ofCenter(pos)) || client.player.getBoundingBox().intersects(new Box(pos))) continue;
                targets.add(pos.toImmutable());
                if (targets.size() >= 64) break;
            }
            if (paused(client) || targets.isEmpty()) { Control.release(id()); return; }
            var allowed = Act.items(blocks.get());
            Predicate<ItemStack> usable = s -> allowed.isEmpty() || allowed.contains(s.getItem());
            int due = pace.due(interval.get(), Math.min(BURST, targets.size())), done = 0;
            for (var pos : targets) {
                if (done >= due) break;
                if (place(id(), pos, usable)) done++;
            }
            if (done == 0) Control.release(id());
        }
        public void onDisable() { targets.clear(); pace.reset(); Control.release(id()); }
        public void renderWorld(WorldRenderContext ctx) {
            Draw.outlines(ctx, targets.stream().map(p -> new Box(p).contract(.1)).toList(), 0x45A8FF, true, id());
        }
    }

    // ---- auto sign ----------------------------------------------------------------------------------------

    /** Fills the sign editor with four template lines; finishing is optional so the text can be checked first. */
    static final class AutoSign implements ToggleFeature {
        private final Setting<String> line1 = string("line1", "", 90), line2 = string("line2", "", 90),
                line3 = string("line3", "", 90), line4 = string("line4", "", 90);
        private final Setting<Boolean> finish = bool("auto_finish", false);
        private AbstractSignEditScreen filled;
        public String id() { return "auto_sign"; }
        public String category() { return "other"; }
        public String subcategory() { return "building"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(line1, line2, line3, line4, finish); }
        public void tick() {
            var client = MinecraftClient.getInstance();
            if (!(client.currentScreen instanceof AbstractSignEditScreen screen)) { filled = null; return; }
            if (screen == filled) return;
            filled = screen;
            var lines = ((SignEditAccessor) screen).modularCircuit$messages();
            String[] template = {line1.get(), line2.get(), line3.get(), line4.get()};
            for (int i = 0; i < lines.length && i < 4; i++) lines[i] = template[i];
            if (finish.get()) screen.close();
        }
    }

    // ---- auto nametag -------------------------------------------------------------------------------------

    /**
     * Uses a named name tag in the hand on nearby mobs of the listed types that do not carry that name yet.
     * Only the server renames the mob and takes the tag (NameTagItem.useOnEntity), a round trip later, so a
     * tagged mob is skipped for two seconds and the last tags wait for the server: a use with a hand the server
     * already emptied would interact with the mob instead (villager trading, mounting).
     */
    static final class AutoNametag implements ToggleFeature {
        private final Setting<String> types = string("entities", "", 512);
        private final Setting<Double> range = decimal("range", 3.5, 1, 6);
        private final Setting<Integer> cooldown = millis("cooldown_ms", 500, 0, 5000).ticks("cooldown");
        private final Pace pace = new Pace();
        /** Entity id to the time it was tagged. */
        private final Map<Integer, Long> tagged = new HashMap<>();
        /** Uses the server has not taken from the stack yet, the slot and stack size they count from, and when. */
        private int unconfirmed, stackSlot = -1, lastCount;
        private long lastUse;
        public String id() { return "auto_nametag"; }
        public String category() { return "other"; }
        public String subcategory() { return "building"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(types, range, cooldown); }
        public void tick() {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            if (player == null || client.world == null || client.interactionManager == null || paused(client)) return;
            Hand hand = player.getMainHandStack().isOf(Items.NAME_TAG) ? Hand.MAIN_HAND : player.getOffHandStack().isOf(Items.NAME_TAG) ? Hand.OFF_HAND : null;
            if (hand == null || !player.getStackInHand(hand).hasCustomName()) return;
            var stack = player.getStackInHand(hand);
            long now = Util.getMeasuringTimeMs();
            tagged.values().removeIf(at -> now - at > 2000);
            int left = budget(player, hand, stack, now);
            if (left <= 0) return;
            String name = stack.getName().getString();
            var allowed = new HashSet<String>();
            for (String part : types.get().split(",")) if (!part.isBlank()) allowed.add(part.trim().contains(":") ? part.trim() : "minecraft:" + part.trim());
            double r = range.get();
            var targets = new ArrayList<Entity>();
            for (var e : client.world.getOtherEntities(player, player.getBoundingBox().expand(r), x -> x instanceof MobEntity && x.isAlive())) {
                if (player.squaredDistanceTo(e) > r * r || tagged.containsKey(e.getId())) continue;
                if (e.hasCustomName() && e.getCustomName().getString().equals(name)) continue;
                if (!allowed.isEmpty() && !allowed.contains(Registries.ENTITY_TYPE.getId(e.getType()).toString())) continue;
                targets.add(e);
            }
            if (targets.isEmpty()) return;
            targets.sort(Comparator.comparingDouble(player::squaredDistanceTo));
            int due = pace.due(cooldown.get(), Math.min(BURST, Math.min(left, targets.size())));
            for (int i = 0; i < due; i++) {
                var e = targets.get(i);
                client.interactionManager.interactEntity(player, e, hand);
                player.swingHand(hand);
                tagged.put(e.getId(), now);
                unconfirmed++;
                lastUse = now;
            }
        }

        /**
         * Name tags still free to use. The client never shrinks the stack for a name tag, so uses the server has
         * not taken yet are counted off until the stack drops; after 1.5 s without a drop they were refused (out
         * of reach) and count again. Creative keeps the stack (PlayerEntity.interact restores it).
         */
        private int budget(ClientPlayerEntity player, Hand hand, ItemStack stack, long now) {
            if (player.getAbilities().creativeMode) { unconfirmed = 0; return Integer.MAX_VALUE; }
            int slot = hand == Hand.MAIN_HAND ? player.getInventory().selectedSlot : PlayerInventory.OFF_HAND_SLOT;
            int count = stack.getCount();
            if (slot != stackSlot) { stackSlot = slot; unconfirmed = 0; }
            else if (count < lastCount) unconfirmed = Math.max(0, unconfirmed - (lastCount - count));
            if (unconfirmed > 0 && now - lastUse > 1500) unconfirmed = 0;
            lastCount = count;
            return count - unconfirmed;
        }

        public void onDisable() { tagged.clear(); unconfirmed = 0; stackSlot = -1; pace.reset(); }
    }

    // ---- auto fish ----------------------------------------------------------------------------------------

    /** Reels in on a bite and casts again after the recast delay; stops when the rod is nearly broken. */
    static final class AutoFish implements ToggleFeature {
        private final Setting<Integer> recast = millis("recast_delay_ms", 750, 0, 5000).ticks("recast_delay");
        private final Setting<Integer> durability = integer("min_durability", 5, 0, 64);
        private final Pace pace = new Pace();
        /** Reeled in and waiting to cast again, and the entity id of the bobber that was reeled in. */
        private boolean reeled;
        private int reeledId;
        public String id() { return "auto_fish"; }
        public String category() { return "other"; }
        public String subcategory() { return "building"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(recast, durability); }
        public void tick() {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            if (player == null || client.interactionManager == null || client.currentScreen != null) return;
            var rod = player.getMainHandStack();
            if (!rod.isOf(Items.FISHING_ROD)) { reeled = false; return; }
            if (rod.isDamageable() && rod.getMaxDamage() - rod.getDamage() <= durability.get()) return;
            var bobber = player.fishHook;
            if (reeled && bobber != null && bobber.getId() != reeledId) reeled = false; // the player cast again meanwhile
            // The client keeps the bobber, still showing the catch, until the server removes it a round trip
            // later; reeling again meanwhile would make the server cast a new one (FishingRodItem.use).
            if (!reeled && bobber != null && ((BobberAccessor) bobber).modularCircuit$caughtFish()) {
                client.interactionManager.interactItem(player, Hand.MAIN_HAND);
                player.swingHand(Hand.MAIN_HAND);
                reeled = true;
                reeledId = bobber.getId();
                pace.restart(recast.get());
                return;
            }
            if (reeled && bobber == null && pace.ready(recast.get())) {
                client.interactionManager.interactItem(player, Hand.MAIN_HAND);
                player.swingHand(Hand.MAIN_HAND);
                reeled = false;
            }
        }
        public void onDisable() { reeled = false; }
    }
}
