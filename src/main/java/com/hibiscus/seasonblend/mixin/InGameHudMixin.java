package com.hibiscus.seasonblend.mixin;

import com.hibiscus.seasonblend.CinematicDirector;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.render.RenderTickCounter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Draws the cutscene fades and letterbox bars.
 *
 * <p>Done with a direct TAIL injection on {@code InGameHud.render} rather than
 * {@code HudRenderCallback}: the vanilla method itself does not early-return on
 * {@code hudHidden}, so this always runs while the HUD is hidden and the bars/fades
 * still appear.
 */
@Mixin(InGameHud.class)
public abstract class InGameHudMixin {

    @Inject(
        method = "render(Lnet/minecraft/client/gui/DrawContext;Lnet/minecraft/client/render/RenderTickCounter;)V",
        at = @At("HEAD")
    )
    private void seasonblend$cinematicOverlay(DrawContext context, RenderTickCounter tickCounter, CallbackInfo ci) {
        CinematicDirector.renderOverlay(context);
    }
}
