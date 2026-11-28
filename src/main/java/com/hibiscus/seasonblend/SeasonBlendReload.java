package com.hibiscus.seasonblend;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.world.biome.Biome;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Replaces HomeostaticSeasons' heavy {@code WorldRenderer.reload()} with a light
 * colour refresh, and drives that refresh outward from the player in rings.
 *
 * <p>Vanilla {@code reload()} allocates a brand new {@code ChunkBuilder} and
 * {@code BuiltChunkStorage} and re-prepares the whole chunk rendering data. Measured
 * on this pack that blocks the render thread for 400-800 ms per call - the "hard
 * refresh" felt on every season change. With Sodium the rebuilt vanilla structures are
 * not even used, so the cost is pure waste.
 *
 * <p>Instead the world object is left intact and only the colour cache is invalidated,
 * then Sodium is asked to re-mesh a ring of chunks around the player. Each refresh
 * advances the ring outward; when it passes the view distance it wraps around.
 *
 * <p>Only calls coming from HomeostaticSeasons are replaced; every other reload
 * (resource reload, resize, dimension change) passes through untouched so other mods'
 * hooks keep running.
 */
public final class SeasonBlendReload {

    private static boolean sodiumResolved;
    private static boolean sodiumAvailable;
    private static Method sodiumInstance;
    private static Method sodiumScheduleRebuild;
    private static Method sodiumTerrainUpdate;

    /** Ring currently being refreshed, counted in chunks from the player. */
    private static int ringCursor = 0;

    private SeasonBlendReload() {
    }

    /** Restarts the outward sweep from the player. */
    public static void resetRing() {
        ringCursor = 0;
    }

