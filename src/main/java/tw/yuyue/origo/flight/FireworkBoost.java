package tw.yuyue.origo.flight;

import java.util.UUID;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.registry.RegistryKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.world.border.WorldBorder;

/**
 * Stacking firework boost of the Elytra experience (user decisions, 4.1.0 and 2026-12-30): every firework used while
 * gliding raises the target speed by the gain of its flight duration level L, boost_base x (1 + boost_ratio)^(L - 1)
 * (user request 2026-12-31: one base raised by a fixed ratio per level, for any level a command can give, 0 to 127;
 * below 0 vanilla's rocket burns out almost at once, so it adds nothing and does not renew the hold), plus a bonus of
 * that gain (in blocks per
 * second) times the speed times boost_percent (user decision 2026-12-30, the mixed formula: speed + gain + gain x
 * speed x 0.28%), on top of a climb still under way, so fireworks used one after another stack without limit, every
 * one of them, also many in a tick from a fast-click mod (user decision 2026-12-30; it was one in 4 ticks), a
 * longer flight duration stacks faster, and the bonus makes the stacking speed up as the speed grows: with the
 * defaults (1.33, 73% and 2.44, user request 2026-12-31: on a server a slow start, then faster than vanilla, up to
 * 300 blocks per second, by the existing settings only) the bonus outweighs the gain from 41 blocks per second, a
 * little above vanilla firework speed, so each duration 3 firework adds about a tenth of the speed, and 17 of them
 * (38 s) reach 300 blocks per second, where the multiplayer limit stops the climb. The speed climbs to the target in about a
 * second. While fireworks keep coming the speed holds: for boost_hold seconds after the last one
 * the glide loses nothing to air drag; then the drag comes back over boost_fade seconds, so the speed starts to fall
 * slowly and ends at vanilla's drag. Gravity and the elytra's lift still act, so pitching up still trades speed for
 * height. A target is dropped once reached, so a firework used after slowing down adds to the lower speed only.
 *
 * Why a firework counts when it is used, not when its rocket pushes (changed 2026-12-30: the user still saw held
 * fireworks stall at some speed): the client only gets a rocket once the server has sent the rocket's chunk
 * (ThreadedAnvilChunkStorage.isTracked), so at high speed rockets came late or never and their pushes counted for
 * less and less. FireworkRocketItem.use runs on both sides right away with the stack in hand (FireworkUseMixin), and
 * the climb and the hold run in the player's own glide step (FireworkGlideMixin), which needs no rocket. The rocket's
 * push (FireworkBoostMixin) only steers: vanilla's pull toward the look at the speed the player has, or vanilla's own
 * push while that is faster, so a takeoff from slow speed and the first firework fly as vanilla.
 *
 * Load limit (load_limit, user decision 2026-12-30; off by default since 2026-12-31, user decision, so a fast
 * flight in singleplayer where the cruise cannot run lags until the player turns it on): the client keeps flying
 * into chunks it has no
 * data for (ClientWorld.isChunkLoaded is always true, so ClientPlayerEntity.tick never waits; they are empty air),
 * while the integrated server has to build every chunk the host's player enters, on its own thread when a block
 * there is read, so at speed the whole game stutters (the user's log: the server fell 864 ticks, 43 s, behind).
 * So once per client tick the chunks straight ahead along the horizontal flight are tested in the client's chunk
 * manager, out to the view distance less one: when fewer than LAG_ON of them have data the map lags, fireworks add
 * nothing and the hold stops, so vanilla drag slows the flight; below LAG_BRAKE the glide also loses BRAKE a tick;
 * from LAG_OFF the boost works again. It only acts above vanilla firework speed, so vanilla flight is untouched, and
 * the flags it writes are read by the integrated server's copy too, so both sides of the host slow alike. With the
 * cruise on in a world of one's own the load limit stays out where the cruise can run (open sky): it takes over.
 *
 * Hyperspeed cruise (cruise, on by default, from cruise_mach, 2 by default since 2026-12-31, 3 before; user
 * decision 2026-12-30, after a run
 * with the load limit off left the server a backlog that took 58 s to save and then failed with a StackOverflowError):
 * only where the client runs the integrated server. Past cruise_mach the host's player on that server is parked:
 * CruiseServerMixin drops its move packets and FireworkGlideMixin freezes its glide (the server runs a player's
 * physics every tick and puts it back at the last packet's spot, ServerPlayNetworkHandler.tick, so frozen it neither
 * builds a fall distance nor reads blocks ahead), so no chunk along the way is asked for. Turning chunk tickets off
 * alone would not do: the server still builds the chunk under its player when a block there is read. The local
 * player meanwhile flies level (level()), climbing to 16 above the build limit, because at millions of blocks a
 * second a slight pitch would reach the bottom of the world within a tick, and
 * moves without the collision step (cruiseStep(), CruiseMoveMixin), which would walk every block of the swept box;
 * the world border still stops it. Below CRUISE_EXIT_BPS, or when it lands, dies or turns the cruise off, a server
 * task moves the parked player to the local one, syncs the handler's last position and the chunk tickets, and only
 * then lets packets through, so the server never sees a jump of millions of blocks in one move. Saving mid-cruise
 * keeps the parked spot, so the player comes back there; multiplayer servers are never touched. A dimension with a
 * ceiling (the Nether) has no cruise: under its roof the flight would cross terrain it cannot see and could end inside
 * netherrack or lava, and above the roof it would strand the player there (openSky()).
 *
 * Sneak brake (sneak_brake, on, user decision 2026-12-30): holding sneak while gliding drops any climb and keeps
 * SNEAK_BRAKE of the speed a tick, down to vanilla firework speed; fireworks used meanwhile add nothing.
 *
 * Where: the item, the rocket and the glide step are common code, so the integrated server's copies run this too,
 * for the host's own player only: the server simulates a gliding player with its own velocity and deals the wall
 * crash damage from it (see OrigoBlack's Glide notes), so in singleplayer a crash costs what the real speed costs
 * (user decision: no crash protection, the player bears the risk). A remote server keeps its vanilla velocity.
 *
 * Speed limits: speed_cap with cap_speed is the player's own limit, an ordinary setting (user decision 2026-12-30:
 * players pick their own limit), held on both sides of a world this client hosts. In someone else's world the
 * multiplayer limit holds too (server_cap, a balance value, Mach 1 by default, at a fixed MP_MACH_BPS so the Mach 1
 * display setting cannot raise it), and the lower of the two wins (user decision 2026-12-30). A vanilla server
 * pulls back a gliding player that moves more than about 17 blocks in one tick (ServerPlayNetworkHandler.
 * onPlayerMove, "moved too quickly", 300 squared), about 340 blocks per second, so Mach 1 stays under it; the
 * cruise needs the integrated server, so on a server no speed past that helps, unless the server says otherwise: a
 * speed it grants (SpeedGrant; High Speed Chunk Guard's client-speed-limit, user decision 2026-12-31) takes the
 * multiplayer limit's place there, none for +Infinity, with the player's own limit still holding, and the load limit
 * stands aside, since that server parks a fast player and sends no chunks ahead. The host of a singleplayer or LAN
 * world is never checked.
 *
 * Riding rockets (skipsCollision): vanilla checks a rocket's collision along its velocity every tick, and a rocket
 * riding its shooter takes the shooter's velocity, so the check walks the shooter's whole tick of flight. Past
 * SKIP_COLLISION blocks a tick it is skipped: on the client its hit does nothing, and on the integrated server
 * only the host's own rockets skip it (user report 2026-12-30: sudden lag from about 10 million km/h).
 *
 * Threads: each side keeps its own Side, touched only by its own thread; ages are the player entity's tick counts of
 * that side. The client thread writes the settings into the volatile fields every tick; reset() bumps an epoch that
 * makes each side drop its state at its next touch, so the client never writes the server's Side.
 * Depends on: FlightConfig, SpeedGrant. Mixins: FireworkUseMixin, FireworkGlideMixin, FireworkBoostMixin.
 */
