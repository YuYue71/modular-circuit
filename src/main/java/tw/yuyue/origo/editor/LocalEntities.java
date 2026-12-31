package tw.yuyue.origo.editor;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.entity.Entity;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.network.packet.s2c.play.EntityPassengersSetS2CPacket;
import net.minecraft.network.packet.s2c.play.HealthUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.UpdateSelectedSlotS2CPacket;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.GameMode;
import org.jetbrains.annotations.Nullable;
import org.slf4j.LoggerFactory;
import tw.yuyue.origo.analysis.PlayerDataPlan;

/**
 * What the entity data editor changes on the game's own integrated server (singleplayer, or the LAN world this
 * client hosts) where vanilla has no command for it: a player's data, set through the game's own setters, and one
 * existing entity put on another one, players included (/ride refuses a player as the vehicle).
 * The caller checks permission level 2 first, as for the commands it replaces; another server is never touched.
 *
 * Carriers: the server tells everyone near an entity who rides it, but never the player who is ridden, so their own
 * game would show nobody on their head, or somebody who has long got off. Every player something was put on here is
 * watched at the end of each server tick and sent their passengers whenever those change.
 * Depends on: PlayerDataPlan (what an edit changes), Fabric's server tick event. Used by: EntityDataSession,
 * EntityRiding. Public parts are called from the client thread and post to the server thread; the rest runs there.
 */
final class LocalEntities {
    private LocalEntities() {}

    /** Watched players and the passengers they were last told of. Server thread only. */
    private static final Map<UUID, List<Integer>> CARRIERS = new HashMap<>();
    /** The server CARRIERS belongs to; another world's server starts empty. */
    private static @Nullable MinecraftServer owner;

    static void install() { ServerTickEvents.END_SERVER_TICK.register(LocalEntities::tell); }

    // ---- riding -----------------------------------------------------------------------------------------------

    /**
     * Puts passenger on vehicle, off whatever it rides now. Completes with the reason it did not work, a key under
     * mc.ui.data.ride, or null when it did.
     */
    static CompletableFuture<String> ride(MinecraftServer server, UUID passenger, UUID vehicle) {
        return on(server, () -> {
            var rider = find(server, passenger);
            var carrier = find(server, vehicle);
            if (rider == null || carrier == null) return "gone";
            if (rider.getWorld() != carrier.getWorld()) return "other_world";
            for (Entity e = carrier; e != null; e = e.getVehicle()) if (e == rider) return "loop";
            leave(server, rider);
            // Forced, as /ride does: no cooldown, sneaking or seat limit gets in the way.
            if (!rider.startRiding(carrier, true)) return "refused";
            watch(server, carrier);
            return null;
        });
    }

    /** Lets an entity off what it rides; completes as ride does. */
    static CompletableFuture<String> dismount(MinecraftServer server, UUID passenger) {
        return on(server, () -> {
            var rider = find(server, passenger);
            if (rider == null) return "gone";
            leave(server, rider);
            return null;
        });
    }

    private static void leave(MinecraftServer server, Entity rider) {
        var from = rider.getVehicle();
        if (from == null) return;
        watch(server, from);
        rider.stopRiding();
    }

    private static void watch(MinecraftServer server, Entity vehicle) {
        if (owner != server) { CARRIERS.clear(); owner = server; }
        // No list equals null, so the next tick tells the player whatever is true by then.
        if (vehicle instanceof ServerPlayerEntity) CARRIERS.put(vehicle.getUuid(), null);
    }

    private static void tell(MinecraftServer server) {
        if (owner != server || CARRIERS.isEmpty()) return;
        for (var it = CARRIERS.entrySet().iterator(); it.hasNext(); ) {
            var entry = it.next();
            var player = server.getPlayerManager().getPlayer(entry.getKey());
            if (player == null) { it.remove(); continue; }
            var now = player.getPassengerList().stream().map(Entity::getId).toList();
            if (now.equals(entry.getValue())) continue;
            player.networkHandler.sendPacket(new EntityPassengersSetS2CPacket(player));
            if (now.isEmpty()) it.remove();
            else entry.setValue(now);
        }
    }

    private static @Nullable Entity find(MinecraftServer server, UUID uuid) {
        for (var world : server.getWorlds()) {
            var e = world.getEntity(uuid);
            if (e != null && !e.isRemoved()) return e;
        }
        return null;
    }

    // ---- player data ------------------------------------------------------------------------------------------

    /**
     * Sets what the edit changes on a player (see PlayerDataPlan for before and after). live: the newest tag read.
     * Completes with null, or a reason under mc.ui.data.ride as above ("gone").
     */
    static CompletableFuture<String> edit(MinecraftServer server, UUID uuid, NbtCompound live, NbtCompound before, NbtCompound after) {
        return on(server, () -> {
            var p = server.getPlayerManager().getPlayer(uuid);
            if (p == null) return "gone";
            state(p, before, after);
            living(p, before, after);
            things(p, before, after);
            place(server, p, live, before, after);
            return null;
        });
    }

    private static boolean has(NbtCompound before, NbtCompound after, String key) { return PlayerDataPlan.changed(before, after, key); }

