package tw.yuyue.origo.play;

import net.minecraft.block.Blocks;
import net.minecraft.block.NoteBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Direction;
import tw.yuyue.origo.api.FeatureRegistrar;
import tw.yuyue.origo.api.ToggleFeature;
import tw.yuyue.origo.mixin.ClientAccessor;

/**
 * Keep note block pitch (Vanilla fixes tab). A right click on a note block works it, sounds and triggers an
 * observer, but leaves its pitch where it was (user decision). The one use becomes 25 uses sent in the same tick:
 * the note steps through all 25 pitches and back. The server sees every step, so an observer watching the block
 * pulses once (it schedules a tick only while none is queued), and the 25 identical block events of that tick merge
 * into one sound of the original note (ServerWorld queues block events in a set); the client only gets the end state.
 * Risks: packets that reach the server across two ticks pulse the observer twice and sound two notes, though the
 * pitch still ends where it was; a server plugin that limits packets per tick may drop some and leave the pitch moved.
 * Leaves vanilla alone for: sneaking with an item (the item is used), a NOTEBLOCK_TOP_INSTRUMENTS item on the top face
 * (it places the head), spectator mode, and a use the interaction guard refuses (nothing is sent at all).
 * Only the player's own use key is taken: Notebot and other features calling interactBlock themselves stay single.
 * Depends on: UseMixin (doItemUse head), ClientAccessor (the held-use repeat delay), vanilla NoteBlock.NOTE.
 */
public final class NotePitch implements ToggleFeature {
    private static NotePitch live;
    private boolean waitForRelease;

    /** One cycle per press. A held use key would otherwise send another batch every four ticks. */
    @Override public void tick() {
        if (!MinecraftClient.getInstance().options.useKey.isPressed()) waitForRelease = false;
    }

    public static void register(FeatureRegistrar registrar) { registrar.register(new NotePitch()); }

    public String id() { return "note_keep_pitch"; }
    public String category() { return "fixes"; }
    public boolean requiresWorld() { return true; }
    public void onEnable() { waitForRelease = false; live = this; }
    public void onDisable() { if (live == this) live = null; }

    /**
     * From doItemUse's head: true when this feature took the use, so vanilla's own use is skipped. Takes only a use
     * that vanilla would spend on the note block itself with the main hand; anything else returns false untouched.
     */
    public static boolean interceptUse() {
        if (live == null) return false;
        var client = MinecraftClient.getInstance();
        var player = client.player;
        var manager = client.interactionManager;
        if (player == null || manager == null || client.world == null || player.isSpectator()) return false;
        if (!(client.crosshairTarget instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) return false;
        if (!client.world.getBlockState(hit.getBlockPos()).isOf(Blocks.NOTE_BLOCK)) return false;
        var stack = player.getMainHandStack();
        // Vanilla's own checks before NoteBlock.onUse: sneaking with anything in hand skips the block, and a mob head
        // on the top face is placed instead of playing.
        if (player.shouldCancelInteraction() && (!stack.isEmpty() || !player.getOffHandStack().isEmpty())) return false;
        if (stack.isIn(ItemTags.NOTEBLOCK_TOP_INSTRUMENTS) && hit.getSide() == Direction.UP) return false;
        // What doItemUse sets first: the delay before a held use key repeats.
        ((ClientAccessor) client).origo$setUseCooldown(4);
        if (live.waitForRelease) return true;
        live.waitForRelease = client.options.useKey.isPressed();
        ActionResult first = manager.interactBlock(player, Hand.MAIN_HAND, hit);
        // Refused (the interaction guard, the world border): nothing was sent, and vanilla would stop here too. A pass
        // is not expected after the checks above; it would skip vanilla's item use this once.
        if (!first.isAccepted()) return true;
        int steps = NoteBlock.NOTE.getValues().size();
        for (int i = 1; i < steps; i++) {
            // Local acceptance is not a server acknowledgement. Never compensate by blindly resending.
            if (!client.world.getBlockState(hit.getBlockPos()).isOf(Blocks.NOTE_BLOCK)
                    || !manager.interactBlock(player, Hand.MAIN_HAND, hit).isAccepted()) {
                player.sendMessage(Text.translatable("mc.feature.note_keep_pitch.interrupted"), true);
                break;
            }
        }
        if (first.shouldSwingHand()) player.swingHand(Hand.MAIN_HAND);
        return true;
    }
}
