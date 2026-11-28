package com.hibiscus.seasonblend;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.util.InputUtil;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;
import org.joml.Quaternionf;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Drives the season-change cutscene.
 *
 * <p>The shot is split in two around the season colour change so that neither side
 * shows the (necessarily discrete) re-mesh that flips the baked block colours:
 *
 * <ol>
 *   <li>fade to black from the player view, then fade in on a detached camera while
 *       the world still shows the outgoing season;</li>
 *   <li>first half of the camera move over the old season;</li>
 *   <li>a season-tinted wash covers the screen while the colours are swapped
 *       (resolver released to the new season + a full re-mesh, hidden);</li>
 *   <li>second half of the camera move over the new season;</li>
 *   <li>fade out and restore the player view.</li>
 * </ol>
 *
 * <p>No {@code Screen} is opened (that would pause singleplayer); fades, bars and the
 * wash are drawn over the HUD instead.
 */
public final class CinematicDirector {

    private static final Logger LOGGER = SeasonBlendClient.LOGGER;

    private enum Phase { IDLE, FADE_OUT, FADE_IN, PART1, SWAP, PART2, FADE_OUT2, RESTORE }

    /** Wash colour per season: spring, summer, autumn, winter. */
    private static final int[] SEASON_THEME = { 0x7DD66B, 0x3FAE49, 0xFF8A33, 0xA8C6F0 };

    /** Title text per season. */
    private static final String[] SEASON_NAMES = { "春季", "夏季", "秋季", "冬季" };

    /** Falling-petal / leaf / snow sprite per season. */
    private static final Identifier[] SEASON_TEXTURE = {
            Identifier.of("seasonblend", "textures/wash/spring.png"),
            Identifier.of("seasonblend", "textures/wash/summer.png"),
            Identifier.of("seasonblend", "textures/wash/autumn.png"),
            Identifier.of("seasonblend", "textures/wash/winter.png"),
    };

    private static final List<WashParticle> particles = new ArrayList<>();
    private static int particlesW = -1;
    private static int particlesH = -1;

    private static Phase phase = Phase.IDLE;
    private static long phaseStartMs;
    /** Start of the visible camera timeline (fade-in + part1 + swap + part2). */
    private static long timelineStartMs;

    private static Vec3d baseEye = Vec3d.ZERO;
    private static float baseYaw;
    private static int targetSeasonOrdinal;
    private static ClientWorld startWorld;

    private static boolean cameraOwned;
    private static boolean inputLocked;
    private static boolean previousHudHidden;
    private static boolean swapDone;

    private static boolean cameraAppliedLogged;
    private static boolean cameraTailLogged;
    private static long lastProgressLogMs;

    private CinematicDirector() {
    }

    // ------------------------------------------------------------------ queries

    public static boolean isActive() {
        return phase != Phase.IDLE;
    }

    public static boolean isCameraOwned() {
        return cameraOwned;
    }

    public static boolean isInputLocked() {
        return inputLocked;
    }

    /** True while the world still shows the outgoing season and must not be re-meshed. */
    public static boolean isHoldingOldColors() {
        return phase == Phase.FADE_OUT || phase == Phase.FADE_IN || phase == Phase.PART1
                || (phase == Phase.SWAP && !swapDone);
    }

    /**
     * Called once per shot right after the pose was written, to prove the takeover
     * actually reached the camera (and to show if something moved it again).
     */
    public static void onCameraApplied(Vec3d actual, Vec3d desired, float yaw, float pitch) {
        if (!SeasonBlendConfig.cinematicDebug || cameraAppliedLogged) {
            return;
        }
        cameraAppliedLogged = true;
        double dx = actual.x - desired.x;
        double dy = actual.y - desired.y;
        double dz = actual.z - desired.z;
        LOGGER.info("[SeasonBlend] cinematic camera desired={} actual={} delta=({}, {}, {}) yaw={} pitch={}",
                desired, actual, dx, dy, dz, yaw, pitch);
    }

    /** Logs the camera position once, at the end of the world render, per shot. */
    public static void onCameraTail(Vec3d tailPos) {
        if (!SeasonBlendConfig.cinematicDebug || cameraTailLogged) {
            return;
        }
        cameraTailLogged = true;
        LOGGER.info("[SeasonBlend] cinematic camera at end of frame={}", tailPos);
    }

