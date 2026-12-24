package com.cookiecraftmods.roadbuilder.networking;

import com.cookiecraftmods.roadbuilder.compat.MinecraftIds;
import net.minecraft.network.FriendlyByteBuf;

import java.util.Objects;
import java.util.UUID;

public record ClearanceDecisionC2SPacket(UUID requestId, UUID challenge, boolean confirmed) implements RoadPacket {
    public static final RoadPacketType<ClearanceDecisionC2SPacket> TYPE = RoadPacketType.create(
            MinecraftIds.id("roadbuilder", "clearance_decision_v1"), ClearanceDecisionC2SPacket::read);

    public ClearanceDecisionC2SPacket {
        Objects.requireNonNull(requestId);
        Objects.requireNonNull(challenge);
    }

    private static ClearanceDecisionC2SPacket read(FriendlyByteBuf buffer) {
        PacketValidation.requirePayloadSize(buffer, 34, "clearance");
        PacketValidation.requireProtocolVersion(buffer.readVarInt());
        var requestId = buffer.readUUID();
        var challenge = buffer.readUUID();
        int decision = buffer.readUnsignedByte();
        if (decision > 1) throw new IllegalArgumentException("invalid clearance decision");
        var packet = new ClearanceDecisionC2SPacket(requestId, challenge, decision == 1);
        PacketValidation.requireFullyRead(buffer, "clearance");
        return packet;
    }

    @Override public void write(FriendlyByteBuf buffer) {
        buffer.writeVarInt(PacketValidation.PROTOCOL_VERSION);
        buffer.writeUUID(requestId);
        buffer.writeUUID(challenge);
        buffer.writeBoolean(confirmed);
    }

    @Override public RoadPacketType<?> packetType() { return TYPE; }
}
