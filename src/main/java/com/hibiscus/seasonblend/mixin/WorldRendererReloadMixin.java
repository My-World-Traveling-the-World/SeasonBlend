package com.hibiscus.seasonblend.mixin;

import com.hibiscus.seasonblend.SeasonBlendReload;
import net.minecraft.client.render.WorldRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Intercepts {@code WorldRenderer.reload()} only when HomeostaticSeasons triggers it.
 *
 * <p>Vanilla {@code reload()} is the yarn name of Mojang's {@code allChanged()}; it
 * rebuilds the whole chunk storage and blocks the render thread for several hundred
 * milliseconds on this pack. For a season colour refresh that work is unnecessary and
 * is replaced by a light, Sodium-driven asynchronous re-mesh.
 */
@Mixin(WorldRenderer.class)
public abstract class WorldRendererReloadMixin {

    @Inject(method = "reload()V", at = @At("HEAD"), cancellable = true)
    private void seasonblend$lightSeasonReload(CallbackInfo ci) {
        if (SeasonBlendReload.replaceIfSeasonTriggered((WorldRenderer) (Object) this)) {
            ci.cancel();
        }
    }
}