public final class FireworkBoost {
    private FireworkBoost() {}

    /** Speed a vanilla firework holds a gliding player at, in blocks per tick (its 1.7 pull fixed point less drag). */
    static final double VANILLA = 1.68;
    /** Share of the way to the target climbed each tick: about 96 percent in one second. */
    private static final double CLIMB = 0.15;
    /** Least climb per tick in blocks per tick, so the last bit does not crawl. */
    private static final double MIN_CLIMB = 0.02;
    /**
     * Ticks after the last use a target may still climb; past it the climb was cut off (the load limit, or a side that
     * stopped gliding steps) and the rest is dropped, so it cannot fire later as a jump.
     */
    private static final int TARGET_TICKS = 100;
    /**
     * Highest target in blocks per tick, a guard against overflow only: one tick at it crosses the world (6e7 blocks
     * from border to border) many times over. Every use counts (user decision 2026-12-30), and a fast-click mod uses
     * 30 to 60 a tick (Tweakeroo's fast right click, measured 2026-12-30), so the target, multiplied by the bonus at
     * each use, would otherwise reach infinity within seconds, and an infinite speed puts the player at NaN.
     */
    private static final double MAX_TARGET = 1.0e9;
    /** Vanilla's glide drag per tick, as the floats it multiplies by. */
    private static final double DRAG_XZ = 0.99F, DRAG_Y = 0.98F;
    /**
     * Load limit thresholds, as the share of the chunks ahead that have data: below LAG_ON the map lags, from LAG_OFF
     * it caught up (the gap keeps it from flickering at one speed), below LAG_BRAKE the glide brakes.
     */
    private static final double LAG_ON = 0.5, LAG_OFF = 0.7, LAG_BRAKE = 0.3;
    /** Horizontal speed kept per tick while braking, about 45 percent lost in a second on top of vanilla drag. */
    private static final double BRAKE = 0.97;
    /** Least horizontal speed for the brake in blocks per tick (70 per second), above a vanilla dive. */
    private static final double BRAKE_FROM = 3.5;
    /** Speed kept per tick while sneak brakes: about 96 percent lost in a second, from millions to vanilla in 4 s. */
    private static final double SNEAK_BRAKE = 0.85;
    /**
     * Speed in blocks per second below which the cruise ends, twice vanilla firework speed: ending nearer the start
     * speed would leave the server to build the whole slowdown's path, thousands of chunks again.
     */
    private static final double CRUISE_EXIT_BPS = VANILLA * 2.0 * 20.0;
    /** Blocks above the build limit the cruise climbs to, and the most it climbs or sinks per tick on the way. */
    private static final double CRUISE_ABOVE = 16.0, CRUISE_CLIMB = 20.0;
    /** Mach 1 for the multiplayer limit, fixed: the Mach 1 setting only changes the display. */
    private static final double MP_MACH_BPS = 314.0;
    /** Speed in blocks a tick past which a rocket riding its shooter skips vanilla's collision check. */
    private static final double SKIP_COLLISION = 1000.0;
    /** Highest y the cruise reaches; the server clamps move packets at 2e7. */
    private static final double CRUISE_TOP = 1.9E7;