    /**
     * @return true when the vanilla call was replaced and the caller must cancel it.
     */
    public static boolean replaceIfSeasonTriggered(WorldRenderer renderer) {
        if (!SeasonBlendConfig.enabled) {
            return false;
        }
        if (!isHomeostaticSeasonsCaller()) {
            return false;
        }
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world == null || !initSodium()) {
            return false; // No Sodium: keep the vanilla behaviour.
        }
        // Always cancel HS's reload. It fires at the season-change moment (on the
        // player tick, before our END_CLIENT_TICK handler starts the cutscene), so any
        // re-mesh here would begin before the cover appears. The colour change is
        // driven exclusively by SeasonBlendState / CinematicDirector at the right
        // moment (behind the wash).
        return true;
    }

    /** Refreshes the next ring of chunks around the player. */
    public static boolean refreshRing(WorldRenderer renderer) {
        MinecraftClient client = MinecraftClient.getInstance();
        ClientWorld world = client.world;
        if (world == null || !initSodium()) {
            return false;
        }
        Entity camera = client.getCameraEntity() != null ? client.getCameraEntity() : client.player;
        if (camera == null) {
            return false;
        }

        int radius = client.options.getClampedViewDistance();
        int centerX = camera.getBlockX() >> 4;
        int centerZ = camera.getBlockZ() >> 4;
        int minSectionY = world.getBottomSectionCoord();
        int maxSectionY = world.getTopSectionCoord() - 1;

        long start = System.nanoTime();
        int ring;
        try {
            Object sodiumRenderer = sodiumInstance.invoke(null);
            if (sodiumRenderer == null) {
                return false;
            }
            if (ringCursor > radius) {
                ringCursor = 0;
            }
            ring = ringCursor;

            // Colour cache must be dropped before the chunks are re-meshed, otherwise
            // the rebuild would sample the stale colours.
            world.reloadColor();
            markRing(sodiumRenderer, centerX, centerZ, ring, minSectionY, maxSectionY);

            ringCursor += SeasonBlendConfig.ringsPerStep;
            if (ringCursor > radius) {
                ringCursor = 0;
            }
            if (sodiumTerrainUpdate != null) {
                sodiumTerrainUpdate.invoke(sodiumRenderer);
            }
        } catch (Throwable t) {
            SeasonBlendClient.LOGGER.warn("[SeasonBlend] ring refresh failed", t);
            return false;
        }

        if (SeasonBlendConfig.cinematicDebug) {
            long elapsedMicros = (System.nanoTime() - start) / 1_000L;
            SeasonBlendClient.LOGGER.info("[SeasonBlend] ring refresh r={} in {} us", ring, elapsedMicros);
        }
        return true;
    }

    /** Refreshes every chunk inside the view distance in one go. */
    public static boolean refreshAll(WorldRenderer renderer) {
        MinecraftClient client = MinecraftClient.getInstance();
        ClientWorld world = client.world;
        if (world == null || !initSodium()) {
            return false;
        }
        Entity camera = client.getCameraEntity() != null ? client.getCameraEntity() : client.player;
        if (camera == null) {
            return false;
        }

        long start = System.nanoTime();
        try {
            world.reloadColor();
            int chunkRadius = client.options.getClampedViewDistance() + 1;
            int centerX = camera.getBlockX() >> 4;
            int centerZ = camera.getBlockZ() >> 4;
            int minSectionY = world.getBottomSectionCoord();
            int maxSectionY = world.getTopSectionCoord() - 1;

            Object sodiumRenderer = sodiumInstance.invoke(null);
            if (sodiumRenderer == null) {
                return false;
            }
            sodiumScheduleRebuild.invoke(sodiumRenderer,
                    centerX - chunkRadius, minSectionY, centerZ - chunkRadius,
                    centerX + chunkRadius, maxSectionY, centerZ + chunkRadius,
                    false);
            if (sodiumTerrainUpdate != null) {
                sodiumTerrainUpdate.invoke(sodiumRenderer);
            }
        } catch (Throwable t) {
            SeasonBlendClient.LOGGER.warn("[SeasonBlend] light refresh failed", t);
            return false;
        }

        if (SeasonBlendConfig.cinematicDebug) {
            long elapsedMicros = (System.nanoTime() - start) / 1_000L;
            SeasonBlendClient.LOGGER.info("[SeasonBlend] light refresh all in {} us", elapsedMicros);
        }
        return true;
    }

    /** Queues the chunks whose Chebyshev distance from the centre is exactly {@code ring}. */
    private static void markRing(Object sodiumRenderer, int centerX, int centerZ, int ring,
                                 int minSectionY, int maxSectionY) throws Exception {
        if (ring == 0) {
            sodiumScheduleRebuild.invoke(sodiumRenderer, centerX, minSectionY, centerZ,
                    centerX, maxSectionY, centerZ, false);
            return;
        }
        for (int dx = -ring; dx <= ring; dx++) {
            for (int dz = -ring; dz <= ring; dz++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) {
                    continue;
                }
                int chunkX = centerX + dx;
                int chunkZ = centerZ + dz;
                sodiumScheduleRebuild.invoke(sodiumRenderer, chunkX, minSectionY, chunkZ,
                        chunkX, maxSectionY, chunkZ, false);
            }
        }
    }

    /**
     * Re-colours Voxy's distant-terrain LOD without rebuilding its renderer. Voxy keeps
     * the season (biome) colour in one global "biome colour table" on the GPU, computed
     * by {@code ModelFactory.addBiome0} from the current colour resolver whenever a new
     * biome is seen. On a season change we temporarily blank the last known biome and
     * re-submit it, which makes Voxy recompute just that small table (a handful of
     * biomes times a handful of tinted models) on its own worker thread - instead of the
     * expensive full {@code shutdown + create} that re-bakes every model and re-generates
     * all section geometry.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void refreshVoxy(WorldRenderer renderer) {
        try {
            Class<?> iface = Class.forName("me.cortex.voxy.client.core.IGetVoxyRenderSystem");
            if (!iface.isInstance(renderer)) {
                return;
            }
            Object renderSystem = iface.getMethod("voxy$getRenderSystem").invoke(renderer);
            if (renderSystem == null) {
                return;
            }

            // VoxyRenderSystem.modelService -> ModelBakerySubsystem.factory -> ModelFactory.
            Field modelServiceField = renderSystem.getClass().getDeclaredField("modelService");
            modelServiceField.setAccessible(true);
            Object modelService = modelServiceField.get(renderSystem);
            Field factoryField = modelService.getClass().getDeclaredField("factory");
            factoryField.setAccessible(true);
            Object factory = factoryField.get(modelService);

            Class<?> modelFactoryClass = factory.getClass();
            Field biomesField = modelFactoryClass.getDeclaredField("biomes");
            biomesField.setAccessible(true);
            List biomes = (List) biomesField.get(factory);
            List snapshot = new ArrayList(biomes);

            int lastNonNull = -1;
            for (int id = snapshot.size() - 1; id >= 0; id--) {
                if (snapshot.get(id) != null) {
                    lastNonNull = id;
                    break;
                }
            }
            if (lastNonNull < 0) {
                return; // No biomes tracked yet.
            }

            Method addBiome0 = modelFactoryClass.getDeclaredMethod("addBiome0", int.class, Biome.class);
            addBiome0.setAccessible(true);

            Field uploadResultsField = modelFactoryClass.getDeclaredField("uploadResults");
            uploadResultsField.setAccessible(true);
            Deque uploadResults = (Deque) uploadResultsField.get(factory);

            // Blank the last known biome so addBiome0 treats it as new and rebuilds the
            // whole table once, then it writes the real biome straight back.
            biomes.set(lastNonNull, null);
            Object result = addBiome0.invoke(factory, lastNonNull, snapshot.get(lastNonNull));
            if (result != null) {
                uploadResults.add(result);
                SeasonBlendClient.LOGGER.info("[SeasonBlend] Voxy biome colour table recomputed ({} biomes)", lastNonNull + 1);
            }
        } catch (Throwable t) {
            // Voxy not installed, or its internals differ from this version: ignore.
        }
    }

    private static boolean isHomeostaticSeasonsCaller() {
        for (StackTraceElement frame : new Throwable().getStackTrace()) {
            if ("homeostaticseasons.event.ClientEventHandler".equals(frame.getClassName())) {
                return true;
            }
        }
        return false;
    }

    private static boolean initSodium() {
        if (!sodiumResolved) {
            sodiumResolved = true;
            try {
                Class<?> type = Class.forName("net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer");
                sodiumInstance = type.getMethod("instance");
                sodiumScheduleRebuild = type.getMethod("scheduleRebuildForChunks",
                        int.class, int.class, int.class, int.class, int.class, int.class, boolean.class);
                try {
                    sodiumTerrainUpdate = type.getMethod("scheduleTerrainUpdate");
                } catch (Throwable ignored) {
                    sodiumTerrainUpdate = null;
                }
                sodiumAvailable = true;
            } catch (Throwable t) {
                sodiumAvailable = false;
            }
        }
        return sodiumAvailable;
    }
}