    /** The game mode first, since changing it sets the abilities, which an edit may then set otherwise. */
    private static void state(ServerPlayerEntity p, NbtCompound before, NbtCompound after) {
        if (has(before, after, "playerGameType")) p.changeGameMode(GameMode.byId(after.getInt("playerGameType")));
        if (has(before, after, "abilities")) {
            var from = before.getCompound("abilities");
            var to = after.getCompound("abilities");
            var a = p.getAbilities();
            if (has(from, to, "invulnerable")) a.invulnerable = to.getBoolean("invulnerable");
            if (has(from, to, "mayfly")) a.allowFlying = to.getBoolean("mayfly");
            if (has(from, to, "flying")) a.flying = to.getBoolean("flying");
            if (has(from, to, "instabuild")) a.creativeMode = to.getBoolean("instabuild");
            if (has(from, to, "mayBuild")) a.allowModifyWorld = to.getBoolean("mayBuild");
            if (has(from, to, "flySpeed")) a.setFlySpeed(to.getFloat("flySpeed"));
            if (has(from, to, "walkSpeed")) {
                a.setWalkSpeed(to.getFloat("walkSpeed"));
                // The ability only feeds the view; the walk itself follows the attribute, which the game sets from it on load.
                var speed = p.getAttributeInstance(EntityAttributes.GENERIC_MOVEMENT_SPEED);
                if (speed != null) speed.setBaseValue(to.getFloat("walkSpeed"));
            }
            p.sendAbilitiesUpdate();
        }
        if (has(before, after, "Invulnerable")) p.setInvulnerable(after.getBoolean("Invulnerable"));
        if (has(before, after, "Silent")) p.setSilent(after.getBoolean("Silent"));
        if (has(before, after, "NoGravity")) p.setNoGravity(after.getBoolean("NoGravity"));
        if (has(before, after, "Glowing")) p.setGlowing(after.getBoolean("Glowing"));
        if (after.contains("Tags") || before.contains("Tags")) {
            var from = PlayerDataPlan.tags(before);
            var to = PlayerDataPlan.tags(after);
            for (String t : from) if (!to.contains(t)) p.removeCommandTag(t);
            for (String t : to) if (!from.contains(t)) p.addCommandTag(t);
        }
        if (has(before, after, "Score")) p.setScore(after.getInt("Score"));
    }

    private static void living(ServerPlayerEntity p, NbtCompound before, NbtCompound after) {
        for (var e : PlayerDataPlan.bases(before, after).entrySet()) {
            var attribute = Registries.ATTRIBUTE.get(new Identifier(e.getKey()));
            var instance = attribute == null ? null : p.getAttributeInstance(attribute);
            if (instance != null) instance.setBaseValue(e.getValue());
        }
        var effects = new HashMap<String, StatusEffectInstance>();
        for (var e : after.getList("active_effects", NbtElement.COMPOUND_TYPE)) {
            var effect = StatusEffectInstance.fromNbt((NbtCompound) e);
            if (effect != null) effects.put(String.valueOf(Registries.STATUS_EFFECT.getId(effect.getEffectType())), effect);
        }
        for (String id : PlayerDataPlan.changedEffects(before, after)) {
            var type = Registries.STATUS_EFFECT.get(new Identifier(id));
            if (type != null) p.removeStatusEffect(type);
            if (effects.get(id) != null) p.addStatusEffect(effects.get(id));
        }
        // After the attributes, since the highest health is one of them.
        if (has(before, after, "AbsorptionAmount")) p.setAbsorptionAmount(after.getFloat("AbsorptionAmount"));
        var hunger = p.getHungerManager();
        if (has(before, after, "foodLevel")) hunger.setFoodLevel(MathHelper.clamp(after.getInt("foodLevel"), 0, 20));
        if (has(before, after, "foodSaturationLevel")) hunger.setSaturationLevel(Math.max(0, after.getFloat("foodSaturationLevel")));
        if (has(before, after, "foodExhaustionLevel")) hunger.setExhaustion(MathHelper.clamp(after.getFloat("foodExhaustionLevel"), 0, 40));
        if (has(before, after, "Air")) p.setAir(after.getShort("Air"));
        if (has(before, after, "Fire")) p.setFireTicks(after.getShort("Fire"));
        if (has(before, after, "TicksFrozen")) p.setFrozenTicks(after.getInt("TicksFrozen"));
        if (has(before, after, "FallDistance")) p.fallDistance = after.getFloat("FallDistance");
        if (has(before, after, "PortalCooldown")) p.setPortalCooldown(after.getInt("PortalCooldown"));
        if (has(before, after, "Health")) {
            // Health 0 set by hand would leave a dead player who dropped nothing: a real death instead, as /kill.
            if (after.getFloat("Health") > 0) p.setHealth(after.getFloat("Health"));
            else p.kill();
        }
        // The server itself sends saturation only together with another change.
        p.networkHandler.sendPacket(new HealthUpdateS2CPacket(p.getHealth(), hunger.getFoodLevel(), hunger.getSaturationLevel()));
        if (has(before, after, "XpTotal")) p.totalExperience = Math.max(0, after.getInt("XpTotal"));
        if (has(before, after, "XpP")) p.experienceProgress = MathHelper.clamp(after.getFloat("XpP"), 0, 0.9999f);
        // This setter is also what makes the server send the experience again.
        if (has(before, after, "XpLevel") || has(before, after, "XpP") || has(before, after, "XpTotal"))
            p.setExperienceLevel(has(before, after, "XpLevel") ? Math.max(0, after.getInt("XpLevel")) : p.experienceLevel);
    }

