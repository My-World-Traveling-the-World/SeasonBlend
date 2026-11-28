package com.hibiscus.seasonblend;

import net.minecraft.client.MinecraftClient;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Simple properties config; same pattern as the other client mods in this pack. */
public final class SeasonBlendConfig {

    /** Master switch for the colour blend. */
    public static boolean enabled = true;
    /** Length of one season colour transition in milliseconds. */
    public static long blendDurationMs = 8000L;
    /** Milliseconds between two ring refreshes during a transition. */
    public static long remeshIntervalMs = 250L;
    /** How many chunk rings are refreshed per step (1 = one ring). */
    public static int ringsPerStep = 1;
    /** Time of day (ticks, 0..23999) at which a season change should land; 0 = 06:00. */
    public static long seasonChangeTimeOfDay = 2000L;

    // --- cutscene (only on major season changes) ---

    public static boolean cinematicEnabled = true;
    public static long cinematicFadeOutMs = 700L;
    public static long cinematicFadeInMs = 700L;
    /** Length of each visible camera segment (old season, new season). */
    public static long cinematicPartMs = 3200L;
    /** Delay from the camera attaching until the season swap (cover) starts. */
    public static long cinematicSwapDelayMs = 3000L;
    /** Length of the wash that hides the colour swap. */
    public static long cinematicSwapMs = 2250L;
    public static long cinematicRestoreMs = 700L;
    /** Letterbox bar height as a percentage of the screen height. */
    public static double cinematicLetterboxPercent = 8.0;
    /** Camera offset from the player's eye: back along yaw, up, and to the right. */
    public static double cinematicCamBack = 5.0;
    public static double cinematicCamUp = 4.5;
    public static double cinematicCamSide = 0.0;
    /** Degrees. Start looking down at the player, end looking at the horizon. */
    public static double cinematicPitchStart = 32.0;
    public static double cinematicPitchEnd = 32.0;
    /** Forward dolly distance in blocks over the shot. */
    public static double cinematicDolly = 0.0;
    /** Try to grant damage immunity for the duration of the shot. */
    public static boolean cinematicInvulnerable = true;
    /** Verbose per-second shot trace (diagnostics only). */
    public static boolean cinematicDebug = false;
    /** Peak opacity of the season-tinted wash (kept low so the scene shows through). */
    public static double cinematicWashAlpha = 0.30;
    /** Number of falling petals / leaves / snow particles during the swap. */
    public static int cinematicWashParticles = 40;

    private static Path configFile;

    private SeasonBlendConfig() {
    }

    public static void load() {
        try {
            configFile = MinecraftClient.getInstance().runDirectory.toPath()
                    .resolve("config").resolve("seasonblend.properties");
        } catch (Throwable t) {
            // Client not ready yet - fall back to the working directory.
            configFile = Path.of("config", "seasonblend.properties");
        }

        Properties props = new Properties();
        if (Files.exists(configFile)) {
            try (InputStream in = Files.newInputStream(configFile)) {
                props.load(in);
            } catch (IOException e) {
                SeasonBlendClient.LOGGER.warn("[SeasonBlend] failed to read config", e);
            }
        }

        enabled = Boolean.parseBoolean(props.getProperty("enabled", "true"));
        blendDurationMs = clampLong(props.getProperty("blendDurationMs"), 8000L, 500L, 120_000L);
        remeshIntervalMs = clampLong(props.getProperty("remeshIntervalMs"), 250L, 20L, 5_000L);
        ringsPerStep = (int) clampLong(props.getProperty("ringsPerStep"), 1L, 1L, 8L);
        seasonChangeTimeOfDay = clampLong(props.getProperty("seasonChangeTimeOfDay"), 2000L, 0L, 23_999L);

        cinematicEnabled = Boolean.parseBoolean(props.getProperty("cinematicEnabled", "true"));
        cinematicFadeOutMs = clampLong(props.getProperty("cinematicFadeOutMs"), 700L, 100L, 5_000L);
        cinematicFadeInMs = clampLong(props.getProperty("cinematicFadeInMs"), 700L, 100L, 5_000L);
        cinematicPartMs = clampLong(props.getProperty("cinematicPartMs"), 3200L, 500L, 60_000L);
        cinematicSwapDelayMs = clampLong(props.getProperty("cinematicSwapDelayMs"), 3000L, 500L, 60_000L);
        cinematicSwapMs = clampLong(props.getProperty("cinematicSwapMs"), 2250L, 300L, 30_000L);
        cinematicRestoreMs = clampLong(props.getProperty("cinematicRestoreMs"), 700L, 100L, 5_000L);
        cinematicLetterboxPercent = clampDouble(props.getProperty("cinematicLetterboxPercent"), 8.0, 0.0, 25.0);
        cinematicCamBack = clampDouble(props.getProperty("cinematicCamBack"), 5.0, 0.0, 30.0);
        cinematicCamUp = clampDouble(props.getProperty("cinematicCamUp"), 4.5, 0.0, 30.0);
        cinematicCamSide = clampDouble(props.getProperty("cinematicCamSide"), 0.0, -30.0, 30.0);
        cinematicPitchStart = clampDouble(props.getProperty("cinematicPitchStart"), 32.0, -90.0, 90.0);
        cinematicPitchEnd = clampDouble(props.getProperty("cinematicPitchEnd"), 32.0, -90.0, 90.0);
        cinematicDolly = clampDouble(props.getProperty("cinematicDolly"), 0.0, 0.0, 60.0);
        cinematicInvulnerable = Boolean.parseBoolean(props.getProperty("cinematicInvulnerable", "true"));
        cinematicDebug = Boolean.parseBoolean(props.getProperty("cinematicDebug", "false"));
        cinematicWashAlpha = clampDouble(props.getProperty("cinematicWashAlpha"), 0.30, 0.0, 1.0);
        cinematicWashParticles = (int) clampLong(props.getProperty("cinematicWashParticles"), 40L, 0L, 200L);

        save();
        SeasonBlendClient.LOGGER.info(
                "[SeasonBlend] config enabled={} blendDurationMs={} remeshIntervalMs={} ringsPerStep={} "
                        + "seasonChangeTimeOfDay={} cinematicEnabled={} fadeOut={} fadeIn={} part={} swap={} restore={}",
                enabled, blendDurationMs, remeshIntervalMs, ringsPerStep, seasonChangeTimeOfDay,
                cinematicEnabled, cinematicFadeOutMs, cinematicFadeInMs, cinematicPartMs, cinematicSwapMs, cinematicRestoreMs);
    }

