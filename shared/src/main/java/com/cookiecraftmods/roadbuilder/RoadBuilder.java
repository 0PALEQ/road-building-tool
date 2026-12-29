package com.cookiecraftmods.roadbuilder;

import com.cookiecraftmods.roadbuilder.preset.RoadPresetResources;
import com.cookiecraftmods.roadbuilder.networking.RoadBuilderServerNetworking;
import com.cookiecraftmods.roadbuilder.testmatrix.RoadBuilderLiveMatrixServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class RoadBuilder {
    public static final String MOD_ID = "roadbuilder";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    public static void initialize() {
        RoadPresetResources.registerReloadListener();
        RoadBuilderServerNetworking.register();
        RoadBuilderLiveMatrixServer.registerIfEnabled();
        LOGGER.info("Initializing Road Builder");
    }
}
