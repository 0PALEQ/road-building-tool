package com.cookiecraftmods.roadbuilder.platform;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraftforge.event.AddReloadListenerEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.fml.loading.FMLPaths;

import java.nio.file.Path;
import java.util.function.Consumer;

import static net.minecraftforge.common.MinecraftForge.EVENT_BUS;

public final class RoadPlatform {
    private RoadPlatform() { }

    public interface PresetListener extends PreparableReloadListener { }

    public static Path configDirectory() {
        return FMLPaths.CONFIGDIR.get();
    }

    public static void registerReloadListener(PresetListener listener) {
        EVENT_BUS.addListener((AddReloadListenerEvent event) -> event.addListener(listener));
    }

    public static void onServerStarted(Consumer<MinecraftServer> callback) {
        EVENT_BUS.addListener((ServerStartedEvent event) -> callback.accept(event.getServer()));
    }

    public static void onServerStopping(Consumer<MinecraftServer> callback) {
        EVENT_BUS.addListener((ServerStoppingEvent event) -> callback.accept(event.getServer()));
    }

    public static void onServerStopped(Consumer<MinecraftServer> callback) {
        EVENT_BUS.addListener((ServerStoppedEvent event) -> callback.accept(event.getServer()));
    }

    public static void onJoin(Consumer<ServerPlayer> callback) {
        EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) callback.accept(player);
        });
    }

    public static void onDisconnect(Consumer<ServerPlayer> callback) {
        EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> {
            if (event.getEntity() instanceof ServerPlayer player) callback.accept(player);
        });
    }

    public static void onEndServerTick(Consumer<MinecraftServer> callback) {
        EVENT_BUS.addListener((TickEvent.ServerTickEvent event) -> {
            if (event.phase == TickEvent.Phase.END) callback.accept(event.getServer());
        });
    }

    public static void onEndWorldTick(Consumer<ServerLevel> callback) {
        EVENT_BUS.addListener((TickEvent.LevelTickEvent event) -> {
            if (event.phase == TickEvent.Phase.END && event.level instanceof ServerLevel level) {
                callback.accept(level);
            }
        });
    }
}
