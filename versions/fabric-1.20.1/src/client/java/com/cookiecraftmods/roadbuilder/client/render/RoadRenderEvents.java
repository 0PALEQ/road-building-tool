package com.cookiecraftmods.roadbuilder.client.render;

import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;

import java.util.function.Consumer;

final class RoadRenderEvents {
    private RoadRenderEvents() { }

    static void afterEntities(Consumer<RoadWorldRenderFrame> render) {
        WorldRenderEvents.AFTER_ENTITIES.register(context -> {
            if (context.matrixStack() != null) {
                RoadWorldRendering.renderFrame(render, context.matrixStack(), context.projectionMatrix(),
                        context.consumers(), context.camera());
            }
        });
    }
}