    /** Whether the boost may act at all: the feature is live and the setting is on. Written on the client thread. */
    private static volatile boolean on;
    /** The local player's id, so the integrated server can tell its host player. */
    private static volatile UUID host;
    /**
     * The gain in blocks per tick of flight duration 1, the factor each level more multiplies it by
     * (1 + boost_ratio / 100), and the bonus rate (boost_percent / 100).
     */
    private static volatile double gainBase, growth, share;
    /** Ticks the speed holds after the last firework, and ticks the drag then takes to come back. */
    private static volatile int holdTicks, fadeTicks;
    /** Cap of the target in blocks per tick, or 0 for none; applied on the client and, for "always", the server. */
    private static volatile double clientCap, serverCap;
    /** Bumped by reset(); a Side that saw another value drops its state. */
    private static volatile int epoch;
    /**
     * Load limit: whether it is on, whether the map ahead of the local player lags now, and whether it lags enough to
     * brake. Written on the client thread each tick, read by both sides.
     */
    private static volatile boolean loadLimit, lagging, braking;
    /** Sneak brake: the setting on and the sneak key held while gliding. Written on the client thread, read by both. */
    private static volatile boolean brakeHeld;
    /**
     * The integrated server a cruise parked the host's player on, or null. Set on the client thread when the cruise
     * starts and cleared by the server's own sync task, so packets stay dropped until the server has caught up.
     */
    private static volatile MinecraftServer parkedOn;
    /** Whether the local player flies the cruise, and the altitude it flies at. Client thread only. */
    private static boolean cruiseFlight;
    private static double cruiseAltitude;