    /** Only the slots the edit changed are set; the open screen and the player's own copy follow at the next tick. */
    private static void things(ServerPlayerEntity p, NbtCompound before, NbtCompound after) {
        var inventory = PlayerDataPlan.slots(after, "Inventory");
        for (int slot : PlayerDataPlan.changedSlots(before, after, "Inventory")) p.getInventory().setStack(index(slot), stack(inventory.get(slot)));
        var ender = PlayerDataPlan.slots(after, "EnderItems");
        for (int slot : PlayerDataPlan.changedSlots(before, after, "EnderItems")) p.getEnderChestInventory().setStack(slot, stack(ender.get(slot)));
        if (has(before, after, "SelectedItemSlot")) {
            p.getInventory().selectedSlot = after.getInt("SelectedItemSlot");
            p.networkHandler.sendPacket(new UpdateSelectedSlotS2CPacket(p.getInventory().selectedSlot));
        }
    }

    /** The inventory index of a slot number: the armor and the off hand come after the 36 slots. */
    private static int index(int slot) {
        return slot == PlayerDataPlan.OFFHAND ? 40 : slot >= PlayerDataPlan.FEET ? slot - PlayerDataPlan.FEET + 36 : slot;
    }

    private static ItemStack stack(@Nullable NbtCompound tag) { return tag == null ? ItemStack.EMPTY : ItemStack.fromNbt(tag); }

    private static void place(MinecraftServer server, ServerPlayerEntity p, NbtCompound live, NbtCompound before, NbtCompound after) {
        if (PlayerDataPlan.spawnChanged(before, after)) {
            var key = RegistryKey.of(RegistryKeys.WORLD, new Identifier(PlayerDataPlan.spawnDimension(live, after)));
            var at = PlayerDataPlan.spawnPoint(live, after);
            boolean forced = after.contains("SpawnForced") ? after.getBoolean("SpawnForced") : !live.contains("SpawnForced") || live.getBoolean("SpawnForced");
            if (server.getWorld(key) != null) p.setSpawnPoint(key, new BlockPos(at[0], at[1], at[2]), PlayerDataPlan.spawnAngle(live, after), forced, false);
        }
        boolean moved = has(before, after, "Pos"), turned = has(before, after, "Rotation");
        if (moved || turned) {
            double x = coordinate(before, after, 0, p.getX()), y = coordinate(before, after, 1, p.getY()), z = coordinate(before, after, 2, p.getZ());
            float yaw = turned && PlayerDataPlan.axis(before, after, "Rotation", 0) ? (float) PlayerDataPlan.at(after, "Rotation", 0) : p.getYaw();
            float pitch = turned && PlayerDataPlan.axis(before, after, "Rotation", 1) ? (float) PlayerDataPlan.at(after, "Rotation", 1) : p.getPitch();
            // A new look alone keeps the player in their seat; a new place takes them off it, as /tp does.
            if (moved) p.stopRiding();
            p.networkHandler.requestTeleport(MathHelper.clamp(x, -3.0E7, 3.0E7), MathHelper.clamp(y, -2.0E7, 2.0E7), MathHelper.clamp(z, -3.0E7, 3.0E7),
                    MathHelper.wrapDegrees(yaw), MathHelper.clamp(pitch, -90, 90));
        }
        if (has(before, after, "Motion")) {
            var now = p.getVelocity();
            p.setVelocity(motion(before, after, 0, now.x), motion(before, after, 1, now.y), motion(before, after, 2, now.z));
            // A player's motion is their own client's: this flag sends it to them as well.
            p.velocityModified = true;
        }
    }

    private static double coordinate(NbtCompound before, NbtCompound after, int i, double now) {
        return PlayerDataPlan.changed(before, after, "Pos") && PlayerDataPlan.axis(before, after, "Pos", i) ? PlayerDataPlan.at(after, "Pos", i) : now;
    }

    private static double motion(NbtCompound before, NbtCompound after, int i, double now) {
        return PlayerDataPlan.axis(before, after, "Motion", i) ? PlayerDataPlan.at(after, "Motion", i) : now;
    }

    /** Runs work on the server thread; a failure there completes with "failed" instead of stopping the server. */
    private static CompletableFuture<String> on(MinecraftServer server, Supplier<String> work) {
        var done = new CompletableFuture<String>();
        server.execute(() -> {
            try {
                done.complete(work.get());
            } catch (RuntimeException e) {
                LoggerFactory.getLogger("Origo").warn("Entity data editor: the change failed", e);
                done.complete("failed");
            }
        });
        return done;
    }
}
