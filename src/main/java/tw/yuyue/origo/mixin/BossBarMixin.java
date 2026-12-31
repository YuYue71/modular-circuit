package tw.yuyue.origo.mixin;

import java.util.Map;
import java.util.UUID;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.BossBarHud;
import net.minecraft.client.gui.hud.ClientBossBar;
import net.minecraft.entity.boss.BossBar;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tw.yuyue.origo.flight.FlightHud;
import tw.yuyue.origo.visual.ScreenFilters;

/** Boss bars: stacks them for ScreenFilters, and tells the flight HUD how many there are so it keeps clear. */
@Mixin(BossBarHud.class)
abstract class BossBarMixin {
    @Shadow @Final Map<UUID, ClientBossBar> bossBars;
    @Shadow private void renderBossBar(DrawContext ctx, int x, int y, BossBar bar) {}

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void origo$stack(DrawContext ctx, CallbackInfo ci) {
        FlightHud.bossBars(bossBars.size());
        if (ScreenFilters.drawBosses(ctx, bossBars.values(), this::renderBossBar)) ci.cancel();
    }
}
