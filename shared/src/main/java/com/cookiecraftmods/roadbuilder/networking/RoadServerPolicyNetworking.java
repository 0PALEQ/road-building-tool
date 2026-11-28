package com.cookiecraftmods.roadbuilder.networking;

import com.cookiecraftmods.roadbuilder.RoadBuilder;
import com.cookiecraftmods.roadbuilder.compat.ServerOperatorPermissions;
import com.cookiecraftmods.roadbuilder.config.RoadBuilderServerPolicy;
import com.cookiecraftmods.roadbuilder.config.RoadBuilderServerPolicyLoader;
import com.cookiecraftmods.roadbuilder.networking.RoadServerPolicyResultS2CPacket.Code;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;

final class RoadServerPolicyNetworking {
    private static final int CONFIG_OPERATOR_LEVEL = 2;

    private RoadServerPolicyNetworking() {
    }

    static void receive(RoadServerPolicyRequestC2SPacket packet, ServerPlayer player) {
        if (RoadServerTransport.canSend(player, RoadServerPolicyResultS2CPacket.TYPE)) {
            RoadServerTransport.send(player, handle(packet, player));
        }
    }

    private static RoadServerPolicyResultS2CPacket handle(RoadServerPolicyRequestC2SPacket packet, ServerPlayer player) {
        if (!ServerOperatorPermissions.hasLevel(player, CONFIG_OPERATOR_LEVEL)) {
            return RoadServerPolicyResultS2CPacket.current(packet.requestId(), Code.NOT_AUTHORIZED, null);
        }
        var change = packet.change();
        try {
            if (change == null) {
                return RoadServerPolicyResultS2CPacket.current(
                        packet.requestId(), Code.LOADED, RoadBuilderServerPolicyLoader.readConfigured());
            }
            RoadBuilderServerPolicy saved = RoadBuilderServerPolicyLoader
                    .updateConfigured(change.expected(), change.proposed()).orElse(null);
            if (saved != null) {
                RoadBuilderServerNetworking.applyRoadTypeLength(saved);
            }
            return RoadServerPolicyResultS2CPacket.current(
                    packet.requestId(), saved == null ? Code.STALE : Code.SAVED, saved);
        } catch (IOException | RuntimeException failure) {
            RoadBuilder.LOGGER.warn("Could not {} Road Builder server configuration",
                    change == null ? "read" : "save", failure);
            return RoadServerPolicyResultS2CPacket.current(
                    packet.requestId(), change == null ? Code.READ_FAILED : Code.SAVE_FAILED, null);
        }
    }
}