    /** Boost state of one side; only that side's thread touches it. */
    private static final class Side {
        /** Speed to climb to in blocks per tick, or NaN when none is pending. */
        double target = Double.NaN;
        /** The player's age at the last firework, or MIN when none this session. */
        int lastUse = Integer.MIN_VALUE;
        int seen;

        /** Drops the state after a reset() or when the player entity changed (its age went back). */
        void check(int age) {
            if (seen != epoch || (lastUse != Integer.MIN_VALUE && age < lastUse)) {
                seen = epoch;
                target = Double.NaN;
                lastUse = Integer.MIN_VALUE;
            }
        }

        /** Ticks since the last firework, or MAX without one. */
        int since(int age) { return lastUse == Integer.MIN_VALUE ? Integer.MAX_VALUE : age - lastUse; }
    }

    private static final Side CLIENT = new Side(), SERVER = new Side();

    /** Client tick counter and the tick a rocket last pushed the local player. Client thread only. */
    private static long now, lastPush = Long.MIN_VALUE / 2;

    /** Whether the local player climbs toward a firework's target or a rocket pushed it in the last two ticks. */
    public static boolean boosting() {
        ClientPlayerEntity player = MinecraftClient.getInstance().player;
        return now - lastPush <= 2 || (player != null && pending(CLIENT, player.age));
    }

    /**
     * The HUD's hold bar for the local player: 1 while the speed holds, falling to 0 while the drag comes back, 0
     * without fireworks or with the boost off. Client thread only.
     */
    public static float holdLevel() {
        ClientPlayerEntity player = MinecraftClient.getInstance().player;
        if (!on || player == null) return 0;
        CLIENT.check(player.age);
        int since = CLIENT.since(player.age);
        if (since <= holdTicks) return 1;
        if (fadeTicks <= 0 || since == Integer.MAX_VALUE) return 0;
        return (float) Math.max(0.0, 1.0 - (since - holdTicks) / (double) fadeTicks);
    }

    /** Whether the load limit holds the local player back now; the HUD shows LOAD. */
    public static boolean lagging() { return on && lagging; }

    /** Whether the local player flies the hyperspeed cruise; the HUD shows CRUISE. */
    public static boolean cruising() { return cruiseFlight; }

    /** Whether the sneak brake slows the local player now; the HUD shows BRAKE. */
    public static boolean sneakBraking() {
        ClientPlayerEntity player = MinecraftClient.getInstance().player;
        return on && brakeHeld && player != null && player.getVelocity().length() > VANILLA;
    }

    /** Turns the boost off; the feature's onDisable and world changes. A cruise ends first, at the player's spot. */
    public static void reset() {
        MinecraftClient client = MinecraftClient.getInstance();
        if (cruiseFlight) endCruise(client.getServer(), client.player);
        on = false;
        lagging = braking = brakeHeld = false;
        clientCap = serverCap = 0;
        lastPush = Long.MIN_VALUE / 2;
        epoch++;
    }

