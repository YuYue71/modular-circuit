package tw.yuyue.modularcircuit.play;

import java.util.*;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.sound.SoundInstance;
import net.minecraft.entity.Entity;
import net.minecraft.entity.mob.EndermanEntity;
import net.minecraft.entity.mob.Monster;
import net.minecraft.item.*;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.*;
import net.minecraft.util.math.*;
import net.minecraft.world.RaycastContext;
import tw.yuyue.modularcircuit.api.*;
import tw.yuyue.modularcircuit.control.Control;
import tw.yuyue.modularcircuit.visual.Draw;
import static tw.yuyue.modularcircuit.api.Setting.*;

/** 1.3.2 interaction protection, targeting, rotation, gaze and sound filters. */
public final class Protection {
    private Protection() {}

    static Set<String> ids(String list) {
        var out = new HashSet<String>();
        for (String part : list.split(",")) {
            String id = part.strip().toLowerCase(Locale.ROOT);
            if (id.isEmpty()) continue;
            out.add(id.contains(":") ? id : "minecraft:" + id);
        }
        return out;
    }
    static void tell(String key, Object... args) {
        var player = MinecraftClient.getInstance().player;
        if (player != null) player.sendMessage(Text.translatable(key, args), true);
    }

    public static void register(FeatureRegistrar r) {
        var guard = new NoInteract();
        r.register(guard);
        r.register(guard.bypass);
        r.register(new MiningTrace());
        r.register(new LiquidInteract());
        var lock = new RotationLock();
        r.register(lock);
        r.register(lock.unlock);
        r.register(new EndermanLook());
        r.register(new SoundFilter());
    }

    static class Child implements HoldFeature {
        private final String id, parent, category;
        volatile boolean down;
        Child(String id, String parent, String category) { this.id = id; this.parent = parent; this.category = category; }
        public String id() { return id; }
        public String category() { return category; }
        public String subcategory() { return "player"; }
        public boolean listed() { return false; }
        public String parentId() { return parent; }
        public boolean requiresWorld() { return true; }
        public void onEnable() { down = true; }
        public void onDisable() { down = false; }
    }

    // ---- interaction protection -------------------------------------------------------------

    static final class NoInteract implements ToggleFeature {
        static NoInteract live;
        final Child bypass = new Child("no_interact_bypass", "no_interact", "other");
        private final Setting<String> use = string("use_blocks", "repeater,comparator", 2048),
                mine = string("mine_blocks", "", 2048), attack = string("attack_entities", "villager", 2048);
        private final Setting<Boolean> notify = bool("notify", true);
        private Set<String> useIds = Set.of(), mineIds = Set.of(), attackIds = Set.of();
        private String cache = "";
        private long lastNotice;
        public String id() { return "no_interact"; }
        public String category() { return "other"; }
        public String subcategory() { return "player"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(use, mine, attack, notify); }
        public void onEnable() { live = this; refresh(); }
        public void onDisable() { if (live == this) live = null; }
        public void tick() { refresh(); }
        private void refresh() {
            String key = use.get() + "|" + mine.get() + "|" + attack.get();
            if (key.equals(cache)) return;
            cache = key;
            useIds = ids(use.get()); mineIds = ids(mine.get()); attackIds = ids(attack.get());
        }
        private boolean deny(Set<String> set, Identifier id) {
            if (bypass.down || !set.contains(id.toString())) return false;
            long now = System.currentTimeMillis();
            if (notify.get() && now - lastNotice > 1500) { lastNotice = now; tell("mc.ui.protect_blocked", id.getPath()); }
            return true;
        }
    }

    public static boolean denyUse(BlockHitResult hit) {
        var guard = NoInteract.live;
        var world = MinecraftClient.getInstance().world;
        return guard != null && world != null && guard.deny(guard.useIds, Registries.BLOCK.getId(world.getBlockState(hit.getBlockPos()).getBlock()));
    }
    public static boolean denyMine(BlockPos pos) {
        var guard = NoInteract.live;
        var world = MinecraftClient.getInstance().world;
        return guard != null && world != null && guard.deny(guard.mineIds, Registries.BLOCK.getId(world.getBlockState(pos).getBlock()));
    }
    public static boolean denyAttack(Entity target) {
        var guard = NoInteract.live;
        return guard != null && guard.deny(guard.attackIds, Registries.ENTITY_TYPE.getId(target.getType()));
    }

    // ---- targeting -------------------------------------------------------------------------

