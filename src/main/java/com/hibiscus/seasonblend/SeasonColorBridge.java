package com.hibiscus.seasonblend;

import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.ColorResolver;

import java.util.HashMap;
import java.util.Map;

/**
 * Cross-fades the colour of the blocks themselves (grass / foliage / water) between
 * the season being left and the season being entered.
 *
 * <p>Vanilla (and HomeostaticSeasons) compute a colour once per block while a chunk
 * mesh is built and bake it into the vertex data, so a season change makes every
 * chunk flip to the new colour the moment it is rebuilt. To get "old colour fades
 * out, new colour fades in" we:
 *
 * <ol>
 *   <li>remember the colour each resolver returned while no transition is running
 *       (that is the outgoing season's colour);</li>
 *   <li>freeze that snapshot when a season change starts;</li>
 *   <li>while the transition runs, return {@code mix(old, current, progress)} so every
 *       chunk mesh that gets rebuilt during the transition bakes an in-between
 *       colour;</li>
 *   <li>re-mesh the visible chunks periodically (see
 *       {@link SeasonBlendReload#refresh}) so the baked colours move forward in
 *       steps instead of one hard flip.</li>
 * </ol>
 */
public final class SeasonColorBridge {

    private record Key(ColorResolver resolver, Biome biome, double temperature, double humidity) {
    }

    private static final Map<Key, Integer> last = new HashMap<>();
    private static volatile boolean frozen = false;
    private static Map<Key, Integer> snapshot = Map.of();
    /** 0 = old season, 1 = new season. Set externally (clock for sub-seasons, swap for majors). */
    private static volatile float blendProgress = 1.0f;

    private SeasonColorBridge() {
    }

    /** Called from the {@code BiomeColors.getColor} redirect for every resolver call. */
    public static int mix(ColorResolver resolver, Biome biome, double temperature, double humidity) {
        int current = resolver.getColor(biome, temperature, humidity);
        Key key = new Key(resolver, biome, temperature, humidity);

        if (!frozen) {
            last.put(key, current);
            return current;
        }

        Integer old = snapshot.get(key);
        if (old == null) {
            return current;
        }
        return lerp(old, current, blendProgress);
    }

    /** Starts a transition: the colours seen so far become the outgoing season. */
    public static void freeze() {
        snapshot = new HashMap<>(last);
        frozen = true;
        blendProgress = 0.0f;
    }

    /** Ends the transition: baked colours are the new season's from now on. */
    public static void unfreeze() {
        frozen = false;
        snapshot = Map.of();
        last.clear();
        blendProgress = 1.0f;
    }

    /** Drives the 0..1 blend value (used by the gradual sub-season path). */
    public static void setProgress(float p) {
        blendProgress = Math.max(0.0f, Math.min(1.0f, p));
    }

    public static boolean isFrozen() {
        return frozen;
    }

    private static int lerp(int from, int to, float t) {
        if (t <= 0.0f) {
            return from;
        }
        if (t >= 1.0f) {
            return to;
        }
        int fr = (from >> 16) & 0xFF;
        int fg = (from >> 8) & 0xFF;
        int fb = from & 0xFF;
        int tr = (to >> 16) & 0xFF;
        int tg = (to >> 8) & 0xFF;
        int tb = to & 0xFF;
        int r = (int) (fr + (tr - fr) * t);
        int g = (int) (fg + (tg - fg) * t);
        int b = (int) (fb + (tb - fb) * t);
        return (r << 16) | (g << 8) | b;
    }
}