    /** Per client tick while the feature is live: settings for both threads and the client speed cap. */
    public static void tick(MinecraftClient client) {
        now++;
        var cfg = FlightConfig.get();
        ClientPlayerEntity player = client.player;
        on = cfg.fireworkBoost && player != null;
        host = player == null ? null : player.getUuid();
        gainBase = Math.max(0, cfg.boostBase) / 20.0;
        growth = 1.0 + Math.max(0, cfg.boostRatio) / 100.0;
        share = Math.max(0, cfg.boostPercent) / 100.0;
        holdTicks = (int) Math.round(Math.max(0, cfg.boostHoldSeconds) * 20.0);
        fadeTicks = (int) Math.round(Math.max(0, cfg.boostFadeSeconds) * 20.0);
        // Own limit everywhere; in someone else's world (no integrated server) the multiplayer one too, lower wins.
        // A speed that server grants replaces the multiplayer limit (NaN: none granted, +Infinity: no limit).
        double own = cfg.speedCap ? Math.max(0, cfg.capSpeedBps) / 20.0 : 0;
        boolean remote = client.getServer() == null;
        double granted = remote ? SpeedGrant.get() : Double.NaN;
        double multiplayer = !remote ? 0
                : !Double.isNaN(granted) ? (Double.isInfinite(granted) ? 0 : granted / 20.0)
                : cfg.serverCapMach <= 0 ? 0 : cfg.serverCapMach * MP_MACH_BPS / 20.0;
        clientCap = own > 0 && multiplayer > 0 ? Math.min(own, multiplayer) : Math.max(own, multiplayer);
        serverCap = own;
        loadLimit = cfg.loadLimit;
        IntegratedServer server = client.getServer();
        brakeHeld = on && cfg.sneakBrake && player != null && player.isFallFlying() && client.options.sneakKey.isPressed();
        updateCruise(cfg, server, player);
        // The cruise takes over where it can run; a server that grants a speed parks a fast player and sends no
        // chunks ahead, so there the load limit would only stop the boost.
        updateLoad(client, player, (cfg.cruise && server != null && openSky(player)) || !Double.isNaN(granted));
        if (player == null) return;
        // Landing ends a climb; a new flight starts from its own speed.
        if (!player.isFallFlying()) CLIENT.target = Double.NaN;
        // The cap holds the client's speed too, so a dive after a boost does not pass it either.
        else if (clientCap > 0) {
            Vec3d v = player.getVelocity();
            double speed = v.length();
            if (speed > clientCap) player.setVelocity(v.multiply(clientCap / speed));
        }
    }

    /**
     * The load limit's test, once per client tick: the share of the chunks straight ahead, along the horizontal flight
     * and out to the view distance less one (the farthest ring may never come), that the client has data for. The
     * view distance is the client's capped by the server's, so a server with a short one does not read as lag.
     */
    private static void updateLoad(MinecraftClient client, ClientPlayerEntity player, boolean cruiseTakesOver) {
        if (!on || !loadLimit || cruiseTakesOver || player == null || client.world == null || !player.isFallFlying()) {
            lagging = braking = false;
            return;
        }
        Vec3d v = player.getVelocity();
        double h = Math.sqrt(v.x * v.x + v.z * v.z);
        // At vanilla firework speed the map keeps up, and straight up or down it barely moves across chunks.
        if (h <= VANILLA) {
            lagging = braking = false;
            return;
        }
        int samples = Math.max(2, client.options.getClampedViewDistance() - 1);
        double dx = v.x / h * 16.0, dz = v.z / h * 16.0;
        var chunks = client.world.getChunkManager();
        int loaded = samples;
        for (int i = 1; i <= samples; i++) {
            int cx = MathHelper.floor(player.getX() + dx * i) >> 4;
            int cz = MathHelper.floor(player.getZ() + dz * i) >> 4;
            // ChunkManager.isChunkLoaded asks for the chunk without making one: null, so false, while it has no data.
            if (!chunks.isChunkLoaded(cx, cz)) {
                loaded = i - 1;
                break;
            }
        }
        double share = loaded / (double) samples;
        lagging = lagging ? share < LAG_OFF : share < LAG_ON;
        braking = lagging && share < LAG_BRAKE;
    }

