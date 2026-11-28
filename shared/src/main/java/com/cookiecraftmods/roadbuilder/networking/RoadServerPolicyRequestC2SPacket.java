package com.cookiecraftmods.roadbuilder.networking;

import com.cookiecraftmods.roadbuilder.compat.MinecraftIds;
import com.cookiecraftmods.roadbuilder.config.RoadBuilderServerPolicy;
import net.minecraft.network.FriendlyByteBuf;

import java.util.Objects;
import java.util.UUID;

public record RoadServerPolicyRequestC2SPacket(int protocolVersion, UUID requestId, Change change)
        implements RoadPacket {
    public static final RoadPacketType<RoadServerPolicyRequestC2SPacket> TYPE = RoadPacketType.create(
            MinecraftIds.id("roadbuilder", "server_policy_request_v1"), RoadServerPolicyRequestC2SPacket::new);

    public RoadServerPolicyRequestC2SPacket {
        PacketValidation.requireProtocolVersion(protocolVersion);
        Objects.requireNonNull(requestId, "requestId");
    }

    private RoadServerPolicyRequestC2SPacket(FriendlyByteBuf buffer) {
        this(buffer.readVarInt(), buffer.readUUID(), buffer.readBoolean()
                ? new Change(RoadServerPolicyPacketCodec.read(buffer), RoadServerPolicyPacketCodec.read(buffer))
                : null);
        PacketValidation.requireFullyRead(buffer, "server policy request");
    }

    public static RoadServerPolicyRequestC2SPacket load(UUID requestId) {
        return new RoadServerPolicyRequestC2SPacket(PacketValidation.PROTOCOL_VERSION, requestId, null);
    }

    public static RoadServerPolicyRequestC2SPacket save(
            UUID requestId, RoadBuilderServerPolicy expected, RoadBuilderServerPolicy proposed
    ) {
        return new RoadServerPolicyRequestC2SPacket(
                PacketValidation.PROTOCOL_VERSION, requestId, new Change(expected, proposed));
    }

    @Override
    public void write(FriendlyByteBuf buffer) {
        buffer.writeVarInt(protocolVersion);
        buffer.writeUUID(requestId);
        buffer.writeBoolean(change != null);
        if (change != null) {
            RoadServerPolicyPacketCodec.write(buffer, change.expected());
            RoadServerPolicyPacketCodec.write(buffer, change.proposed());
        }
    }

    @Override
    public RoadPacketType<?> packetType() {
        return TYPE;
    }

    public record Change(RoadBuilderServerPolicy expected, RoadBuilderServerPolicy proposed) {
        public Change {
            Objects.requireNonNull(expected, "expected");
            Objects.requireNonNull(proposed, "proposed");
        }
    }
}