    static final class MiningTrace implements ToggleFeature, WorldRenderer {
        static MiningTrace live;
        private final Setting<Boolean> hostile = bool("ignore_hostile", false), pickaxes = bool("pickaxes", true),
                shovels = bool("shovels", true), hoes = bool("hoes", true), axes = bool("axes", false), shears = bool("shears", false),
                swords = bool("swords", false), hand = bool("empty_hand", false), others = bool("other_items", false),
                outline = bool("outline", true);
        private final tw.yuyue.modularcircuit.visual.FrameStyle style = tw.yuyue.modularcircuit.visual.FrameStyle.create("mining_trace");
        BlockPos skipped;
        public String id() { return "mining_trace"; }
        public String category() { return "fixes"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() {
            var list = new ArrayList<Setting<?>>(List.of(pickaxes, shovels, hoes, axes, shears, swords, hand, others, hostile, outline));
            list.addAll(style.settings());
            return list;
        }
        public void onEnable() { live = this; }
        public void onDisable() { if (live == this) live = null; skipped = null; }
        boolean tool(ItemStack stack) {
            if (stack.isEmpty()) return hand.get();
            Item item = stack.getItem();
            if (item instanceof PickaxeItem) return pickaxes.get();
            if (item instanceof ShovelItem) return shovels.get();
            if (item instanceof HoeItem) return hoes.get();
            if (item instanceof AxeItem) return axes.get();
            if (item instanceof ShearsItem) return shears.get();
            if (item instanceof SwordItem) return swords.get();
            return others.get();
        }
        public void renderWorld(WorldRenderContext ctx) {
            if (outline.get() && skipped != null) Draw.outlines(ctx, List.of(new Box(skipped).expand(.004)), 0xFFD24D, true, "mining_trace");
        }
    }

    static final class LiquidInteract implements ToggleFeature {
        static LiquidInteract live;
        private final Setting<Boolean> sources = bool("sources_only", true);
        public String id() { return "liquid_interact"; }
        public String category() { return "fixes"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(sources); }
        public void onEnable() { live = this; }
        public void onDisable() { if (live == this) live = null; }
    }

    /** Called after vanilla picks the crosshair target each frame. */
    public static void retarget(float tickDelta) {
        var client = MinecraftClient.getInstance();
        var player = client.player;
        if (player == null || client.world == null || client.interactionManager == null) return;
        var trace = MiningTrace.live;
        if (trace != null) trace.skipped = null;
        double reach = client.interactionManager.getReachDistance();
        if (trace != null && client.crosshairTarget instanceof EntityHitResult e && trace.tool(player.getMainHandStack())
                && (trace.hostile.get() || !(e.getEntity() instanceof Monster))) {
            var block = player.raycast(reach, tickDelta, false);
            if (block instanceof BlockHitResult b && b.getType() == HitResult.Type.BLOCK) {
                client.crosshairTarget = b;
                client.targetedEntity = null;
                trace.skipped = b.getBlockPos();
            }
        }
        var liquid = LiquidInteract.live;
        if (liquid != null && player.getMainHandStack().getItem() instanceof BlockItem
                && !(client.crosshairTarget instanceof EntityHitResult)) {
            var eye = player.getCameraPosVec(tickDelta);
            var end = eye.add(player.getRotationVec(tickDelta).multiply(reach));
            var hit = client.world.raycast(new RaycastContext(eye, end, RaycastContext.ShapeType.OUTLINE,
                    liquid.sources.get() ? RaycastContext.FluidHandling.SOURCE_ONLY : RaycastContext.FluidHandling.ANY, player));
            if (hit.getType() == HitResult.Type.BLOCK && !client.world.getFluidState(hit.getBlockPos()).isEmpty()
                    && (client.crosshairTarget == null || client.crosshairTarget.getType() == HitResult.Type.MISS
                    || client.crosshairTarget.getPos().squaredDistanceTo(eye) > hit.getPos().squaredDistanceTo(eye) + 1e-4))
                client.crosshairTarget = hit;
        }
    }

    // ---- rotation lock ----------------------------------------------------------------------

