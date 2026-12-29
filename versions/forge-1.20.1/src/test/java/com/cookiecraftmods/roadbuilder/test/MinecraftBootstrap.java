package com.cookiecraftmods.roadbuilder.test;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.registries.GameData;
import net.minecraftforge.registries.RegistryManager;

import java.util.List;

public final class MinecraftBootstrap {
    private static boolean bootstrapped;

    private MinecraftBootstrap() { }

    public static synchronized void bootstrap() {
        if (bootstrapped) return;

        SharedConstants.tryDetectVersion();
        // Plain JUnit runs without ModLauncher's generated no-arg event constructors.
        new NetworkEvent(() -> null).getListenerList();
        new NetworkEvent.GatherLoginPayloadsEvent(List.of(), true).getListenerList();
        Bootstrap.bootStrap();
        // Bake the vanilla snapshot, including collision and fluid state caches.
        GameData.revertTo(RegistryManager.VANILLA, false);
        bootstrapped = true;
    }
}
