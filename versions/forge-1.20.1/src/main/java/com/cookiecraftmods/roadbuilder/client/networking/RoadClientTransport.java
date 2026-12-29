package com.cookiecraftmods.roadbuilder.client.networking;

import com.cookiecraftmods.roadbuilder.networking.RoadPacket;
import com.cookiecraftmods.roadbuilder.networking.RoadPacketType;
import net.minecraft.client.Minecraft;

import java.util.function.Consumer;

public final class RoadClientTransport {
    private RoadClientTransport() { }

    public static <T extends RoadPacket> boolean registerGlobalReceiver(
            RoadPacketType<T> type, Consumer<T> receiver
    ) {
        return type.registerClientReceiver(receiver);
    }

    public static boolean canSend(RoadPacketType<?> type) {
        var listener = Minecraft.getInstance().getConnection();
        return listener != null && type.canSend(listener.getConnection());
    }

    public static void send(RoadPacket packet) {
        var listener = Minecraft.getInstance().getConnection();
        if (listener != null) packet.packetType().send(listener.getConnection(), packet);
    }
}
