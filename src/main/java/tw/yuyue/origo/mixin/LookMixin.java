package tw.yuyue.origo.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.origo.flight.ElytraExperience;
import tw.yuyue.origo.play.Freecam;
import tw.yuyue.origo.play.Protection;

/**
 * The local player's mouse look, Entity.changeLookDirection: Freecam, the Elytra experience free look, the rotation
 * lock (Protection) and barrel roll steering may take the turn first; while the pitch lock holds, the turn keeps only
 * its left and right part. Mouse.onCursorPos turns the look too, when the window's events are polled at the end of a
 * frame, after the pitch lock wrote its angle, so that frame's write alone let the next ticks fly the mouse's pitch
 * (user report 2026-12-30: at millions of blocks a second a twitch moved the height by tens of thousands of blocks).
 * Depends on: Freecam, Protection, ElytraExperience.
 */
@Mixin(Entity.class)
abstract class LookMixin {
    @Inject(method = "changeLookDirection", at = @At("HEAD"), cancellable = true)
    private void origo$look(double dx, double dy, CallbackInfo ci) {
        // Freecam turns its own view first; the Elytra experience free look turns only the camera, so the rotation
        // lock does not stop it; the lock applies to the body's own look, and flight steering comes after it.
        if ((Object) this == MinecraftClient.getInstance().player && (Freecam.look(dx, dy) || ElytraExperience.freeLook(dx, dy)
                || Protection.blockLook(dx, dy) || ElytraExperience.steer(dx, dy))) ci.cancel();
    }

    /** The pitch part of the turn, the first float the method stores (cursorDeltaY * 0.15): none while locked. */
    @ModifyVariable(method = "changeLookDirection", at = @At("STORE"), ordinal = 0)
    private float origo$pitchLock(float pitchDelta) {
        return (Object) this == MinecraftClient.getInstance().player && ElytraExperience.pitchLocked() ? 0.0f : pitchDelta;
    }
}
