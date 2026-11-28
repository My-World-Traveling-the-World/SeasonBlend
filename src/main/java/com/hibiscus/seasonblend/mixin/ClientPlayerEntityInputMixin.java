package com.hibiscus.seasonblend.mixin;

import com.hibiscus.seasonblend.CinematicDirector;
import net.minecraft.client.input.Input;
import net.minecraft.client.network.ClientPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Freezes the player's movement while the cutscene runs.
 *
 * <p>{@code ClientPlayerEntity.tickMovement} calls {@code Input.tick(...)} itself,
 * which re-reads the keyboard and repopulates the movement fields - so zeroing the
 * input at HEAD of the method is pointless. The call is redirected instead: while
 * locked the refresh is skipped and the fields stay at zero.
 */
@Mixin(ClientPlayerEntity.class)
public abstract class ClientPlayerEntityInputMixin {

    @Redirect(
        method = "tickMovement",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/input/Input;tick(ZF)V")
    )
    private void seasonblend$freezeInput(Input input, boolean slowDown, float slowDownFactor) {
        if (!CinematicDirector.isInputLocked()) {
            input.tick(slowDown, slowDownFactor);
            return;
        }
        input.movementForward = 0.0f;
        input.movementSideways = 0.0f;
        input.jumping = false;
        input.sneaking = false;
        input.pressingForward = false;
        input.pressingBack = false;
        input.pressingLeft = false;
        input.pressingRight = false;
    }
}