    /** Offset passed to HomeostaticSeasons so the season boundary lands at {@code seasonChangeTimeOfDay}. */
    public static long seasonChangeOffset() {
        return (24000L - seasonChangeTimeOfDay) % 24000L;
    }

    private static void save() {
        // Written from a fresh Properties so stray keys in the old file (e.g. a BOM
        // artefact line) do not survive a rewrite.
        Properties props = new Properties();
        props.setProperty("enabled", Boolean.toString(enabled));
        props.setProperty("blendDurationMs", Long.toString(blendDurationMs));
        props.setProperty("remeshIntervalMs", Long.toString(remeshIntervalMs));
        props.setProperty("ringsPerStep", Integer.toString(ringsPerStep));
        props.setProperty("seasonChangeTimeOfDay", Long.toString(seasonChangeTimeOfDay));
        props.setProperty("cinematicEnabled", Boolean.toString(cinematicEnabled));
        props.setProperty("cinematicFadeOutMs", Long.toString(cinematicFadeOutMs));
        props.setProperty("cinematicFadeInMs", Long.toString(cinematicFadeInMs));
        props.setProperty("cinematicPartMs", Long.toString(cinematicPartMs));
        props.setProperty("cinematicSwapDelayMs", Long.toString(cinematicSwapDelayMs));
        props.setProperty("cinematicSwapMs", Long.toString(cinematicSwapMs));
        props.setProperty("cinematicRestoreMs", Long.toString(cinematicRestoreMs));
        props.setProperty("cinematicLetterboxPercent", Double.toString(cinematicLetterboxPercent));
        props.setProperty("cinematicCamBack", Double.toString(cinematicCamBack));
        props.setProperty("cinematicCamUp", Double.toString(cinematicCamUp));
        props.setProperty("cinematicCamSide", Double.toString(cinematicCamSide));
        props.setProperty("cinematicPitchStart", Double.toString(cinematicPitchStart));
        props.setProperty("cinematicPitchEnd", Double.toString(cinematicPitchEnd));
        props.setProperty("cinematicDolly", Double.toString(cinematicDolly));
        props.setProperty("cinematicInvulnerable", Boolean.toString(cinematicInvulnerable));
        props.setProperty("cinematicDebug", Boolean.toString(cinematicDebug));
        props.setProperty("cinematicWashAlpha", Double.toString(cinematicWashAlpha));
        props.setProperty("cinematicWashParticles", Integer.toString(cinematicWashParticles));
        try {
            Files.createDirectories(configFile.getParent());
            try (OutputStream out = Files.newOutputStream(configFile)) {
                props.store(out, "SeasonBlend config");
            }
        } catch (IOException e) {
            SeasonBlendClient.LOGGER.warn("[SeasonBlend] failed to write config", e);
        }
    }

    private static long clampLong(String s, long fallback, long min, long max) {
        try {
            long v = s == null ? fallback : Long.parseLong(s.trim());
            return Math.max(min, Math.min(max, v));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static double clampDouble(String s, double fallback, double min, double max) {
        try {
            double v = s == null ? fallback : Double.parseDouble(s.trim());
            return Math.max(min, Math.min(max, v));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
