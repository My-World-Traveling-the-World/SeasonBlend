package com.hibiscus.seasonblend;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class SeasonBlendClient implements ClientModInitializer {
    public static final String MOD_ID = "seasonblend";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitializeClient() {
        SeasonBlendConfig.load();
        ClientTickEvents.END_CLIENT_TICK.register(SeasonBlendState::onClientTick);
        ClientTickEvents.END_CLIENT_TICK.register(CinematicDirector::tick);
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommandManager.literal("seasonblend")
                        .then(ClientCommandManager.literal("cinematic").executes(context -> {
                            CinematicDirector.start(MinecraftClient.getInstance(), SeasonBlendState.currentOrdinal());
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("blend").executes(context -> {
                            SeasonBlendState.forceBlend();
                            return 1;
                        }))));
        LOGGER.info("[SeasonBlend] client initialized");
    }
}
