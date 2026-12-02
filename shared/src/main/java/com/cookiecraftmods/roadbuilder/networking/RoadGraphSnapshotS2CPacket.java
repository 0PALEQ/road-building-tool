package com.cookiecraftmods.roadbuilder.networking;

import com.cookiecraftmods.roadbuilder.compat.MinecraftIds;

import com.cookiecraftmods.roadbuilder.network.RoadGraphSnapshot;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;

import java.util.Objects;

public record RoadGraphSnapshotS2CPacket(
        int protocolVersion,
        RoadGraphSnapshot snapshot
) implements RoadPacket {
    public static final int CURRENT_PROTOCOL_VERSION = PacketValidation.PROTOCOL_VERSION;
    public static final int MAX_PAYLOAD_BYTES = 1_048_576;
    // A snapshot transfer uses a single byte array and int-sized wire lengths.
    public static final int MAX_TRANSFER_BYTES = Integer.MAX_VALUE - 8;

    public static final RoadPacketType<RoadGraphSnapshotS2CPacket> TYPE = RoadPacketType.create(
            MinecraftIds.id("roadbuilder", "road_graph_snapshot_v2"),
            RoadGraphSnapshotS2CPacket::new
    );

    public RoadGraphSnapshotS2CPacket {
        PacketValidation.requireProtocolVersion(protocolVersion);
        RoadGraphPacketCodecs.validateSnapshot(Objects.requireNonNull(snapshot, "snapshot"));
    }

    public RoadGraphSnapshotS2CPacket(FriendlyByteBuf buffer) {
        this(decode(buffer));
    }

    public static RoadGraphSnapshotS2CPacket current(RoadGraphSnapshot snapshot) {
        return new RoadGraphSnapshotS2CPacket(CURRENT_PROTOCOL_VERSION, snapshot);
    }

    public byte[] encode() {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer(256, MAX_TRANSFER_BYTES));
        try {
            write(buffer);
            byte[] encoded = new byte[buffer.readableBytes()];
            buffer.readBytes(encoded);
            return encoded;
        } finally {
            buffer.release();
        }
    }

    public static RoadGraphSnapshotS2CPacket decode(byte[] encoded) {
        Objects.requireNonNull(encoded, "encoded");
        if (encoded.length > MAX_TRANSFER_BYTES) {
            throw new IllegalArgumentException(
                    "road graph snapshot payload exceeds limit"
            );
        }
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.wrappedBuffer(encoded));
        try {
            return new RoadGraphSnapshotS2CPacket(decode(buffer, MAX_TRANSFER_BYTES));
        } finally {
            buffer.release();
        }
    }

    @Override
    public void write(FriendlyByteBuf buffer) {
        Objects.requireNonNull(buffer, "buffer");
        buffer.writeVarInt(protocolVersion);
        RoadGraphPacketCodecs.writeSnapshot(buffer, snapshot);
    }

    @Override
    public RoadPacketType<?> packetType() {
        return TYPE;
    }

    private RoadGraphSnapshotS2CPacket(WireFields fields) {
        this(fields.protocolVersion(), fields.snapshot());
    }

    private static WireFields decode(FriendlyByteBuf buffer) {
        return decode(buffer, MAX_PAYLOAD_BYTES);
    }

    private static WireFields decode(FriendlyByteBuf buffer, int maximumBytes) {
        PacketValidation.requirePayloadSize(buffer, maximumBytes, "road graph snapshot");
        WireFields fields = new WireFields(
                buffer.readVarInt(),
                RoadGraphPacketCodecs.readSnapshot(buffer)
        );
        PacketValidation.requireFullyRead(buffer, "road graph snapshot");
        return fields;
    }

    private record WireFields(int protocolVersion, RoadGraphSnapshot snapshot) {
    }
}
