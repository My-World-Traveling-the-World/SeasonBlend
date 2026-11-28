package com.hibiscus.seasonblend.mixin;

import com.hibiscus.seasonblend.SeasonColorBridge;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.ColorResolver;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Intercepts the point where the client resolves a biome colour for a block - this is
 * what chunk meshes call for grass, foliage and water, and it is where the colour gets
 * baked into the vertex data.
 *
 * <p>Redirecting here (instead of swapping the resolver fields, which are final in
 * 1.21.1 and already owned by HomeostaticSeasons) lets us return an in-between colour
 * while a season transition runs.
 */
@Mixin(ClientWorld.class)
public abstract class ClientWorldColorMixin {

    @Redirect(
        method = "calculateColor(Lnet/minecraft/util/math/BlockPos;Lnet/minecraft/world/biome/ColorResolver;)I",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/biome/ColorResolver;getColor(Lnet/minecraft/world/biome/Biome;DD)I"
        )
    )
    private static int seasonblend$blendResolverCall(ColorResolver resolver, Biome biome,
                                                     double temperature, double humidity) {
        return SeasonColorBridge.mix(resolver, biome, temperature, humidity);
    }
}