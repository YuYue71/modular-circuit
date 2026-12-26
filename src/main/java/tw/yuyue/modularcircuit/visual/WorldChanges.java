package tw.yuyue.modularcircuit.visual;

import net.minecraft.util.math.BlockPos;

/**
 * Recent client-side block and chunk changes (2.0 performance pass), so area scans re-run only when
 * something inside them changed instead of on a fixed timer.
 * Fed by WorldChangeMixin (ClientWorld.updateListeners) and the chunk load event, both on the client thread.
 * Bounded rings: when more changes happened than they hold, touched() answers true so a scan is never skipped wrongly.
 */
public final class WorldChanges {
    private static final int SIZE = 8192;
    private static final long[] BLOCKS = new long[SIZE], BLOCK_STAMPS = new long[SIZE];
    private static final long[] CHUNKS = new long[1024], CHUNK_STAMPS = new long[1024];
    private static long clock, blockCount, chunkCount;

    private WorldChanges() {}

    public static void block(BlockPos pos) {
        int i = (int) (blockCount++ % SIZE);
        BLOCKS[i] = pos.asLong();
        BLOCK_STAMPS[i] = ++clock;
    }

    public static void chunk(int x, int z) {
        int i = (int) (chunkCount++ % CHUNKS.length);
        CHUNKS[i] = (long) x << 32 | z & 0xFFFFFFFFL;
        CHUNK_STAMPS[i] = ++clock;
    }

    public static long now() { return clock; }

    public static void clear() { blockCount = chunkCount = 0; clock++; }

    /** Whether a block within the box around center, or a chunk overlapping it, changed after since. */
    public static boolean touched(long since, BlockPos center, int radius, int height) {
        if (clock <= since) return false;
        int minX = center.getX() - radius, maxX = center.getX() + radius, minZ = center.getZ() - radius, maxZ = center.getZ() + radius;
        int minY = center.getY() - height, maxY = center.getY() + height;
        long n = Math.min(blockCount, SIZE);
        for (long k = 0; k < n; k++) {
            int i = (int) ((blockCount - 1 - k) % SIZE);
            if (BLOCK_STAMPS[i] <= since) break;
            if (k == SIZE - 1) return true;
            long p = BLOCKS[i];
            int x = BlockPos.unpackLongX(p), y = BlockPos.unpackLongY(p), z = BlockPos.unpackLongZ(p);
            if (x >= minX && x <= maxX && z >= minZ && z <= maxZ && y >= minY && y <= maxY) return true;
        }
        long m = Math.min(chunkCount, CHUNKS.length);
        for (long k = 0; k < m; k++) {
            int i = (int) ((chunkCount - 1 - k) % CHUNKS.length);
            if (CHUNK_STAMPS[i] <= since) break;
            if (k == CHUNKS.length - 1) return true;
            int cx = (int) (CHUNKS[i] >> 32), cz = (int) CHUNKS[i];
            if (cx * 16 + 15 >= minX && cx * 16 <= maxX && cz * 16 + 15 >= minZ && cz * 16 <= maxZ) return true;
        }
        return false;
    }
}