    static final class RotationLock implements ToggleFeature {
        static RotationLock live;
        final Child unlock = new Child("rotation_unlock", "rotation_lock", "other");
        private final Setting<String> mode = choice("mode", "current", "current", "snap");
        private final Setting<Integer> step = integer("step", 45, 1, 90);
        private final Setting<Boolean> pitch = bool("lock_pitch", true);
        private float yaw, pitchValue;
        public String id() { return "rotation_lock"; }
        public String category() { return "other"; }
        public String subcategory() { return "player"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(mode, step, pitch); }
        public void onEnable() {
            var player = MinecraftClient.getInstance().player;
            if (player == null) return;
            if (!Control.claim(id(), Control.Input.ROTATION)) {
                tell("mc.ui.control_busy", Control.owner(Control.Input.ROTATION));
                return;
            }
            capture(player.getYaw(), player.getPitch());
            live = this;
        }
        private void capture(float y, float p) {
            if (mode.get().equals("snap")) {
                int s = step.get();
                y = Math.round(y / s) * (float) s;
                p = MathHelper.clamp(Math.round(p / s) * (float) s, -90, 90);
            }
            yaw = y; pitchValue = p;
        }
        public void onDisable() { if (live == this) live = null; Control.release(id()); }
        public void tick() {
            var player = MinecraftClient.getInstance().player;
            if (live != this || player == null) return;
            if (unlock.down) { capture(player.getYaw(), player.getPitch()); return; }
            player.setYaw(yaw);
            if (pitch.get()) player.setPitch(pitchValue);
        }
    }

    /** True when the look change must be dropped. Records manual look either way. */
    public static boolean blockLook(double dx, double dy) {
        Control.lookedManually();
        var lock = RotationLock.live;
        if (lock == null || lock.unlock.down) return false;
        if (!lock.pitch.get()) {
            var player = MinecraftClient.getInstance().player;
            if (player != null) player.setPitch(MathHelper.clamp(player.getPitch() + (float) dy * .15f, -90, 90));
        }
        return true;
    }

    // ---- enderman gaze -----------------------------------------------------------------------

    static final class EndermanLook implements ToggleFeature {
        private final Setting<String> mode = choice("mode", "avoid", "warn", "avoid");
        private long lastWarn;
        public String id() { return "enderman_look"; }
        public String category() { return "other"; }
        public String subcategory() { return "player"; }
        public boolean requiresWorld() { return true; }
        public List<Setting<?>> settings() { return List.of(mode); }
        public void tick() {
            var client = MinecraftClient.getInstance();
            var player = client.player;
            if (player == null || client.world == null) return;
            if (player.getInventory().armor.get(3).isOf(Items.CARVED_PUMPKIN)) return;
            var look = player.getRotationVec(1).normalize();
            for (var e : client.world.getEntitiesByClass(EndermanEntity.class, player.getBoundingBox().expand(64), x -> true)) {
                var to = new Vec3d(e.getX() - player.getX(), e.getEyeY() - player.getEyeY(), e.getZ() - player.getZ());
                double len = to.length();
                if (len < 1e-3 || look.dotProduct(to.normalize()) <= 1 - .025 / len || !player.canSee(e)) continue;
                long now = System.currentTimeMillis();
                // Safety wins over mouse movement: players move the mouse all the time, so waiting for a still mouse never fired.
                // Only a feature that owns rotation, such as the rotation lock, keeps the view.
                boolean avoid = mode.get().equals("avoid") && Control.free(Control.Input.ROTATION, id());
                if (avoid) {
                    float away = to.y / len > look.y ? 15 : -15;
                    player.setPitch(MathHelper.clamp(player.getPitch() + away, -90, 90));
                    player.prevPitch = player.getPitch();
                }
                if (now - lastWarn > 1000) { lastWarn = now; tell(avoid ? "mc.ui.enderman_avoided" : "mc.ui.enderman_warn"); }
                return;
            }
        }
    }

    // ---- sound filter ------------------------------------------------------------------------

    /** A sound group: a volume slider over sound IDs that share a pattern. */
    record Group(Setting<Integer> volume, java.util.function.Predicate<String> match) {}

