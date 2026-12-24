package com.cookiecraftmods.roadbuilder.networking;

import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ClearancePacketTest {
    @Test void promptAndDecisionContainOnlyRequestChallengeAndCountOrChoice() {
        var request = UUID.randomUUID();
        var challenge = UUID.randomUUID();
        var prompt = new ClearancePromptS2CPacket(request, challenge, 4096);
        var buffer = PacketByteBufs.create();
        prompt.write(buffer);
        assertEquals(35, buffer.readableBytes());
        assertEquals(prompt, ClearancePromptS2CPacket.TYPE.read(buffer));
        assertThrows(IllegalArgumentException.class, () -> new ClearancePromptS2CPacket(request, challenge, 0));
        for (boolean confirmed : new boolean[]{true, false}) {
            var decision = new ClearanceDecisionC2SPacket(request, challenge, confirmed);
            buffer.clear();
            decision.write(buffer);
            assertEquals(34, buffer.readableBytes());
            assertEquals(decision, ClearanceDecisionC2SPacket.TYPE.read(buffer));
            buffer.clear();
            decision.write(buffer);
            buffer.setByte(buffer.writerIndex() - 1, 2);
            assertThrows(RuntimeException.class, () -> ClearanceDecisionC2SPacket.TYPE.read(buffer));
            buffer.clear();
            decision.write(buffer);
            buffer.writeBoolean(true);
            // Fabric 1.20 wraps decoder failures in a RuntimeException.
            assertThrows(RuntimeException.class, () -> ClearanceDecisionC2SPacket.TYPE.read(buffer));
        }
    }
}
