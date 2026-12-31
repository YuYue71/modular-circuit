package tw.yuyue.origo.flight;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;

/**
 * Cockpit HUD of the Elytra experience, low in the middle above the hotbar so the center of the view stays clear:
 * a status pill (HYPERSONIC from Mach 3, SUPERSONIC from Mach 1, else the flight mode: fighter jet after a
 * firework, Mach mode after riptide), on the left the speed in km/h with Mach and blocks per second, a ring with
 * the firework boost (the speed as a multiple of vanilla firework speed, a bar with the speed hold: full while it
 * holds, draining while the drag comes back; BOOST while the speed climbs or a rocket pushes, HOLD while it holds,
 * LOAD while the load limit holds the boost back because the map ahead has not loaded, CRUISE during the hyperspeed
 * cruise, BRAKE while sneak brakes),
 * a ring with the artificial horizon and heading, and on the right the altitude with the vertical speed. A banner
 * flashes at each sonic boom with the whole Mach number reached, and a larger one at the hyperspace jump's flash
 * (HyperJump) with the Mach number it jumped at.
 *
 * How: drawn in Origo's HUD dispatch, so the master switch, F1 and the overlay hide key hide it with the rest. It
 * shows while the local player flies and for a moment after, while its speed fades.
 * Depends on: FlightState, FlightView, FireworkBoost, HyperJump, FlightTextures, FlightConfig. Render thread only.
 */
public final class FlightHud {
    public static void render(DrawContext context, float tickDelta) {
        FlightConfig cfg = FlightConfig.get();
        if (!cfg.enableFlightHud) {
            return;
        }
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.options.hudHidden) {
            return;
        }

        FlightState.PlayerFlightState state = FlightState.getState(client.player.getUuid());
        if (state == null || (!state.active && state.speedFactor < 0.04f)) {
            return;
        }

        FlightTextures.ensureInitialized();

        TextRenderer tr = client.textRenderer;
        int sw = client.getWindow().getScaledWidth();
        int sh = client.getWindow().getScaledHeight();

        float scale = (float) MathHelper.clamp(cfg.hudScale, 0.6, 1.5);
        float opacity = (float) MathHelper.clamp(cfg.hudOpacity, 0.25, 1.0);

        double speedBps = state.smoothedSpeedBps;
        double speedKmh = speedBps * 3.6;
        double mach = state.lastMach;
        float pitchDeg = -MathHelper.lerp(tickDelta, client.player.prevPitch, client.player.getPitch());
        float rollDeg = FlightView.getSmoothedBankRoll();
        int headingDeg = Math.floorMod(Math.round(MathHelper.wrapDegrees(client.player.getYaw()) + 180.0f), 360);

        boolean isMachMode = FlightView.getCurrentMode() == FlightView.FlightMode.MACH_INTERCEPTOR;

        // Futuristic palette: electric azure -> supersonic cyan -> hypersonic violet-cyan
        int accentRgb = (mach >= 3.0) ? 0xA78BFA : (mach >= 1.0 ? 0x38BDF8 : (isMachMode ? 0x60A5FA : 0x7DD3FC));
        int accentCol = withAlpha(accentRgb, opacity);
        int softAccent = withAlpha(accentRgb, opacity * 0.55f);
        int whiteCol = withAlpha(0xF8FAFC, opacity);
        int mutedCol = withAlpha(0xCBD5E1, opacity * 0.85f);

        MatrixStack m = context.getMatrices();
        m.push();
        // Anchor cleanly at bottom-center right above the hotbar (zero center-screen obstruction!)
        float baseX = sw * 0.5f;
        float baseY = sh - 66.0f * scale;
        m.translate(baseX, baseY, 0.0f);
        m.scale(scale, scale, 1.0f);

