package com.hibiscus.seasonblend.mixin;

import com.hibiscus.seasonblend.SeasonBlendConfig;
import homeostaticseasons.config.ConfigHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

@Mixin(value = ConfigHandler.Common.class, remap = false)
public abstract class HomeostaticSeasonsTimeMixin {

    @ModifyConstant(method = "getSeasonFromDayTime", constant = @Constant(longValue = 6000L), remap = false)
    private static long seasonblend$seasonFromDay(long original) {
        return SeasonBlendConfig.seasonChangeOffset();
    }

    @ModifyConstant(method = "getTimeUntilNextSeason", constant = @Constant(longValue = 6000L), remap = false)
    private static long seasonblend$timeUntilNext(long original) {
        return SeasonBlendConfig.seasonChangeOffset();
    }

    @ModifyConstant(method = "getTimeUntilSeason", constant = @Constant(longValue = 6000L), remap = false)
    private static long seasonblend$timeUntil(long original) {
        return SeasonBlendConfig.seasonChangeOffset();
    }
}