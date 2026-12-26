package tw.yuyue.modularcircuit.play;

/**
 * Pure rules of the Elytra Cruise hover session (2.0): when the session ends, the velocity from the pressed inputs,
 * the server displacement limit and the move steps. No Minecraft classes, so it can be tested directly; Movement.ElytraCruise reads the
 * game and feeds it in.
 * Depends on: nothing. Used by: Movement.
 */
final class Hover {
    private Hover() {}

    /** What a session depends on; each flag is read from the local player when the tick is checked. */
    record State(boolean onGround, boolean inFluid, boolean climbing, boolean riding, boolean flying, boolean spectator,
            boolean elytra, boolean enabled, boolean dead) {
        /**
         * Whether the session is over: the player is down (ground, water, lava, a ladder), carried, flying by
         * abilities, spectating or dead, the elytra is gone or unusable, or the hover or the feature was switched off.
         */
        boolean ends() { return reason() != null; }

        /** Why the session is over, for the log; null while it goes on. */
        String reason() {
            if (onGround) return "on ground";
            if (inFluid) return "in water or lava";
            if (climbing) return "climbing";
            if (riding) return "riding";
            if (flying) return "flying abilities";
            if (spectator) return "spectator";
            if (dead) return "dead";
            if (!elytra) return "no usable elytra or stop durability";
            if (!enabled) return "hover off";
            return null;
        }
    }

    /**
     * Velocity of one tick: the pressed inputs normalised, times the speed. side and forward are LivingEntity.travel's
     * sideways and forward arguments (only their signs count, so sneaking or sprinting never change the speed); jump
     * and sneak move up and down; yaw is in degrees and the axes follow Entity.movementInputToVelocity. Zero with no input.
     */
    static double[] velocity(double side, double forward, boolean jump, boolean sneak, double yaw, double speed) {
        double rad = Math.toRadians(yaw), sin = Math.sin(rad), cos = Math.cos(rad);
        double s = Math.signum(side), f = Math.signum(forward);
        double x = s * cos - f * sin, y = (jump ? 1 : 0) - (sneak ? 1 : 0), z = f * cos + s * sin;
        double length = Math.sqrt(x * x + y * y + z * z);
        if (length == 0) return new double[] {0, 0, 0};
        return new double[] {x / length * speed, y / length * speed, z / length * speed};
    }

    /** Largest displacement per tick a vanilla server takes from a hovering player: 100 squared blocks per packet, with margin. */
    static final double HOVER_LIMIT = 9.5;
    /** Same for a gliding player: 300 squared blocks beyond the server's own velocity (about 17), with margin. */
    static final double GLIDE_LIMIT = 16;
    /** Longest single Entity.move of a hover: longer moves are split, so each collision sweep stays small. */
    static final double STEP = 16;

    /** Ticks between two re-deploys, so a server that refuses one is not asked every tick. */
    static final int REDEPLOY_GAP = 2;

    /**
     * Whether a hover session sends START_FALL_FLYING now: the session runs, the client sees no glide (the server's own move
     * touched ground, or a crash was reported), the client really is in the air and the last request is old enough. Never
     * while the glide runs: the server stops a glide whose start check fails (PlayerEntity.checkFallFlying). The caller
     * sends it at the end of the tick, after this tick's move packet.
     */
    static boolean redeploy(boolean session, boolean gliding, boolean onGround, int sinceLast) {
        return session && !gliding && !onGround && sinceLast >= REDEPLOY_GAP;
    }

    /** The per-tick displacement limit: none (infinite) when the user turned it off or the integrated server runs. */
    static double limit(boolean serverLimit, boolean remote, boolean gliding) {
        if (!serverLimit || !remote) return Double.POSITIVE_INFINITY;
        return gliding ? GLIDE_LIMIT : HOVER_LIMIT;
    }

    /** v scaled down to length max when it is longer, direction kept. */
    static double[] clamp(double[] v, double max) {
        double length = Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
        if (length <= max) return v;
        double k = max / length;
        return new double[] {v[0] * k, v[1] * k, v[2] * k};
    }

    /** How many moves a displacement of this length is split into, at most STEP each. */
    static int steps(double length) { return Math.max(1, (int) Math.ceil(length / STEP)); }
}