        // =========================================================================
        // 1. TOP STATUS PILL BADGE (SUPERSONIC / HYPERSONIC / MODE)
        // =========================================================================
        String badgeText;
        int badgeRgb;
        if (mach >= 3.0) {
            badgeText = "HYPERSONIC";
            badgeRgb = 0xA78BFA;
        } else if (mach >= 1.0) {
            badgeText = "SUPERSONIC";
            badgeRgb = 0x38BDF8;
        } else {
            badgeText = isMachMode ? "MACH MODE" : "FIGHTER JET";
            badgeRgb = isMachMode ? 0x60A5FA : 0x93C5FD;
        }
        int badgeW = tr.getWidth(badgeText) + 16;
        drawGlowingPill(context, -badgeW / 2, -34, badgeW, 13, withAlpha(0x0B1526, opacity * 0.65f), withAlpha(badgeRgb, opacity));
        context.drawCenteredTextWithShadow(tr, badgeText, 0, -31, whiteCol);

        // =========================================================================
        // 2. CENTER DUAL CIRCULAR GAUGES (Throttle/Speed % Ring + Mini Attitude Horizon Ring)
        // =========================================================================
        int ringSize = 36;
        int leftRingX = -ringSize - 4;
        int rightRingX = 4;
        int ringY = -14;

        // Left ring: the firework chain
        RenderSystem.enableBlend();
        RenderSystem.setShaderColor(
                ((accentRgb >> 16) & 0xFF) / 255.0f,
                ((accentRgb >> 8) & 0xFF) / 255.0f,
                (accentRgb & 0xFF) / 255.0f,
                opacity
        );
        context.drawTexture(FlightTextures.hudRing(), leftRingX, ringY, 0, 0, ringSize, ringSize, ringSize, ringSize);
        if (cfg.hudShowHorizon) {
            context.drawTexture(FlightTextures.hudRing(), rightRingX, ringY, 0, 0, ringSize, ringSize, ringSize, ringSize);
        }
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        // Firework boost: the speed as a multiple of vanilla firework speed inside the ring, the speed hold as a bar,
        // BRAKE while sneak brakes, CRUISE during the hyperspeed cruise, LOAD while the map ahead lags (the load limit),
        // BOOST while the speed climbs or a rocket pushes, HOLD while the speed holds, GLIDE otherwise.
        boolean boosting = FlightView.fireworkBoosting();
        double perTick = speedBps / 20.0;
        double mult = perTick / FireworkBoost.VANILLA;
        String thrMain = mult >= 0.05 ? String.format("x%.1f", mult) : "-";
        int thrColor = mult > 1.05 ? whiteCol : mutedCol;
        m.push();
        m.translate(leftRingX + ringSize * 0.5f, ringY + 7, 0.0f);
        m.scale(0.65f, 0.65f, 1.0f);
        context.drawCenteredTextWithShadow(tr, "FWK", 0, 0, accentCol);
        m.pop();
        context.drawCenteredTextWithShadow(tr, thrMain, leftRingX + ringSize / 2, ringY + 15, thrColor);
        int tBarX = leftRingX + 4;
        int tBarW = ringSize - 8;
        int tBarY = ringY + ringSize - 6;
        context.fill(tBarX, tBarY, tBarX + tBarW, tBarY + 2, withAlpha(0x1E293B, opacity));
        float hold = FireworkBoost.holdLevel();
        int fillW = Math.round(tBarW * hold);
        if (fillW > 0) {
            context.fill(tBarX, tBarY, tBarX + fillW, tBarY + 2, boosting ? withAlpha(0x38BDF8, opacity) : accentCol);
        }
        boolean braking = FireworkBoost.sneakBraking();
        boolean cruising = FireworkBoost.cruising();
        boolean loading = FireworkBoost.lagging();
        boolean holding = !boosting && hold >= 1.0f;
        String atLabel = braking ? "BRAKE" : cruising ? "CRUISE" : loading ? "LOAD" : boosting ? "BOOST"
                : holding ? "HOLD" : "GLIDE";
        int atColor = braking ? withAlpha(0xF87171, opacity) : cruising ? withAlpha(0x22D3EE, opacity)
                : loading ? withAlpha(0xFB923C, opacity) : boosting ? withAlpha(0x4ADE80, opacity)
                : holding ? withAlpha(0xFACC15, opacity) : withAlpha(0x94A3B8, opacity);
        context.drawCenteredTextWithShadow(tr, atLabel, leftRingX + ringSize / 2, ringY + ringSize + 2, atColor);

