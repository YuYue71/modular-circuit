package tw.yuyue.modularcircuit.play;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.effect.StatusEffect;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.network.packet.s2c.play.EntityStatusEffectS2CPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.server.network.ServerPlayerEntity;
import tw.yuyue.modularcircuit.mixin.EffectAccessor;

/**
 * Singleplayer extras (2.0). The mod has no server component: every feature works from the client alone.
 * When the game runs its own integrated server (singleplayer, or a LAN world it hosts), two features can also
 * change the host player there, where no client-side method exists: Speed Mine adds real Haste, Potion
 * Saver keeps effect timers from running down while the player stands still. On a remote server both
 * requests are ignored and the features fall back to their client-side behavior.
 *
 * Threading: client features write the volatile requests on the client thread; the integrated server thread
 * reads them at the end of each server tick and changes only the player whose UUID is the local player's,
 * so LAN guests are never touched. Everything else here belongs to the server thread.
 * Depends on: Fabric ServerTickEvents and ServerLifecycleEvents (also fire for the integrated server),
 * EffectAccessor (common mixin).
 */
public final class LocalServer {
    private LocalServer() {}
    /** Ticks of Haste per refresh. Speed Mine's Haste is never removed, so it outlasts a stop by at most this. */
    private static final int HASTE_TICKS = 40;
    /**
     * Highest Haste amplifier sent. EntityStatusEffectS2CPacket carries the amplifier as a signed byte, so a
     * higher one reaches the client negative and its break prediction (PlayerEntity.getBlockBreakingSpeed)
     * would run slower than the server instead of faster.
     */
    private static final int MAX_AMPLIFIER = 127;
    private static volatile UUID host;
    /** Haste amplifier requested by Speed Mine (0 = Haste I), -1 for none. */
    private static volatile int haste = -1;
    private static volatile boolean saveEffects;
    /** Server thread only: end-of-tick counter for the once-a-second resync. */
    private static int clock;
    /** Server thread only: the player whose effects are held, null when nothing is held. */
    private static ServerPlayerEntity holding;
    /** Server thread only: ticks a held effect has lost since they were last given back (see period()). */
    private static final Map<StatusEffect, Integer> owed = new HashMap<>();
    private static boolean installed;