    /**
     * The cruise's switch, once per client tick: starts past cruise_mach while gliding in a world this client hosts,
     * ends below CRUISE_EXIT_BPS or when it can no longer go on. A parked server that is gone (the world was left)
     * drops out here; that server saved the parked spot.
     */
    private static void updateCruise(FlightConfig cfg, IntegratedServer server, ClientPlayerEntity player) {
        if (parkedOn != null && parkedOn != server) {
            parkedOn = null;
            cruiseFlight = false;
        }
        boolean can = on && cfg.cruise && server != null && openSky(player) && player.isAlive() && player.isFallFlying();
        double speed = player == null ? 0 : player.getVelocity().length() * 20.0;
        if (!cruiseFlight) {
            if (can && parkedOn == null && speed >= Math.max(1.0, cfg.cruiseMach) * cfg.machSpeedBlocksPerSec) {
                cruiseAltitude = Math.max(player.getY(), player.getWorld().getTopY() + CRUISE_ABOVE);
                parkedOn = server;
                cruiseFlight = true;
            }
        } else if (!can || speed < CRUISE_EXIT_BPS) {
            endCruise(server, player);
        }
    }

    /** Whether the player's dimension is open to the sky above its build limit, so the cruise may run there. */
    private static boolean openSky(ClientPlayerEntity player) {
        return player != null && !player.getWorld().getDimension().hasCeiling();
    }

    /**
     * Ends the cruise on the client now and on the server through a task on its thread, which moves the parked player
     * to where the local one is (position, look, velocity, no fall distance), syncs the handler's last position so the
     * next packet is a short move, moves the chunk tickets there, and only then clears parkedOn. With the local player
     * dead or gone there is nothing to move: the packets just flow again.
     */
    private static void endCruise(IntegratedServer server, ClientPlayerEntity player) {
        cruiseFlight = false;
        MinecraftServer parked = parkedOn;
        if (parked == null) return;
        if (server != parked) {
            parkedOn = null;
            return;
        }
        if (player == null || !player.isAlive()) {
            server.execute(() -> {
                if (parkedOn == parked) parkedOn = null;
            });
            return;
        }
        UUID id = player.getUuid();
        RegistryKey<World> dimension = player.getWorld().getRegistryKey();
        double x = player.getX(), y = player.getY(), z = player.getZ();
        float yaw = player.getYaw(), pitch = player.getPitch();
        Vec3d velocity = player.getVelocity();
        server.execute(() -> {
            ServerPlayerEntity sp = server.getPlayerManager().getPlayer(id);
            if (sp != null && sp.isAlive() && sp.getWorld().getRegistryKey() == dimension) {
                sp.refreshPositionAndAngles(x, y, z, yaw, pitch);
                sp.setVelocity(velocity);
                sp.fallDistance = 0;
                sp.networkHandler.syncWithPlayerPosition();
                sp.getServerWorld().getChunkManager().updatePosition(sp);
            }
            if (parkedOn == parked) parkedOn = null;
        });
    }

    /**
     * CruiseServerMixin and FireworkGlideMixin: whether entity is the host's player on the server a cruise parked it
     * on, so its move packets are dropped and its glide frozen. Read on the network and server threads.
     */
    public static boolean parked(Entity entity) {
        MinecraftServer server = parkedOn;
        if (server == null || !(entity instanceof ServerPlayerEntity sp) || entity.getWorld().isClient) return false;
        return sp.getServer() == server && sp.getUuid().equals(host);
    }

    /**
     * CruiseMoveMixin, in Entity.move in place of the collision step: the movement the local player makes this tick
     * during a cruise, or null to collide as usual. Nothing ahead is loaded, and vanilla's step walks every block of
     * the swept box (BlockCollisionSpliterator), hundreds of millions in one diagonal tick at these speeds, so the
     * cruise goes straight through; the world border, the bottom of the world and CRUISE_TOP still stop it, and
     * Entity.move then zeroes the speed on that axis as for any collision.
     */
    public static Vec3d cruiseStep(Entity entity, Vec3d movement) {
        if (!cruiseFlight || !entity.getWorld().isClient || entity != MinecraftClient.getInstance().player) return null;
        WorldBorder border = entity.getWorld().getWorldBorder();
        double x = MathHelper.clamp(entity.getX() + movement.x, border.getBoundWest() + 1.0, border.getBoundEast() - 1.0);
        double z = MathHelper.clamp(entity.getZ() + movement.z, border.getBoundNorth() + 1.0, border.getBoundSouth() - 1.0);
        double y = MathHelper.clamp(entity.getY() + movement.y, entity.getWorld().getBottomY() + 1.0, CRUISE_TOP);
        return new Vec3d(x - entity.getX(), y - entity.getY(), z - entity.getZ());
    }

