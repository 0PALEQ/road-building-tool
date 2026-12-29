package com.cookiecraftmods.roadbuilder.gametest;

import com.cookiecraftmods.roadbuilder.RoadBuilder;
import com.cookiecraftmods.roadbuilder.client.RoadBuilderClient;
import com.cookiecraftmods.roadbuilder.client.networking.RoadBuilderClientNetworking;
import com.cookiecraftmods.roadbuilder.client.ui.RoadPresetEditorScreen;
import com.cookiecraftmods.roadbuilder.networking.PlacementResultCode;
import com.cookiecraftmods.roadbuilder.networking.StraightRoadIntentC2SPacket;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;

// this doesnt run in the distributed mod
@Mod.EventBusSubscriber(modid = RoadBuilder.MOD_ID, value = Dist.CLIENT)
public final class ForgeClientSmokeTest {
    private static final UUID REQUEST = UUID.randomUUID();
    private static int ticks;
    private static int placedAt;
    private static int editorOpenedAt;
    private static boolean started;
    private static boolean sent;

    private ForgeClientSmokeTest() { }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) throws IOException {
        if (event.phase != TickEvent.Phase.END || !Boolean.getBoolean("roadbuilder.clientSmoke")) return;
        Minecraft client = Minecraft.getInstance();
        if (++ticks > 2400) throw new AssertionError("Client smoke test timed out on " + client.screen);
        if (client.getOverlay() != null) return;
        if (!started && client.screen != null) {
            started = true;
            client.options.pauseOnLostFocus = false;
            client.options.guiScale().set(2);
            client.resizeDisplay();
            client.createWorldOpenFlows().createFreshLevel("RoadTest-" + REQUEST,
                    new LevelSettings("Road Test", GameType.CREATIVE, false, Difficulty.PEACEFUL,
                            true, new GameRules(), WorldDataConfiguration.DEFAULT),
                    new WorldOptions(1, false, false),
                    access -> access.registryOrThrow(Registries.WORLD_PRESET)
                            .getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions());
            return;
        }
        if (client.level == null || client.player == null) return;
        if (editorOpenedAt != 0) {
            if (ticks - editorOpenedAt < 30) return;
            if (!(client.screen instanceof RoadPresetEditorScreen)) throw new AssertionError("Editor closed");
            var preset = RoadBuilderClientNetworking.selectedPreset().orElseThrow();
            if (RoadBuilderClientNetworking.presetContent(preset.id()).isEmpty()) return;
            capture(client, "editor.png");
            RoadBuilder.LOGGER.info("Client smoke test passed");
            client.stop();
            return;
        }
        if (client.screen != null) return;
        var graph = RoadBuilderClientNetworking.roadGraph(client.level.dimension());
        if (graph.isEmpty()) return;
        if (!sent) {
            var entries = RoadBuilderClientNetworking.presetCatalog().entries();
            if (entries.isEmpty()) return;
            var preset = entries.get(0);
            RoadBuilderClientNetworking.selectPreset(preset.id());
            var origin = client.player.blockPosition();
            double x = origin.getX() + 0.5;
            double y = origin.getY() - 1;
            double z = origin.getZ() + 5.5;
            sent = RoadBuilderClientNetworking.sendStraightRoadIntent(StraightRoadIntentC2SPacket.current(
                    REQUEST, client.level.dimension().location(), preset.id(), preset.revision(),
                    graph.get().revision(), x - 12, y, z, x + 12, y, z));
            if (!sent) throw new AssertionError("Road channel unavailable");
            return;
        }
        var result = RoadBuilderClientNetworking.placementResult(REQUEST);
        if (result.isEmpty()) return;
        if (result.get().resultCode() != PlacementResultCode.ACCEPTED) {
            throw new AssertionError("Placement rejected: " + result.get().resultCode());
        }
        if (graph.get().segments().isEmpty()) return;
        if (placedAt == 0) {
            placedAt = ticks;
            KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_B));
        } else if (ticks - placedAt >= 60) {
            if (!RoadBuilderClient.modeController().isActive()) throw new AssertionError("Builder mode inactive");
            capture(client, "roadbuilder.png");
            editorOpenedAt = ticks;
            client.setScreen(new RoadPresetEditorScreen(RoadBuilderClientNetworking.selectedPreset().orElseThrow().id()));
        }
    }

    private static void capture(Minecraft client, String filename) throws IOException {
        try (var image = Screenshot.takeScreenshot(client.getMainRenderTarget())) {
            image.writeToFile(Path.of(filename));
        }
    }
}
