package com.cookiecraftmods.roadbuilder.client.render;

import net.minecraft.client.Minecraft;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.common.MinecraftForge;

import java.util.function.Consumer;

final class RoadRenderEvents {
    private RoadRenderEvents() { }

    static void afterEntities(Consumer<RoadWorldRenderFrame> render) {
        MinecraftForge.EVENT_BUS.addListener((RenderLevelStageEvent event) -> {
            if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
                RoadWorldRendering.renderFrame(render, event.getPoseStack(), event.getProjectionMatrix(),
                        Minecraft.getInstance().renderBuffers().bufferSource(), event.getCamera());
            }
        });
    }
}
