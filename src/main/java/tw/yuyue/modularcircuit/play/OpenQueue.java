package tw.yuyue.modularcircuit.play;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * FIFO of the container interacts the auto open has sent and not finished with (several can be in flight), and
 * the rules that pair the server's answers to them. Pure bookkeeping with no Minecraft classes, so the pairing
 * can be tested on recorded packet orders.
 *
 * What a vanilla server sends for one handled PlayerInteractBlockC2SPacket, in this order
 * (ServerPlayNetworkHandler.onPlayerInteractBlock, ServerPlayerEntity.openHandledScreen):
 *   [CloseScreen of the screen still open], OpenScreen, Inventory, BlockUpdate(clicked pos), BlockUpdate(pos + side).
 * A refused interact (blocked chest, locked by a plugin) sends only the two block updates. Packets of one player
 * arrive in the order the server sent them, so:
 *   - an OpenScreen belongs to the oldest slot whose block update has not arrived yet (awaiting());
 *   - the first block update at that slot's position ends it; a slot still without a screen then was refused;
 *   - the update at pos + side right after it is that slot's own and must not end the next slot (swallow).
 * Depends on: nothing. Client thread only.
 *
 * @param <T> what the caller attaches to a slot (kind of container, screen handler)
 */
final class OpenQueue<T> {
    enum Stage { SENT, OPEN, READ }

    /** No position: the key of no real block. */
    static final long NONE = Long.MIN_VALUE;

    static final class Slot<T> {
        final T item;
        /** Block position keys (BlockPos.asLong) of the click and of the block next to it on the clicked side. */
        final long pos, second;
        final long sentAt;
        int syncId = -1;
        Stage stage = Stage.SENT;
        /** The server's block update for this interact arrived: everything it sends for it is in. */
        boolean ended;

        private Slot(T item, long pos, long second, long sentAt) {
            this.item = item;
            this.pos = pos;
            this.second = second;
            this.sentAt = sentAt;
        }
    }

    private final List<Slot<T>> slots = new ArrayList<>();
    private long swallow = NONE;

    /** Queues an interact just sent at position key pos, clicked on the side next to block second. */
    Slot<T> add(T item, long pos, long second, long now) {
        var slot = new Slot<>(item, pos, second, now);
        slots.add(slot);
        return slot;
    }

    boolean isEmpty() { return slots.isEmpty(); }
    List<Slot<T>> all() { return slots; }

    /** The newest slot, or null. */
    Slot<T> last() { return slots.isEmpty() ? null : slots.get(slots.size() - 1); }

    /** The oldest slot whose block update has not arrived: the owner of the next OpenScreen. */
    Slot<T> awaiting() {
        for (var s : slots) if (!s.ended) return s;
        return null;
    }

    /**
     * An OpenScreen with the given sync id arrived. Binds it to awaiting() when that slot has no screen yet and its
     * item passes fits; otherwise returns null and the screen is not ours (it belongs to the player).
     */
    Slot<T> open(int syncId, Predicate<T> fits) {
        var head = awaiting();
        if (head == null || head.stage != Stage.SENT || !fits.test(head.item)) return null;
        head.syncId = syncId;
        head.stage = Stage.OPEN;
        return head;
    }

    /** The slot holding a bound screen with this sync id, or null. */
    Slot<T> byId(int syncId) {
        for (var s : slots) if (s.syncId == syncId && s.stage != Stage.SENT) return s;
        return null;
    }

    /**
     * A block update at pos arrived. Returns the slot it ends, or null when it is not one's own: another change, or
     * the second update of the interact before. A returned slot still at Stage.SENT was refused by the server.
     */
    Slot<T> ended(long pos) {
        boolean own = swallow != NONE && swallow == pos;
        swallow = NONE;
        if (own) return null;
        var head = awaiting();
        if (head == null || head.pos != pos) return null;
        head.ended = true;
        swallow = head.second;
        return head;
    }

    void remove(Slot<T> slot) { slots.remove(slot); }

    /** Screens still being filled or waited for: sent and not read yet. */
    int unread() {
        int n = 0;
        for (var s : slots) if (s.stage != Stage.READ) n++;
        return n;
    }

    /** Whether a slot of the queue targets this position. */
    boolean has(long pos) {
        for (var s : slots) if (s.pos == pos) return true;
        return false;
    }

    void clear() {
        slots.clear();
        swallow = NONE;
    }
}
