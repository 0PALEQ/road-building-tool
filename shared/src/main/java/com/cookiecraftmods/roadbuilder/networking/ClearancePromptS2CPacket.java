package com.cookiecraftmods.roadbuilder.networking;

import com.cookiecraftmods.roadbuilder.compat.MinecraftIds;
import net.minecraft.network.FriendlyByteBuf;

import java.util.Objects;
import java.util.UUID;

public record ClearancePromptS2CPacket(UUID requestId, UUID challenge, int count) implements RoadPacket {
    public static final RoadPacketType<ClearancePromptS2CPacket> TYPE = RoadPacketType.create(
            MinecraftIds.id("roadbuilder", "clearance_prompt_v1"), ClearancePromptS2CPacket::read);

    public ClearancePromptS2CPacket {
        Objects.requireNonNull(requestId);
        Objects.requireNonNull(challenge);
        if (count < 1) throw new IllegalArgumentException("empty clearance prompt");
    }

    private static ClearancePromptS2CPacket read(FriendlyByteBuf buffer) {
        PacketValidation.requirePayloadSize(buffer, 38, "clearance");
        PacketValidation.requireProtocolVersion(buffer.readVarInt());
        var packet = new ClearancePromptS2CPacket(buffer.readUUID(), buffer.readUUID(), buffer.readVarInt());
        PacketValidation.requireFullyRead(buffer, "clearance");
        return packet;
    }

    @Override public void write(FriendlyByteBuf buffer) {
        buffer.writeVarInt(PacketValidation.PROTOCOL_VERSION);
        buffer.writeUUID(requestId);
        buffer.writeUUID(challenge);
        buffer.writeVarInt(count);
    }

    @Override public RoadPacketType<?> packetType() { return TYPE; }
}
