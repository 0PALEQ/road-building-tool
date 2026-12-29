package com.cookiecraftmods.roadbuilder.networking;

import net.minecraft.server.level.ServerPlayer;

import java.util.function.BiConsumer;

public final class RoadServerTransport {
    private RoadServerTransport() { }

    public static <T extends RoadPacket> boolean registerGlobalReceiver(
            RoadPacketType<T> type, BiConsumer<T, ServerPlayer> receiver
    ) {
        return type.registerServerReceiver(receiver);
    }

    public static boolean canSend(ServerPlayer player, RoadPacketType<?> type) {
        return player.connection != null && type.canSend(player.connection.connection);
    }

    public static void send(ServerPlayer player, RoadPacket packet) {
        packet.packetType().send(player.connection.connection, packet);
    }
}
