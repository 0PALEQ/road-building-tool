package com.cookiecraftmods.roadbuilder.networking;

import com.cookiecraftmods.roadbuilder.compat.MinecraftIds;
import com.cookiecraftmods.roadbuilder.config.RoadBuilderServerPolicy;
import net.minecraft.network.FriendlyByteBuf;

import java.util.Objects;
import java.util.UUID;

public record RoadServerPolicyResultS2CPacket(
        int protocolVersion, UUID requestId, Code code, RoadBuilderServerPolicy policy
) implements RoadPacket {
    public static final RoadPacketType<RoadServerPolicyResultS2CPacket> TYPE = RoadPacketType.create(
            MinecraftIds.id("roadbuilder", "server_policy_result_v2"), RoadServerPolicyResultS2CPacket::new);

    public RoadServerPolicyResultS2CPacket {
        PacketValidation.requireProtocolVersion(protocolVersion);
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(code, "code");
        if (code.hasPolicy() != (policy != null)) {
            throw new IllegalArgumentException("server policy payload does not match result code");
        }
    }

    private RoadServerPolicyResultS2CPacket(FriendlyByteBuf buffer) {
        this(buffer.readVarInt(), buffer.readUUID(), buffer.readEnum(Code.class), buffer);
        PacketValidation.requireFullyRead(buffer, "server policy result");
    }

    private RoadServerPolicyResultS2CPacket(int protocolVersion, UUID requestId, Code code, FriendlyByteBuf buffer) {
        this(protocolVersion, requestId, code, code.hasPolicy() ? RoadServerPolicyPacketCodec.read(buffer) : null);
    }

    static RoadServerPolicyResultS2CPacket current(UUID requestId, Code code, RoadBuilderServerPolicy policy) {
        return new RoadServerPolicyResultS2CPacket(PacketValidation.PROTOCOL_VERSION, requestId, code, policy);
    }

    @Override
    public void write(FriendlyByteBuf buffer) {
        buffer.writeVarInt(protocolVersion);
        buffer.writeUUID(requestId);
        buffer.writeEnum(code);
        if (policy != null) {
            RoadServerPolicyPacketCodec.write(buffer, policy);
        }
    }

    @Override
    public RoadPacketType<?> packetType() {
        return TYPE;
    }

    public enum Code {
        LOADED,
        SAVED,
        NOT_AUTHORIZED,
        READ_FAILED,
        SAVE_FAILED,
        STALE;

        boolean hasPolicy() {
            return this == LOADED || this == SAVED;
        }
    }
}