    /** Registers the server listeners once, from client init. */
    public static void install() {
        if (installed) return;
        installed = true;
        ServerTickEvents.END_SERVER_TICK.register(LocalServer::tick);
        // A server stopped by /stop or a crash has no last tick without the player, so holding would keep the
        // old player, and through it the whole stopped server, in memory until the next singleplayer world.
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> { owed.clear(); holding = null; });
    }

    /** Client thread, every tick: remembers the local player while it plays on the integrated server. */
    public static void sync(MinecraftClient client) {
        host = client.player != null && client.isIntegratedServerRunning() ? client.player.getUuid() : null;
    }

    /** Whether the client plays on its own integrated server, so the extras take effect. */
    public static boolean available() {
        var client = MinecraftClient.getInstance();
        return client.player != null && client.isIntegratedServerRunning();
    }

    /**
     * The integrated server the client plays on, or null on a remote server. Read-only helpers such as the
     * container search post work to it with MinecraftServer.execute and hand the answer back with
     * MinecraftClient.execute; nothing outside the server thread may touch its worlds directly.
     */
    public static MinecraftServer integrated() {
        var client = MinecraftClient.getInstance();
        return client.player != null && client.isIntegratedServerRunning() ? client.getServer() : null;
    }

    /** Haste amplifier for the host (0 = Haste I, at most 127), or -1 to stop adding it. */
    public static void haste(int amplifier) { haste = amplifier < 0 ? -1 : Math.min(amplifier, MAX_AMPLIFIER); }

    /** Potion Saver: hold effect timers this tick. The client decides when the player counts as still. */
    public static void saveEffects(boolean on) { saveEffects = on; }

    /**
     * Server thread, end of every server tick. MinecraftServer.tickWorlds runs the player's own tick
     * (ServerPlayNetworkHandler.tick -> playerTick -> LivingEntity.tickStatusEffects) before this event,
     * so the tick an effect just lost can be given back here. A paused singleplayer game does not tick.
     */
    private static void tick(MinecraftServer server) {
        if (!(server instanceof IntegratedServer)) return;
        clock++;
        UUID id = host;
        ServerPlayerEntity player = id == null ? null : server.getPlayerManager().getPlayer(id);
        if (player != null) topUpHaste(player, haste);
        holdEffects(player, player != null && saveEffects);
    }

    /**
     * Keeps Haste of at least the requested level on the host. Nothing is ever removed: vanilla's
     * StatusEffectInstance.upgrade keeps a weaker but longer Haste (beacon, potion) hidden under ours and brings
     * it back when ours runs out, and a stronger one is left alone. Removing ours would also delete what is
     * hidden under it, so when Speed Mine stops asking, its short Haste simply runs out.
     */
    private static void topUpHaste(ServerPlayerEntity player, int amp) {
        if (amp < 0) return;
        var current = player.getStatusEffect(StatusEffects.HASTE);
        if (current == null || current.getAmplifier() < amp
                || current.getAmplifier() == amp && current.isDurationBelow(HASTE_TICKS / 2))
            player.addStatusEffect(new StatusEffectInstance(StatusEffects.HASTE, HASTE_TICKS, amp, true, false, false));
    }

    /**
     * Potion Saver: gives back the time each saved effect lost this tick, together with the effects hidden under
     * it, and resyncs the client once a second because the client counts its copy down on its own. Ends a hold
     * by settling what is still owed and sending a final resync, so the client shows the server's timer.
     * A different player object (respawn, another save) means the old effects are gone: nothing to settle.
     * A dimension change keeps the same object (ServerPlayerEntity.moveToWorld), so a hold survives it.
     */
    private static void holdEffects(ServerPlayerEntity player, boolean hold) {
        if (holding != null && holding != player) { owed.clear(); holding = null; }
        if (!hold) {
            if (holding != null) release();
            return;
        }
        holding = player;
        boolean resync = clock % 20 == 0;
        var present = new HashSet<StatusEffect>();
        for (var effect : player.getStatusEffects()) {
            if (!saved(effect)) continue;
            var type = effect.getEffectType();
            present.add(type);
            int lost = owed.merge(type, 1, Integer::sum);
            // Give back early when the effect would expire next tick, or it is removed before this runs again.
            if (lost >= period(effect) || effect.getDuration() <= 1) {
                extend(effect, lost);
                owed.remove(type);
            }
            if (resync) send(player, effect);
        }
        owed.keySet().retainAll(present);
    }

    /** Ends a hold of the current player: gives back what is owed and resyncs every saved effect. */
    private static void release() {
        for (var effect : holding.getStatusEffects()) {
            if (!saved(effect)) continue;
            Integer lost = owed.get(effect.getEffectType());
            if (lost != null) extend(effect, lost);
            send(holding, effect);
        }
        owed.clear();
        holding = null;
    }

    /**
     * Effects worth saving: beneficial and timed. Harmful ones keep running down (a held Hunger would drain
     * food forever). Ambient ones (beacon, conduit, and Speed Mine's own Haste) are skipped: the block
     * refreshes them in range anyway, and holding them would keep them alive outside it or after Speed Mine
     * stops. Instant ones and infinite ones have no timer to hold.
     */
    private static boolean saved(StatusEffectInstance effect) {
        var type = effect.getEffectType();
        return type.isBeneficial() && !type.isInstant() && !effect.isAmbient() && !effect.isInfinite();
    }

    /**
     * Ticks to let pass before giving them back at once. Regeneration heals when its remaining duration is a
     * multiple of 50 >> amplifier (RegenerationStatusEffect.canApplyUpdateEffect); a timer held at one value
     * would heal every tick or never, so it runs down one period and gets a whole period back, which keeps
     * the vanilla healing rhythm. It is the only beneficial vanilla effect whose action follows the timer.
     */
    private static int period(StatusEffectInstance effect) {
        return effect.getEffectType() == StatusEffects.REGENERATION ? Math.max(1, 50 >> effect.getAmplifier()) : 1;
    }

    /**
     * Adds ticks to an effect and to the effects hidden under it, which StatusEffectInstance.updateDuration
     * counts down as well. Infinite and already finished ones stay as they are.
     */
    private static void extend(StatusEffectInstance effect, int ticks) {
        for (var e = effect; e != null; e = ((EffectAccessor) e).modularCircuit$hidden()) {
            if (!e.isInfinite() && e.getDuration() > 0) ((EffectAccessor) e).modularCircuit$setDuration(e.getDuration() + ticks);
        }
    }

    private static void send(ServerPlayerEntity player, StatusEffectInstance effect) {
        player.networkHandler.sendPacket(new EntityStatusEffectS2CPacket(player.getId(), effect));
    }
}
