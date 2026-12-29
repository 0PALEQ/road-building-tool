package com.cookiecraftmods.roadbuilder.client;

import com.cookiecraftmods.roadbuilder.platform.RoadPlatform;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

import java.util.Set;
import java.util.function.Consumer;

import static net.minecraftforge.common.MinecraftForge.EVENT_BUS;

public final class RoadClientPlatform {
    private RoadClientPlatform() { }

    public static void onRegisterKeys(Consumer<Consumer<KeyMapping>> callback) {
        FMLJavaModLoadingContext.get().getModEventBus().addListener(
                (RegisterKeyMappingsEvent event) -> callback.accept(event::register));
    }

    public static void registerReloadListener(RoadPlatform.PresetListener listener) {
        FMLJavaModLoadingContext.get().getModEventBus().addListener(
                (RegisterClientReloadListenersEvent event) -> event.registerReloadListener(listener));
    }

    public static void onEndTick(Consumer<Minecraft> callback) {
        EVENT_BUS.addListener((TickEvent.ClientTickEvent event) -> {
            if (event.phase == TickEvent.Phase.END) callback.accept(Minecraft.getInstance());
        });
    }

    public static void onHudRender(Consumer<GuiGraphics> callback) {
        // Forge splits Gui.renderPlayerHealth into separate overlays.
        var hidden = Set.of(VanillaGuiOverlay.HOTBAR.id(), VanillaGuiOverlay.CROSSHAIR.id(),
                VanillaGuiOverlay.PLAYER_HEALTH.id(), VanillaGuiOverlay.ARMOR_LEVEL.id(),
                VanillaGuiOverlay.FOOD_LEVEL.id(), VanillaGuiOverlay.AIR_LEVEL.id(),
                VanillaGuiOverlay.EXPERIENCE_BAR.id(), VanillaGuiOverlay.ITEM_NAME.id(),
                VanillaGuiOverlay.POTION_ICONS.id());
        EVENT_BUS.addListener((RenderGuiOverlayEvent.Pre event) -> {
            if (RoadBuilderClient.modeController().isActive() && hidden.contains(event.getOverlay().id())) {
                event.setCanceled(true);
            }
        });
        EVENT_BUS.addListener((RenderGuiEvent.Post event) -> callback.accept(event.getGuiGraphics()));
    }

    public static void onDisconnect(Runnable callback) {
        EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> callback.run());
    }
}