    /** Periodic progress trace (about once a second) so the motion can be verified. */
    public static void maybeLogProgress(Vec3d pos, float pitch) {
        if (!SeasonBlendConfig.cinematicDebug) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastProgressLogMs < 1000L) {
            return;
        }
        lastProgressLogMs = now;
        LOGGER.info("[SeasonBlend] shot pos={} pitch={} progress={}",
                pos, pitch, timelineProgress());
    }

    // ------------------------------------------------------------------ control

    /** Starts the cutscene for a change into {@code targetOrdinal}. */
    public static void start(MinecraftClient client, int targetOrdinal) {
        if (phase != Phase.IDLE || client.player == null || client.world == null) {
            LOGGER.info("[SeasonBlend] cinematic start ignored (active={} player={} world={})",
                    phase, client.player != null, client.world != null);
            return;
        }
        baseEye = client.player.getEyePos();
        baseYaw = client.player.getYaw();
        targetSeasonOrdinal = targetOrdinal;
        startWorld = client.world;

        phase = Phase.FADE_OUT;
        phaseStartMs = System.currentTimeMillis();
        timelineStartMs = 0L;
        cameraOwned = false;
        inputLocked = true;
        swapDone = false;
        cameraAppliedLogged = false;
        cameraTailLogged = false;
        lastProgressLogMs = 0L;
        previousHudHidden = client.options.hudHidden;
        client.options.hudHidden = true;
        setInvulnerable(client, true);

        LOGGER.info("[SeasonBlend] cinematic start eye={} yaw={} target={}", baseEye, baseYaw, targetOrdinal);
    }

    public static void tick(MinecraftClient client) {
        if (phase == Phase.IDLE) {
            return;
        }
        String invalid = invalidReason(client);
        if (invalid != null) {
            abort(client, invalid);
            return;
        }
        if (isSkipPressed(client)) {
            abort(client, "skipped by player (escape)");
            return;
        }

        long now = System.currentTimeMillis();
        long elapsed = now - phaseStartMs;
        switch (phase) {
            case FADE_OUT -> {
                if (elapsed >= SeasonBlendConfig.cinematicFadeOutMs) {
                    phase = Phase.FADE_IN;
                    phaseStartMs = now;
                    timelineStartMs = now;
                    cameraOwned = true;
                    LOGGER.info("[SeasonBlend] cinematic fade-in (camera attached, old season)");
                }
            }
            case FADE_IN -> {
                if (elapsed >= SeasonBlendConfig.cinematicFadeInMs) {
                    phase = Phase.PART1;
                    phaseStartMs = now;
                }
            }
            case PART1 -> {
                // Old-season segment lasts until the configured swap delay after the
                // camera attached (timelineStartMs), then the cover + swap begins.
                if (System.currentTimeMillis() - timelineStartMs >= SeasonBlendConfig.cinematicSwapDelayMs) {
                    phase = Phase.SWAP;
                    phaseStartMs = now;
                    swapDone = false;
                    LOGGER.info("[SeasonBlend] cinematic swap cover (colour change)");
                }
            }
            case SWAP -> {
                if (!swapDone && elapsed >= SeasonBlendConfig.cinematicSwapMs * 0.5f) {
                    swapDone = true;
                    doSwap(client);
                }
                if (elapsed >= SeasonBlendConfig.cinematicSwapMs) {
                    phase = Phase.PART2;
                    phaseStartMs = now;
                }
            }
            case PART2 -> {
                if (elapsed >= SeasonBlendConfig.cinematicPartMs) {
                    phase = Phase.FADE_OUT2;
                    phaseStartMs = now;
                }
            }
            case FADE_OUT2 -> {
                if (elapsed >= SeasonBlendConfig.cinematicFadeOutMs) {
                    phase = Phase.RESTORE;
                    phaseStartMs = now;
                    cameraOwned = false;
                    LOGGER.info("[SeasonBlend] cinematic restore");
                }
            }
            case RESTORE -> {
                if (elapsed >= SeasonBlendConfig.cinematicRestoreMs) {
                    finish(client);
                }
            }
            default -> {
            }
        }
    }

    /** Flips the world to the new season's colours while the wash covers the screen. */
    private static void doSwap(MinecraftClient client) {
        SeasonColorBridge.unfreeze();
        SeasonBlendReload.refreshAll(client.worldRenderer);
        SeasonBlendReload.refreshVoxy(client.worldRenderer);
        LOGGER.info("[SeasonBlend] season colour swap -> new season");
    }

    private static String invalidReason(MinecraftClient client) {
        if (client.player == null) {
            return "player is null";
        }
        if (client.world == null) {
            return "world is null";
        }
        if (client.world != startWorld) {
            return "world changed (dimension)";
        }
        if (client.player.isRemoved()) {
            return "player removed";
        }
        return null;
    }

    /** Aborts from an unexpected situation. */
    public static void abort(MinecraftClient client, String reason) {
        if (phase == Phase.IDLE) {
            return;
        }
        LOGGER.info("[SeasonBlend] cinematic aborted: {}", reason);
        restore(client);
    }

    private static void finish(MinecraftClient client) {
        LOGGER.info("[SeasonBlend] cinematic finished");
        restore(client);
    }

    private static void restore(MinecraftClient client) {
        phase = Phase.IDLE;
        cameraOwned = false;
        inputLocked = false;
        timelineStartMs = 0L;
        startWorld = null;
        swapDone = false;
        if (client.options != null) {
            client.options.hudHidden = previousHudHidden;
        }
        setInvulnerable(client, false);
        // If the shot was cut short before the swap, release the colour hold so the
        // world does not stay stuck on the old season.
        if (SeasonColorBridge.isFrozen()) {
            SeasonColorBridge.unfreeze();
            SeasonBlendReload.refreshAll(client.worldRenderer);
        }
    }

    private static void setInvulnerable(MinecraftClient client, boolean on) {
        ClientPlayerEntity player = client.player;
        if (player == null) {
            return;
        }
        player.setInvulnerable(on);
        if (on && SeasonBlendConfig.cinematicInvulnerable) {
            try {
                player.networkHandler.sendCommand("effect give @s minecraft:resistance 12 4 true");
            } catch (Throwable t) {
                LOGGER.warn("[SeasonBlend] could not grant invulnerability", t);
            }
        }
    }

    // ------------------------------------------------------------------ camera

    /** Eased 0..1 progress across the visible shot (fade-in + part1 + swap + part2). */
    private static float timelineProgress() {
        if (phase == Phase.FADE_OUT || timelineStartMs == 0L) {
            return 0.0f;
        }
        long total = SeasonBlendConfig.cinematicFadeInMs
                + SeasonBlendConfig.cinematicSwapDelayMs
                + SeasonBlendConfig.cinematicSwapMs
                + SeasonBlendConfig.cinematicPartMs;
        if (total <= 0L) {
            return 1.0f;
        }
        float t = (System.currentTimeMillis() - timelineStartMs) / (float) total;
        t = Math.max(0.0f, Math.min(1.0f, t));
        return t * t * (3.0f - 2.0f * t);
    }

    public static Vec3d cameraPos() {
        double p = timelineProgress();
        double yawRad = Math.toRadians(baseYaw);
        double forwardX = -Math.sin(yawRad);
        double forwardZ = Math.cos(yawRad);
        double backX = -forwardX;
        double backZ = -forwardZ;
        double rightX = Math.cos(yawRad);
        double rightZ = Math.sin(yawRad);

        double dolly = SeasonBlendConfig.cinematicDolly * p;
        double x = baseEye.x + backX * SeasonBlendConfig.cinematicCamBack
                + rightX * SeasonBlendConfig.cinematicCamSide + forwardX * dolly;
        double y = baseEye.y + SeasonBlendConfig.cinematicCamUp;
        double z = baseEye.z + backZ * SeasonBlendConfig.cinematicCamBack
                + rightZ * SeasonBlendConfig.cinematicCamSide + forwardZ * dolly;
        return new Vec3d(x, y, z);
    }

    public static float cameraYaw() {
        return baseYaw;
    }

    public static float cameraPitch() {
        float p = timelineProgress();
        double pitch = SeasonBlendConfig.cinematicPitchStart
                + (SeasonBlendConfig.cinematicPitchEnd - SeasonBlendConfig.cinematicPitchStart) * p;
        return (float) pitch;
    }

    // ----------------------------------------------------------------- overlay

    /** Drawn from a TAIL injection on {@code InGameHud.render}; runs every frame. */
    public static void renderOverlay(DrawContext context) {
        if (phase == Phase.IDLE) {
            return;
        }
        MinecraftClient client = MinecraftClient.getInstance();
        int width = client.getWindow().getScaledWidth();
        int height = client.getWindow().getScaledHeight();

        float fade = fadeAlpha();
        if (fade > 0.001f) {
            int argb = ((int) (fade * 255.0f) & 0xFF) << 24;
            context.fill(0, 0, width, height, argb);
        }

        float wash = swapWashAlpha();
        if (wash > 0.001f) {
            context.fill(0, 0, width, height, washArgb((float) (wash * SeasonBlendConfig.cinematicWashAlpha)));
        }
        renderWashParticles(context, width, height);
        // drawTexture() batches until DrawContext.draw(), while fill() draws immediately;
        // flush the particles now so the letterbox bars below render on top of them.
        context.draw();

        float bars = barProgress();
        if (bars > 0.001f) {
            int bar = (int) (height * (SeasonBlendConfig.cinematicLetterboxPercent / 100.0) * bars);
            if (bar > 0) {
                context.fill(0, 0, width, bar, 0xFF000000);
                context.fill(0, height - bar, width, height, 0xFF000000);
            }
        }

        renderSeasonTitle(context, width, height);
    }

    /** Season name, centred slightly above the middle, faded in/out around the swap. */
    private static void renderSeasonTitle(DrawContext context, int width, int height) {
        float alpha = titleAlpha();
        int opacity = (int) (alpha * 255.0f);
        if (opacity <= 8) {
            return;
        }
        String title = SEASON_NAMES[Math.floorMod(targetSeasonOrdinal, 12) / 3];
        int color = (opacity << 24) & 0xFF000000 | 0xFFFFFF;
        var textRenderer = MinecraftClient.getInstance().textRenderer;
        context.getMatrices().push();
        context.getMatrices().translate(width / 2.0f, height / 2.0f - 40.0f, 0.0f);
        context.getMatrices().scale(5.0f, 5.0f, 1.0f);
        // Explicit blend (as Traveler's Titles does) so the alpha is honoured; without
        // it the text renders opaque and flashes at full for one frame at each fade end.
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        context.drawText(textRenderer, title, -textRenderer.getWidth(title) / 2, 0, color, true);
        RenderSystem.disableBlend();
        context.getMatrices().pop();
    }

    /**
     * Title alpha: fades in while the wash is still up (first 60% of SWAP), stays
     * through the start of PART2, then eases out over the first 40% of PART2.
     */
    private static float titleAlpha() {
        return switch (phase) {
            case SWAP -> Math.min(1.0f, phaseElapsed01(SeasonBlendConfig.cinematicSwapMs) / 0.6f);
            case PART2 -> Math.max(0.0f, 1.0f - phaseElapsed01(SeasonBlendConfig.cinematicPartMs) / 0.4f);
            default -> 0.0f;
        };
    }

    private static int washArgb(float alpha) {
        int rgb = SEASON_THEME[Math.floorMod(targetSeasonOrdinal, 12) / 3];
        int a = (int) (alpha * 255.0f) & 0xFF;
        return (a << 24) | (rgb & 0xFFFFFF);
    }

    /** Triangular wash: in over 40%, hold 20%, out over 40%. */
    private static float swapWashAlpha() {
        if (phase != Phase.SWAP) {
            return 0.0f;
        }
        long elapsed = System.currentTimeMillis() - phaseStartMs;
        float p = SeasonBlendConfig.cinematicSwapMs <= 0L
                ? 1.0f
                : elapsed / (float) SeasonBlendConfig.cinematicSwapMs;
        if (p < 0.3f) {
            return p / 0.3f;
        }
        if (p < 0.7f) {
            return 1.0f;
        }
        return Math.max(0.0f, (1.0f - p) / 0.3f);
    }

    /** Draws the falling petals / leaves / snow over the wash, screen-space. */
    private static void renderWashParticles(DrawContext context, int width, int height) {
        if (phase != Phase.SWAP || SeasonBlendConfig.cinematicWashParticles <= 0) {
            return;
        }
        float env = swapWashAlpha();
        if (env <= 0.001f) {
            return;
        }

        int season = Math.floorMod(targetSeasonOrdinal, 12) / 3;
        float[] tint = particleTint(season);
        float t = (System.currentTimeMillis() - phaseStartMs) / 1000.0f;
        ensureParticles(width, height);

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        for (WashParticle p : particles) {
            float x = p.baseX * width + p.swayAmp * (float) Math.sin(p.swayFreq * t + p.swayPhase);
            float y = (p.baseY * height + p.fallSpeed * t * height) % (height + 40.0f) - 20.0f;
            float alpha = env * p.alphaScale;
            float angle = p.spin * t + p.spinPhase;
            int size = p.size;

            context.getMatrices().push();
            context.getMatrices().translate(x, y, 0.0);
            if (angle != 0.0f) {
                context.getMatrices().multiply(new Quaternionf().rotationZ(angle));
            }
            context.setShaderColor(tint[0], tint[1], tint[2], alpha);
            Identifier texture = SEASON_TEXTURE[season];
            context.drawTexture(texture, -size / 2, -size / 2, size, size, 0, 0, 32, 32, 32, 32);
            context.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            context.getMatrices().pop();
        }
    }

    /**
     * Particle tint per season. Particular's leaf sprites are white silhouettes that
     * are coloured at render time; cherry petals are already pink and snow is white.
     */
    private static float[] particleTint(int season) {
        return switch (season) {
            case 1 -> new float[]{0.42f, 0.72f, 0.38f};  // oak -> green
            case 2 -> new float[]{1.0f, 0.52f, 0.20f};   // maple -> orange
            default -> new float[]{1.0f, 1.0f, 1.0f};    // cherry / snow -> as-is
        };
    }

    /** Builds the deterministic particle set once per screen size. */
    private static void ensureParticles(int width, int height) {
        if (particlesW == width && particlesH == height && !particles.isEmpty()) {
            return;
        }
        particles.clear();
        Random random = new Random(0x5EAB1EADL);
        for (int i = 0; i < SeasonBlendConfig.cinematicWashParticles; i++) {
            particles.add(new WashParticle(random));
        }
        particlesW = width;
        particlesH = height;
    }

    private static final class WashParticle {
        final float baseX;
        final float baseY;
        final float fallSpeed;   // of screen height per second
        final float swayAmp;     // pixels
        final float swayFreq;    // rad/s
        final float swayPhase;
        final float spin;        // rad/s
        final float spinPhase;
        final float alphaScale;
        final int size;

        WashParticle(Random r) {
            baseX = r.nextFloat();
            baseY = r.nextFloat();
            fallSpeed = 0.18f + r.nextFloat() * 0.35f;
            swayAmp = 8.0f + r.nextFloat() * 18.0f;
            swayFreq = 0.6f + r.nextFloat() * 1.2f;
            swayPhase = (float) (r.nextFloat() * Math.PI * 2.0);
            spin = r.nextFloat() * 6.0f - 3.0f;
            spinPhase = (float) (r.nextFloat() * Math.PI * 2.0);
            alphaScale = 0.5f + r.nextFloat() * 0.5f;
            size = 10 + r.nextInt(13);
        }
    }

    private static float phaseElapsed01(long durationMs) {
        if (durationMs <= 0L) {
            return 1.0f;
        }
        return Math.min(1.0f, (System.currentTimeMillis() - phaseStartMs) / (float) durationMs);
    }

    private static float fadeAlpha() {
        return switch (phase) {
            case FADE_OUT -> phaseElapsed01(SeasonBlendConfig.cinematicFadeOutMs);
            case FADE_IN -> 1.0f - phaseElapsed01(SeasonBlendConfig.cinematicFadeInMs);
            case FADE_OUT2 -> phaseElapsed01(SeasonBlendConfig.cinematicFadeOutMs);
            case RESTORE -> 1.0f - phaseElapsed01(SeasonBlendConfig.cinematicRestoreMs);
            default -> 0.0f;
        };
    }

    private static float barProgress() {
        return switch (phase) {
            case FADE_IN -> phaseElapsed01(SeasonBlendConfig.cinematicFadeInMs);
            case PART1, SWAP, PART2, FADE_OUT2 -> 1.0f;
            case RESTORE -> 1.0f - phaseElapsed01(SeasonBlendConfig.cinematicRestoreMs);
            default -> 0.0f;
        };
    }

    /** Escape ends the shot immediately instead of leaving the player stuck in it. */
    private static boolean isSkipPressed(MinecraftClient client) {
        try {
            long handle = client.getWindow().getHandle();
            return InputUtil.isKeyPressed(handle, GLFW.GLFW_KEY_ESCAPE);
        } catch (Throwable t) {
            return false;
        }
    }
}
