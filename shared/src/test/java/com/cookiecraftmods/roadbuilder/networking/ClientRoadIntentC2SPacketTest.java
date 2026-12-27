package com.cookiecraftmods.roadbuilder.networking;

import com.cookiecraftmods.roadbuilder.compat.MinecraftIds;

import com.cookiecraftmods.roadbuilder.geometry.RoadPoint;
import com.cookiecraftmods.roadbuilder.preset.RoadPreset;
import com.cookiecraftmods.roadbuilder.preset.RoadPresetTemplates;
import com.cookiecraftmods.roadbuilder.preset.RoadSurfaceRole;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class ClientRoadIntentC2SPacketTest {
    private static final ResourceLocation DIMENSION = MinecraftIds.id("minecraft", "overworld");
    private static final ResourceLocation PRESET = MinecraftIds.id("player_pack", "avenue");

    @Test
    void roundTripsLayoutWithEachConstructionAction() {
        RoadPreset preset = RoadPresetTemplates.blank();
        UUID request = UUID.randomUUID();
        List<RoadPacket> intents = List.of(
                StraightRoadIntentC2SPacket.current(request, DIMENSION, PRESET, preset.revision(),
                        5L, 0, 64, 0, 20, 64, 0),
                RoadPathIntentC2SPacket.current(request, DIMENSION, PRESET, preset.revision(), 5L,
                        RoadPathIntentC2SPacket.PathType.QUADRATIC,
                        List.of(new RoadPoint(0, 64, 0), new RoadPoint(10, 64, 5), new RoadPoint(20, 64, 0))),
                SegmentReplaceIntentC2SPacket.current(request, DIMENSION, UUID.randomUUID(), 5L,
                        PRESET, preset.revision()).withSunkenRoad(true));
        for (RoadPacket intent : intents) {
            var packet = new ClientRoadIntentC2SPacket(intent, preset);
            var buffer = PacketByteBufs.create();
            try {
                packet.write(buffer);
                var decoded = ClientRoadIntentC2SPacket.TYPE.read(buffer);
                assertEquals(packet, decoded);
                assertEquals(request, decoded.requestId());
                assertEquals(PRESET, decoded.presetId());
                assertEquals(0, buffer.readableBytes());
            } finally { buffer.release(); }
            var materials = preset.materialPalette().withBlockSet(RoadSurfaceRole.MARKING, List.of(
                    MinecraftIds.id("minecraft", "yellow_concrete"), MinecraftIds.id("minecraft", "gold_block")))
                    .withBlock(RoadSurfaceRole.RAILING, MinecraftIds.id("minecraft", "stone"));
            var override = new RoadMaterialIntentC2SPacket(intent, materials);
            var materialBuffer = PacketByteBufs.create();
            try {
                override.write(materialBuffer);
                assertEquals(override, RoadMaterialIntentC2SPacket.TYPE.read(materialBuffer));
                assertEquals(0, materialBuffer.readableBytes());
            } finally { materialBuffer.release(); }
        }
    }

    @Test
    void rejectsInvalidMaterialCountsAndTrailingData() {
        var intent = StraightRoadIntentC2SPacket.current(UUID.randomUUID(), DIMENSION, PRESET,
                1, 0, 64, 0, 20, 64, 0);
        var buffer = PacketByteBufs.create();
        try {
            for (int count : List.of(0, 17)) {
                buffer.clear();
                RoadPresetPacketCodecs.writeIntent(buffer, intent);
                buffer.writeByte(count);
                assertThrows(IllegalArgumentException.class, () -> RoadMaterialIntentC2SPacket.read(buffer));
            }
            buffer.clear();
            new RoadMaterialIntentC2SPacket(intent, RoadPresetTemplates.blank().materialPalette()).write(buffer);
            buffer.writeByte(0);
            assertThrows(IllegalArgumentException.class, () -> RoadMaterialIntentC2SPacket.read(buffer));
        } finally { buffer.release(); }
    }

    @Test
    void rejectsMismatchedRevision() {
        var intent = StraightRoadIntentC2SPacket.current(UUID.randomUUID(), DIMENSION, PRESET,
                99, 0, 64, 0, 20, 64, 0);
        assertThrows(IllegalArgumentException.class,
                () -> new ClientRoadIntentC2SPacket(intent, RoadPresetTemplates.blank()));
    }

    @Test
    void rejectsOversizedAndTrailingPayloads() {
        var oversized = PacketByteBufs.create();
        try {
            oversized.writeZero(ClientRoadIntentC2SPacket.MAX_PAYLOAD_BYTES + 1);
            assertThrows(IllegalArgumentException.class, () -> new ClientRoadIntentC2SPacket(oversized));
        } finally { oversized.release(); }
        var buffer = PacketByteBufs.create();
        try {
            var preset = RoadPresetTemplates.blank();
            new ClientRoadIntentC2SPacket(StraightRoadIntentC2SPacket.current(UUID.randomUUID(), DIMENSION,
                    PRESET, preset.revision(), 0, 64, 0, 20, 64, 0), preset).write(buffer);
            buffer.writeByte(0);
            assertThrows(IllegalArgumentException.class, () -> new ClientRoadIntentC2SPacket(buffer));
        } finally { buffer.release(); }
    }
}
