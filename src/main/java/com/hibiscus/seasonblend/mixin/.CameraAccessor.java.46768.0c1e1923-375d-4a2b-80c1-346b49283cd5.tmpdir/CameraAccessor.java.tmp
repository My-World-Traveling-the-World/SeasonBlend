package com.hibiscus.seasonblend.mixin;

import net.minecraft.client.render.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * Gives access to the protected camera setters from outside {@link Camera}.
 *
 * <p>Needed because the takeover happens right after {@code Camera.update(...)}
 * returns, i.e. from a mixin on {@code GameRenderer}.
 */
@Mixin(Camera.class)
public interface CameraAccessor {

    @Invoker("setPos")
    void seasonblend$setPos(double x, double y, double z);

    @Invoker("setRotation")
    void seasonblend$setRotation(float yaw, float pitch);
}
