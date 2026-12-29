package com.cookiecraftmods.roadbuilder.client;

import com.cookiecraftmods.roadbuilder.platform.RoadPlatform;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.server.packs.PackType;

import java.util.function.Consumer;

public final class RoadClientPlatform {
    private RoadClientPlatform() { }

    public static void onRegisterKeys(Consumer<Consumer<KeyMapping>> callback) {
        callback.accept(KeyBindingHelper::registerKeyBinding);
    }

    public static void registerReloadListener(RoadPlatform.PresetListener listener) {
        ResourceManagerHelper.get(PackType.CLIENT_RESOURCES).registerReloadListener(listener);
    }

    public static void onEndTick(Consumer<Minecraft> callback) {
        ClientTickEvents.END_CLIENT_TICK.register(callback::accept);
    }

    public static void onHudRender(Consumer<GuiGraphics> callback) {
        HudRenderCallback.EVENT.register((graphics, delta) -> callback.accept(graphics));
    }

    public static void onDisconnect(Runnable callback) {
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> callback.run());
    }
}