    /**
     * FireworkBoostMixin: whether a rocket riding shooter skips vanilla's collision check this tick. Only past
     * SKIP_COLLISION blocks a tick while the shooter glides, so ordinary flight keeps vanilla's hits; on the client
     * for any rider while the feature is live (the client never acts on the hit), on the integrated server for the
     * host's own rockets only.
     */
    public static boolean skipsCollision(Entity rocket, LivingEntity shooter) {
        if (shooter == null || !shooter.isFallFlying()) return false;
        if (rocket.getVelocity().lengthSquared() <= SKIP_COLLISION * SKIP_COLLISION) return false;
        return rocket.getWorld().isClient ? on : ours(shooter);
    }

    /** Whether this side boosts the entity: the local player in the client world, the host's player on its server. */
    public static boolean ours(LivingEntity shooter) {
        if (!on) return false;
        if (shooter.getWorld().isClient) return shooter == MinecraftClient.getInstance().player;
        if (!(shooter instanceof ServerPlayerEntity sp) || !sp.getUuid().equals(host)) return false;
        var server = sp.getServer();
        return server != null && server.isHost(sp.getGameProfile());
    }

    /**
     * Flight duration of a rocket's item as it is saved: 1 to 3 from crafting, -128 to 127 from commands, 1 when it
     * has none. Vanilla's rocket lives 10 x (1 + duration) ticks plus 0 to 11, so at -1 it lasts half a second at most
     * and from -2 down it bursts within its first two ticks.
     */
    public static int flight(ItemStack stack) {
        NbtCompound nbt = stack.getSubNbt("Fireworks");
        return nbt == null || !nbt.contains("Flight", NbtElement.NUMBER_TYPE) ? 1 : nbt.getByte("Flight");
    }

    private static Side side(LivingEntity entity) { return entity.getWorld().isClient ? CLIENT : SERVER; }

    /** Whether side has a target still to climb at the player's age. */
    private static boolean pending(Side side, int age) {
        return !Double.isNaN(side.target) && side.since(age) <= TARGET_TICKS;
    }

    /**
     * FireworkUseMixin, at the head of FireworkRocketItem.use on either side: a firework used while gliding. The
     * target grows from the higher of the speed and a target still climbing, so quick uses add up, all of them, up
     * to MAX_TARGET. While the map lags it adds nothing and does not renew the hold, so the speed comes down to what
     * the world loads.
     */
    public static void used(PlayerEntity user, ItemStack stack) {
        if (!user.isFallFlying() || !ours(user)) return;
        int f = flight(stack);
        if (f < 0) return;
        Side side = side(user);
        side.check(user.age);
        double speed = user.getVelocity().length();
        if (brakeHeld || (lagging && speed > VANILLA)) return;
        double base = pending(side, user.age) ? Math.max(speed, side.target) : speed;
        // Risk: a command can give level 127, so the gain can be huge (3.4 x 2^126 blocks per second at 100%); it
        // stays a finite double and the target is capped at MAX_TARGET below.
        double gain = gainBase * Math.pow(growth, f - 1);
        // The bonus is gain x speed x rate with both in blocks per second, converted back to blocks per tick:
        // (gain * 20) * (base * 20) * share / 20.
        side.target = Math.min(MAX_TARGET, base + gain + gain * 20.0 * base * share);
        side.lastUse = user.age;
    }

    /**
     * FireworkGlideMixin: the velocity a gliding entity keeps this tick, given vanilla's after its drag (dragged): for
     * this side's player the drag undone while the speed holds and partly while it fades, the climb toward a target,
     * and the cap; dragged as it is for anyone else. Runs before the move, so the tick flies at the result. While the
     * map lags: vanilla's drag with no climb, plus the brake when it lags far. The sneak brake comes first; the
     * cruise's level flight and the cap last.
     */
    public static Vec3d glide(LivingEntity entity, Vec3d dragged) {
        if (!(entity instanceof PlayerEntity) || !ours(entity)) return dragged;
        Side side = side(entity);
        side.check(entity.age);
        Vec3d v = step(side, entity, dragged);
        if (cruiseFlight && entity.getWorld().isClient) v = level(entity, v);
        double cap = entity.getWorld().isClient ? clientCap : serverCap;
        double speed = v.length();
        return cap > 0 && speed > cap ? v.multiply(cap / speed) : v;
    }

