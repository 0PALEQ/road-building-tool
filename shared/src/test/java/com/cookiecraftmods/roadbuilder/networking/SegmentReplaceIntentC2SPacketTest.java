package com.cookiecraftmods.roadbuilder.networking;

import com.cookiecraftmods.roadbuilder.compat.MinecraftIds;
import com.cookiecraftmods.roadbuilder.network.RoadDecorationSpacing;
import com.cookiecraftmods.roadbuilder.network.RoadStructureSettings;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SegmentReplaceIntentC2SPacketTest {
    @Test
    void roundTripsBoundedReplacementIntent() {
        SegmentReplaceIntentC2SPacket packet =
                SegmentReplaceIntentC2SPacket.current(
                        new UUID(1, 2),
                        MinecraftIds.id("test", "d".repeat(105)),
                        new UUID(3, 4),
                        19,
                        MinecraftIds.id("test", "p".repeat(104)),
                        2
                );
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            packet.write(buffer);
            assertEquals(packet, new SegmentReplaceIntentC2SPacket(buffer));
            assertEquals(0, buffer.readableBytes());

            var sunken = packet.withStructure(RoadStructureSettings.legacy(true)
                    .withDecorations(true, new RoadDecorationSpacing(4096, 4096)));
            sunken.write(buffer);
            assertEquals(SegmentReplaceIntentC2SPacket.MAX_PAYLOAD_BYTES, buffer.readableBytes());
            assertEquals(sunken, new SegmentReplaceIntentC2SPacket(buffer));
            assertEquals(0, buffer.readableBytes());

            var offset = sunken.withLateralOffset(-256);
            assertEquals(SegmentReplaceIntentC2SPacket.OFFSET_TYPE, offset.packetType());
            offset.write(buffer);
            assertEquals(offset, SegmentReplaceIntentC2SPacket.OFFSET_TYPE.read(buffer));
            assertEquals(0, buffer.readableBytes());
        } finally {
            buffer.release();
        }
    }
}
