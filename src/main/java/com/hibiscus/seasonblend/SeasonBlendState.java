package com.hibiscus.seasonblend;

import net.minecraft.client.MinecraftClient;
import net.minecraft.world.World;
import org.slf4j.Logger;

import java.lang.reflect.Method;

/**
 * Tracks the HomeostaticSeasons season. Sub-season changes run a gradual colour blend;
 * major changes (late X -> early Y) hand off to the two-part cutscene, where the
 * colour swap happens hidden behind the season wash.
 *
 * <p>Reflection keeps this mod loadable when HomeostaticSeasons is absent (it then
 * simply stays idle).
 */
public final class SeasonBlendState {

    private static final Logger LOGGER = SeasonBlendClient.LOGGER;

    private static boolean apiResolved = false;
    private static boolean apiAvailable = false;
    private static Method getCurrentSeason;

    private static Integer lastOrdinal = null;
    private static long blendStartMs = 0L;
    private static long nextRemeshMs = 0L;
    private static boolean transitionRunning = false;

    private SeasonBlendState() {
    }

    public static void onClientTick(MinecraftClient client) {
        if (!SeasonBlendConfig.enabled) {
            return;
        }
        if (client.player == null || client.world == null) {
            reset();
            return;
        }

        Integer current = querySeasonOrdinal(client);
        if (current == null) {
            return;
        }

        if (lastOrdinal == null) {
            lastOrdinal = current;
            LOGGER.info("[SeasonBlend] baseline season ordinal={}", current);
            return;
        }

        if (!current.equals(lastOrdinal)) {
            int from = lastOrdinal;
            int to = current;
            boolean major = isMajorTransition(from, to);

            lastOrdinal = to;
            if (major && SeasonBlendConfig.cinematicEnabled) {
                // Hold the outgoing colours; the cutscene swaps them during its wash.
                LOGGER.info("[SeasonBlend] season {} -> {} (major) starting cutscene", from, to);
                // Cancel any sub-season blend still in flight, otherwise its ring
                // refreshes (and final refreshAll) would flip colours during the shot.
                transitionRunning = false;
                SeasonColorBridge.freeze();
                CinematicDirector.start(client, to);
            } else {
                long now = System.currentTimeMillis();
                LOGGER.info("[SeasonBlend] season {} -> {} (sub) blend start ({} ms)",
                        from, to, SeasonBlendConfig.blendDurationMs);
                blendStartMs = now;
                nextRemeshMs = 0L;
                transitionRunning = true;
                SeasonColorBridge.freeze();
                SeasonBlendReload.resetRing();
            }
        }

        if (transitionRunning) {
            if (progress() >= 1.0f) {
                transitionRunning = false;
                SeasonColorBridge.unfreeze();
                // Final pass so every chunk ends up on the new season's colour.
                SeasonBlendReload.refreshAll(client.worldRenderer);
                SeasonBlendReload.refreshVoxy(client.worldRenderer);
                LOGGER.info("[SeasonBlend] blend finished");
            } else {
                SeasonColorBridge.setProgress(progress());
                if (progress() > 0.0f) {
                    long now = System.currentTimeMillis();
                    if (now >= nextRemeshMs) {
                        nextRemeshMs = now + SeasonBlendConfig.remeshIntervalMs;
                        SeasonBlendReload.refreshRing(client.worldRenderer);
                    }
                }
            }
        }
    }

    /** Major = the last sub-season of one season into the first of the next. */
    private static boolean isMajorTransition(int from, int to) {
        return from % 3 == 2 && to == (from + 1) % 12;
    }

    /** Manually restarts a colour transition (debug / preview command). */
    public static void forceBlend() {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world == null) {
            return;
        }
        blendStartMs = System.currentTimeMillis();
        nextRemeshMs = 0L;
        transitionRunning = true;
        SeasonColorBridge.freeze();
        SeasonBlendReload.resetRing();
        LOGGER.info("[SeasonBlend] manual colour blend start");
    }

    /** Current season ordinal (last known baseline). */
    public static int currentOrdinal() {
        return lastOrdinal == null ? 0 : lastOrdinal;
    }

    /** Eased 0..1 blend value; 0 before the start. */
    public static float progress() {
        if (blendStartMs == 0L) {
            return 1.0f;
        }
        float t = (System.currentTimeMillis() - blendStartMs) / (float) SeasonBlendConfig.blendDurationMs;
        if (t <= 0.0f) {
            return 0.0f;
        }
        if (t >= 1.0f) {
            return 1.0f;
        }
        return t * t * (3.0f - 2.0f * t);
    }

    /** True while the world must not be re-meshed into the new season's colours. */
    public static boolean isTransitionActive() {
        return transitionRunning || CinematicDirector.isHoldingOldColors();
    }

    private static void reset() {
        lastOrdinal = null;
        blendStartMs = 0L;
        nextRemeshMs = 0L;
        if (transitionRunning) {
            transitionRunning = false;
            SeasonColorBridge.unfreeze();
        }
    }

    private static Integer querySeasonOrdinal(MinecraftClient client) {
        if (!apiResolved) {
            apiResolved = true;
            try {
                Class<?> api = Class.forName("homeostaticseasons.api.HomeostaticSeasonsAPI");
                // Yarn 1.21.1 calls the level class net.minecraft.world.World; at runtime
                // that is the same Class object HomeostaticSeasonsAPI is compiled against.
                getCurrentSeason = api.getMethod("getCurrentSeason", World.class);
                apiAvailable = true;
                LOGGER.info("[SeasonBlend] HomeostaticSeasons API resolved");
            } catch (Throwable t) {
                apiAvailable = false;
                LOGGER.info("[SeasonBlend] HomeostaticSeasons not found - idle");
            }
        }
        if (!apiAvailable) {
            return null;
        }
        try {
            Object season = getCurrentSeason.invoke(null, client.world);
            return season == null ? null : ((Enum<?>) season).ordinal();
        } catch (Throwable t) {
            return null;
        }
    }
}
