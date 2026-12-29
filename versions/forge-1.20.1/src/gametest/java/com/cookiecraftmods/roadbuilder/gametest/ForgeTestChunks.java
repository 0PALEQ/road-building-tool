package com.cookiecraftmods.roadbuilder.gametest;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.level.ChunkEvent;

import java.util.function.BiConsumer;

final class ForgeTestChunks {
    private ForgeTestChunks() { }

    static void onLoad(BiConsumer<ServerLevel, LevelChunk> callback) {
        MinecraftForge.EVENT_BUS.addListener((ChunkEvent.Load event) -> notify(event, callback));
    }

    static void onUnload(BiConsumer<ServerLevel, LevelChunk> callback) {
        MinecraftForge.EVENT_BUS.addListener((ChunkEvent.Unload event) -> notify(event, callback));
    }

    private static void notify(ChunkEvent event, BiConsumer<ServerLevel, LevelChunk> callback) {
        if (event.getLevel() instanceof ServerLevel level && event.getChunk() instanceof LevelChunk chunk) {
            callback.accept(level, chunk);
        }
    }
}
