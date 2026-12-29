package com.cookiecraftmods.roadbuilder.preset;

import com.cookiecraftmods.roadbuilder.networking.RoadBuilderServerNetworking;
import com.cookiecraftmods.roadbuilder.platform.RoadPlatform;
import com.cookiecraftmods.roadbuilder.persistence.RoadPresetSavedData;
import net.minecraft.server.MinecraftServer;

import java.util.concurrent.atomic.AtomicBoolean;

public final class RoadPresetResources {
    private static final RoadPresetRepository REPOSITORY = new RoadPresetRepository();
    private static final AtomicBoolean REGISTERED = new AtomicBoolean();
    private static volatile MinecraftServer activeServer;

    private RoadPresetResources() {
    }

    public static RoadPresetRepository repository() {
        return REPOSITORY;
    }

    public static void registerReloadListener() {
        if (!REGISTERED.compareAndSet(false, true)) {
            throw new IllegalStateException("road preset reload listener is already registered");
        }
        RoadPlatform.registerReloadListener(new RoadPresetReloadListener(REPOSITORY));
        RoadPlatform.onServerStarted(server -> {
            activeServer = server;
            RoadPresetSavedData.get(server.overworld())
                    .loadInto(REPOSITORY);
        });
        RoadPlatform.onServerStopping(server -> {
            activeServer = null;
            REPOSITORY.replaceServerAuthored(java.util.Map.of());
        });
    }

    static void catalogReloaded() {
        MinecraftServer server = activeServer;
        if (server != null) {
            RoadBuilderServerNetworking.broadcastPresetCatalog(server);
        }
    }
}
