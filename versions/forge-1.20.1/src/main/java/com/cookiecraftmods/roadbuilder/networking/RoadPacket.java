package com.cookiecraftmods.roadbuilder.networking;

import net.minecraft.network.FriendlyByteBuf;

public interface RoadPacket {
    RoadPacketType<?> packetType();
    void write(FriendlyByteBuf buffer);
}