    /** glide before the level flight and the cap: the sneak brake, the load limit, the hold and the climb. */
    private static Vec3d step(Side side, LivingEntity entity, Vec3d dragged) {
        if (brakeHeld) {
            side.target = Double.NaN;
            double speed = dragged.length();
            return speed > VANILLA ? dragged.multiply(Math.max(SNEAK_BRAKE, VANILLA / speed)) : dragged;
        }
        int since = side.since(entity.age);
        if (since == Integer.MAX_VALUE) return dragged;
        if (lagging) {
            // A climb left over would jump once the map caught up, so it is dropped.
            side.target = Double.NaN;
            Vec3d v = dragged;
            if (braking && v.x * v.x + v.z * v.z > BRAKE_FROM * BRAKE_FROM) v = new Vec3d(v.x * BRAKE, v.y, v.z * BRAKE);
            return v;
        }
        Vec3d v = dragged;
        double undo = since <= holdTicks ? 1.0
                : fadeTicks <= 0 ? 0.0 : Math.max(0.0, 1.0 - (since - holdTicks) / (double) fadeTicks);
        if (undo > 0) {
            double xz = 1.0 + (1.0 / DRAG_XZ - 1.0) * undo, y = 1.0 + (1.0 / DRAG_Y - 1.0) * undo;
            v = new Vec3d(v.x * xz, v.y * y, v.z * xz);
        }
        double speed = v.length();
        if (pending(side, entity.age)) {
            if (speed >= side.target) side.target = Double.NaN;
            else if (speed > 1e-6) {
                double next = Math.min(side.target, speed + Math.max(MIN_CLIMB, (side.target - speed) * CLIMB));
                v = v.multiply(next / speed);
            }
        } else {
            side.target = Double.NaN;
        }
        return v;
    }

    /**
     * The cruise's level flight: the speed kept, all of it along the horizontal flight (or the look, flying straight
     * up or down) but a climb of at most CRUISE_CLIMB a tick toward cruiseAltitude.
     */
    private static Vec3d level(LivingEntity entity, Vec3d v) {
        double speed = v.length();
        if (speed < 1e-6) return v;
        double h = Math.sqrt(v.x * v.x + v.z * v.z);
        double dx, dz;
        if (h > 1e-6) {
            dx = v.x / h;
            dz = v.z / h;
        } else {
            float yaw = entity.getYaw() * MathHelper.RADIANS_PER_DEGREE;
            dx = -MathHelper.sin(yaw);
            dz = MathHelper.cos(yaw);
        }
        double dy = MathHelper.clamp((cruiseAltitude - entity.getY()) * 0.1, -CRUISE_CLIMB, CRUISE_CLIMB);
        dy = MathHelper.clamp(dy, -speed, speed);
        double flat = Math.sqrt(Math.max(0.0, speed * speed - dy * dy));
        return new Vec3d(dx * flat, dy, dz * flat);
    }

    /**
     * FireworkBoostMixin: the velocity a rocket gives its shooter this tick in place of vanilla's, or null to keep
     * vanilla's. Called on either side, only after ours(). Vanilla's push pulls the speed toward 1.7 blocks per tick,
     * so above it it brakes; this keeps the speed and only steers, pulling the direction half way to the look.
     */
    public static Vec3d push(LivingEntity shooter, Vec3d look, Vec3d velocity, Vec3d vanilla) {
        if (!on) return null;
        if (shooter.getWorld().isClient) lastPush = now;
        double speed = velocity.length();
        if (vanilla.length() >= speed) return null;
        Vec3d dir = velocity.add(look.multiply(speed).subtract(velocity).multiply(0.5));
        dir = dir.lengthSquared() < 1e-6 ? look : dir.normalize();
        return dir.multiply(speed);
    }
}
