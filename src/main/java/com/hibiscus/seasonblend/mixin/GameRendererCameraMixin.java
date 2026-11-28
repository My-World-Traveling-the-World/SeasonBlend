package com.hibiscus.seasonblend.mixin;

import com.hibiscus.seasonblend.CinematicDirector;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Applies the cinematic camera pose right after {@code GameRenderer.renderWorld}
 * finishes calling {@code Camera.update(...)}.
 *
 * <p>Injecting into {@code Camera.update}'s RETURN was not enough: other camera mods
 * in this pack set the position from inside that method, and whichever callback runs
 * last wins. Hooking the call site in {@code renderWorld} puts the cinematic pose
 * after every mod's camera work and still before the matrices are built from it.
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererCameraMixin {

    @Inject(
        method = "renderWorld(Lnet/minecraft/client/render/RenderTickCounter;)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/render/Camera;update(Lnet/minecraft/world/BlockView;Lnet/minecraft/entity/Entity;ZZF)V",
            shift = At.Shift.AFTER
        )
    )
    private void seasonblend$cinematicCamera(RenderTickCounter tickCounter, CallbackInfo ci) {
        if (!CinematicDirector.isCameraOwned()) {
            return;
        }
        MinecraftClient client = MinecraftClient.getInstance();
        Camera camera = client.gameRenderer.getCamera();
        if (camera == null) {
            return;
        }
        Vec3d pos = CinematicDirector.cameraPos();
        float yaw = CinematicDirector.cameraYaw();
        float pitch = CinematicDirector.cameraPitch();

        CameraAccessor accessor = (CameraAccessor) camera;
        accessor.seasonblend$setPos(pos.x, pos.y, pos.z);
        accessor.seasonblend$setRotation(yaw, pitch);

        CinematicDirector.onCameraApplied(camera.getPos(), pos, yaw, pitch);
        CinematicDirector.maybeLogProgress(pos, pitch);
    }

    /**
     * Diagnostic: reports the camera position once more at the end of the world render,
     * to tell "our pose was overwritten later in the frame" apart from "the pose is
     * fine and the problem is elsewhere".
     */
    @Inject(
        method = "renderWorld(Lnet/minecraft/client/render/RenderTickCounter;)V",
        at = @At("TAIL")
    )
    private void seasonblend$cinematicCameraTail(RenderTickCounter tickCounter, CallbackInfo ci) {
        if (!CinematicDirector.isCameraOwned()) {
            return;
        }
        Camera camera = MinecraftClient.getInstance().gameRenderer.getCamera();
        if (camera != null) {
            CinematicDirector.onCameraTail(camera.getPos());
        }
    }
}