        // Right Circle: Compact Rotating Attitude / Artificial Horizon Indicator
        if (cfg.hudShowHorizon) {
            float hcx = rightRingX + ringSize * 0.5f;
            float hcy = ringY + ringSize * 0.5f;

            m.push();
            m.translate(hcx, hcy, 0.0f);
            m.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(-rollDeg));

            // Rotating horizon line inside the circular ring
            int pitchOff = MathHelper.clamp(Math.round(pitchDeg * 0.22f), -10, 10);
            context.fill(-13, pitchOff, -4, pitchOff + 1, whiteCol);
            context.fill(4, pitchOff, 13, pitchOff + 1, whiteCol);
            // Subtle upper/lower pitch ticks
            if (Math.abs(pitchOff - 5) <= 10) {
                context.fill(-6, pitchOff - 5, 6, pitchOff - 4, softAccent);
            }
            if (Math.abs(pitchOff + 5) <= 10) {
                context.fill(-6, pitchOff + 5, 6, pitchOff + 6, softAccent);
            }
            m.pop();

            // Fixed glowing center dot
            context.fill((int) hcx - 1, (int) hcy - 1, (int) hcx + 2, (int) hcy + 2, whiteCol);

            // Heading & Roll readout cleanly beneath the attitude ring
            String hdgRoll = String.format("HDG %03d", headingDeg);
            context.drawCenteredTextWithShadow(tr, hdgRoll, rightRingX + ringSize / 2, ringY + ringSize + 2, mutedCol);
        }

        // =========================================================================
        // 3. LEFT CLUSTER: BIG FRAMELESS SPEED READOUT (km/h, MACH, b/s)
        // =========================================================================
        int leftAnchorX = leftRingX - 10;
        if (cfg.hudShowKmh) {
            String kmhNum = String.format("%,.0f", speedKmh);
            String unit = " km/h";
            int unitW = tr.getWidth(unit);

            // Draw big crisp speed number (1.5x scale)
            m.push();
            float numW = tr.getWidth(kmhNum) * 1.45f;
            m.translate(leftAnchorX - unitW - numW, ringY + 4, 0.0f);
            m.scale(1.45f, 1.45f, 1.0f);
            context.drawTextWithShadow(tr, kmhNum, 0, 0, whiteCol);
            m.pop();

            context.drawTextWithShadow(tr, unit, leftAnchorX - unitW, ringY + 9, accentCol);
        }

        // Second line under big speed: Mach + b/s
        StringBuilder subSpeed = new StringBuilder();
        if (cfg.hudShowMach) {
            subSpeed.append(String.format("%.2f M", mach));
        }
        if (cfg.hudShowBps) {
            if (!subSpeed.isEmpty()) subSpeed.append("  ·  ");
            subSpeed.append(String.format("%.0f b/s", speedBps));
        }
        if (!subSpeed.isEmpty()) {
            String sStr = subSpeed.toString();
            int swText = tr.getWidth(sStr);
            context.drawTextWithShadow(tr, sStr, leftAnchorX - swText, ringY + 23,
                    mach >= 1.0 ? withAlpha(0x7DD3FC, opacity) : mutedCol);
        }

        // =========================================================================
        // 4. RIGHT CLUSTER: BIG FRAMELESS ALTITUDE & VERTICAL SPEED PILL
        // =========================================================================
        int rightAnchorX = (cfg.hudShowHorizon ? rightRingX + ringSize : leftRingX + ringSize) + 10;
        if (cfg.hudShowAltitude) {
            int altY = (int) Math.round(client.player.getY());
            String altLabel = "ALT ";
            String altNum = String.valueOf(altY);
            int lblW = tr.getWidth(altLabel);

            context.drawTextWithShadow(tr, altLabel, rightAnchorX, ringY + 9, accentCol);

            m.push();
            m.translate(rightAnchorX + lblW, ringY + 4, 0.0f);
            m.scale(1.45f, 1.45f, 1.0f);
            context.drawTextWithShadow(tr, altNum, 0, 0, whiteCol);
            m.pop();

            float numW = tr.getWidth(altNum) * 1.45f;
            context.drawTextWithShadow(tr, " M", (int) (rightAnchorX + lblW + numW), ringY + 9, mutedCol);

            // Sleek Vertical Speed Pill (like "^ 15 BLK/S" in ProjecT.MACH!)
            double vsBps = client.player.getVelocity().y * 20.0;
            String arrow = vsBps >= 0.5 ? "▲ " : (vsBps <= -0.5 ? "▼ " : "• ");
            String vsText = String.format("%s%.0f b/s", arrow, Math.abs(vsBps));
            int vsRgb = vsBps >= 0.5 ? 0x34D399 : (vsBps <= -0.5 ? 0xFB923C : 0x94A3B8);
            int vsW = tr.getWidth(vsText) + 10;
            drawGlowingPill(context, rightAnchorX, ringY + 22, vsW, 12,
                    withAlpha(0x0B1526, opacity * 0.60f), withAlpha(vsRgb, opacity * 0.85f));
            context.drawTextWithShadow(tr, vsText, rightAnchorX + 5, ringY + 24, withAlpha(vsRgb, opacity));
        }

        m.pop();

        // Sonic boom banner: a brief top-center flash at each boom, with the whole Mach number reached
        float secSinceBoom = FlightState.getLocalSecondsSinceBoom();
        if (secSinceBoom >= 0.0f && secSinceBoom < 0.85f) {
            float alpha = MathHelper.clamp(1.0f - secSinceBoom / 0.85f, 0.0f, 1.0f);
            int a = (int) (alpha * 255.0f);
            if (a > 8) {
                int bannerCol = (a << 24) | 0x7DD3FC;
                context.drawCenteredTextWithShadow(tr, "⚡ SONIC BOOM · MACH 1 ⚡",
                        sw / 2, sh / 5, bannerCol);
            }
        }

        // Hyperspace jump banner: in from the flash, held, then faded out over JUMP_BANNER_S, drawn larger and below
        // the sonic boom banner so both read when they meet.
        float sinceFlash = HyperJump.sinceFlash();
        if (sinceFlash >= 0.0f && sinceFlash < JUMP_BANNER_S) {
            float alpha = Math.min(1.0f, sinceFlash / 0.12f)
                    * MathHelper.clamp((JUMP_BANNER_S - sinceFlash) / 0.6f, 0.0f, 1.0f);
            int a = (int) (alpha * 255.0f);
            if (a > 8) {
                String text = "HYPERSPACE · MACH " + Math.round(FlightConfig.get().jumpMach);
                m.push();
                m.translate(sw / 2.0f, sh / 5.0f + 14.0f, 0.0f);
                m.scale(1.5f, 1.5f, 1.0f);
                context.drawCenteredTextWithShadow(tr, text, 0, 0, (a << 24) | 0xBFE6FF);
                m.pop();
            }
        }
    }

    /** Seconds the hyperspace jump banner shows from the jump's flash. */
    private static final float JUMP_BANNER_S = 1.6f;

    private static void drawGlowingPill(DrawContext context, int x, int y, int w, int h, int bg, int border) {
        // Chamfered pill shape (1px cut corners for sleek futuristic look)
        context.fill(x + 1, y, x + w - 1, y + h, bg);
        context.fill(x, y + 1, x + w, y + h - 1, bg);

        context.fill(x + 1, y, x + w - 1, y + 1, border);
        context.fill(x + 1, y + h - 1, x + w - 1, y + h, border);
        context.fill(x, y + 1, x + 1, y + h - 1, border);
        context.fill(x + w - 1, y + 1, x + w, y + h - 1, border);
    }

    private static int withAlpha(int rgb, float alpha) {
        int a = MathHelper.clamp(Math.round(alpha * 255.0f), 0, 255);
        return (a << 24) | (rgb & 0x00FFFFFF);
    }
}
