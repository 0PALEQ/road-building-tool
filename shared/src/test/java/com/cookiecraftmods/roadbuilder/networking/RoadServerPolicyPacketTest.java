package com.cookiecraftmods.roadbuilder.networking;

import com.cookiecraftmods.roadbuilder.config.RoadBuilderServerPolicy;
import com.cookiecraftmods.roadbuilder.placement.ConstructionLimits;
import com.cookiecraftmods.roadbuilder.preset.TrafficHandedness;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RoadServerPolicyPacketTest {
    private static final UUID REQUEST_ID = new UUID(0, 1);
    private static final RoadBuilderServerPolicy PROPOSED = new RoadBuilderServerPolicy(
            RoadBuilderServerPolicy.CURRENT_SCHEMA_VERSION, new ConstructionLimits(768.25, 90_000, 128, 180_000, 0.75, 27),
            1024, 3, TrafficHandedness.LHT, false);

    @Test
    void loadAndSaveRequestsRoundTrip() {
        assertRoundTrip(RoadServerPolicyRequestC2SPacket.TYPE, RoadServerPolicyRequestC2SPacket.load(REQUEST_ID));
        assertRoundTrip(RoadServerPolicyRequestC2SPacket.TYPE, RoadServerPolicyRequestC2SPacket.save(
                REQUEST_ID, RoadBuilderServerPolicy.DEFAULTS, PROPOSED));
    }

    @Test
    void responseCodesRoundTripWithOnlySuccessfulResponsesCarryingPolicy() {
        for (var code : RoadServerPolicyResultS2CPacket.Code.values()) {
            var result = RoadServerPolicyResultS2CPacket.current(REQUEST_ID, code, code.hasPolicy() ? PROPOSED : null);
            assertRoundTrip(RoadServerPolicyResultS2CPacket.TYPE, result);
        }
    }

    private static <T extends RoadPacket> void assertRoundTrip(RoadPacketType<T> type, T packet) {
        var buffer = PacketByteBufs.create();
        try {
            packet.write(buffer);
            assertEquals(packet, type.read(buffer));
            assertEquals(0, buffer.readableBytes());
        } finally {
            buffer.release();
        }
    }
}