    static final class SoundFilter implements ToggleFeature, HudRenderer {
        static SoundFilter live;
        private final List<Group> groups = List.of(
                group("piston", 40, p -> p.startsWith("block.piston.")),
                group("dispenser", 40, p -> p.startsWith("block.dispenser.")),
                group("minecart", 20, p -> p.startsWith("entity.minecart.")),
                group("redstone_click", 100, p -> p.contains("button.click") || p.startsWith("block.lever.")
                        || p.startsWith("block.comparator.") || p.contains("pressure_plate.") || p.startsWith("block.tripwire.")),
                group("doors", 100, p -> p.contains("door.") || p.contains("fence_gate.")),
                group("note_block", 100, p -> p.startsWith("block.note_block.")),
                group("explosion", 100, p -> p.equals("entity.generic.explode") || p.equals("entity.tnt.primed")),
                group("villager", 100, p -> p.startsWith("entity.villager.") || p.startsWith("entity.wandering_trader.")),
                group("mobs", 100, p -> p.startsWith("entity.") && (p.endsWith(".ambient") || p.endsWith(".step"))),
                group("weather", 100, p -> p.startsWith("weather.")),
                group("ambient", 100, p -> p.startsWith("ambient.")));
        private final Setting<Boolean> showIds = bool("show_ids", false);
        private final Setting<String> muted = string("muted", "", 4096), volumes = string("volumes", "", 4096);
        private Map<String, Float> table = Map.of();
        private final Map<String, Float> resolved = new java.util.concurrent.ConcurrentHashMap<>();
        private final LinkedHashMap<String, Long> recent = new LinkedHashMap<>();
        private String cache = "";
        private static Group group(String id, int initial, java.util.function.Predicate<String> match) {
            return new Group(integer("group_" + id, initial, 0, 100), match);
        }
        public String id() { return "sound_filter"; }
        public String category() { return "other"; }
        public String subcategory() { return "display"; }
        public List<Setting<?>> settings() {
            var list = new ArrayList<Setting<?>>();
            for (var g : groups) list.add(g.volume);
            list.addAll(List.of(showIds, muted, volumes));
            return list;
        }
        public void onEnable() { refresh(); live = this; }
        public void onDisable() { if (live == this) live = null; synchronized (recent) { recent.clear(); } }
        public void tick() { refresh(); }
        float factor(String id) {
            return resolved.computeIfAbsent(id, key -> {
                Float exact = table.get(key);
                if (exact != null) return exact;
                for (var e : table.entrySet())
                    if (e.getKey().endsWith("*") && key.startsWith(e.getKey().substring(0, e.getKey().length() - 1))) return e.getValue();
                String path = key.startsWith("minecraft:") ? key.substring(10) : key;
                for (var g : groups) if (g.match.test(path)) return g.volume.get() / 100f;
                return 1f;
            });
        }
        void heard(String id) {
            if (!showIds.get()) return;
            synchronized (recent) {
                recent.remove(id);
                recent.put(id, System.currentTimeMillis());
                while (recent.size() > 8) recent.remove(recent.keySet().iterator().next());
            }
        }
        public void renderHud(net.minecraft.client.gui.DrawContext ctx, float delta) {
            if (!showIds.get()) return;
            var client = MinecraftClient.getInstance();
            if (client.options.hudHidden) return;
            long now = System.currentTimeMillis();
            List<Map.Entry<String, Long>> rows;
            synchronized (recent) { rows = new ArrayList<>(recent.entrySet()); }
            int y = 4, right = ctx.getScaledWindowWidth() - 4;
            ctx.drawTextWithShadow(client.textRenderer, Text.translatable("mc.ui.sound_recent"), right - client.textRenderer.getWidth(Text.translatable("mc.ui.sound_recent")), y, 0xFFD24D);
            for (int i = rows.size() - 1; i >= 0; i--) {
                var e = rows.get(i);
                if (now - e.getValue() > 15000) continue;
                y += 10;
                String id = e.getKey().startsWith("minecraft:") ? e.getKey().substring(10) : e.getKey();
                String line = id + "  " + Math.round(factor(e.getKey()) * 100) + "%";
                ctx.drawTextWithShadow(client.textRenderer, line, right - client.textRenderer.getWidth(line), y, 0xE0E0E0);
            }
        }
        private void refresh() {
            StringBuilder key = new StringBuilder(muted.get()).append('|').append(volumes.get());
            for (var g : groups) key.append('|').append(g.volume.get());
            if (key.toString().equals(cache)) return;
            cache = key.toString();
            resolved.clear();
            var map = new HashMap<String, Float>();
            for (String part : volumes.get().split(",")) {
                int eq = part.indexOf('=');
                if (eq <= 0) continue;
                try {
                    float v = Math.max(0, Math.min(100, Float.parseFloat(part.substring(eq + 1).strip()))) / 100f;
                    map.put(normal(part.substring(0, eq)), v);
                } catch (NumberFormatException ignored) {}
            }
            for (String id : ids(muted.get())) map.put(id, 0f);
            table = map;
        }
        private static String normal(String id) {
            id = id.strip().toLowerCase(Locale.ROOT);
            return id.contains(":") ? id : "minecraft:" + id;
        }
    }

    /** Volume factor for a sound, 1 when unfiltered. */
    public static float volume(SoundInstance sound) {
        var filter = SoundFilter.live;
        if (filter == null || sound == null || sound.getId() == null) return 1;
        return filter.factor(sound.getId().toString());
    }

    /** Called once per started sound, before muting, so muted sounds still show their ID. */
    public static void heard(SoundInstance sound) {
        var filter = SoundFilter.live;
        if (filter != null && sound != null && sound.getId() != null) filter.heard(sound.getId().toString());
    }
}
