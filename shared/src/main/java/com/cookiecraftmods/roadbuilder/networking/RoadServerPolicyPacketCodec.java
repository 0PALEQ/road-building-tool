package com.cookiecraftmods.roadbuilder.networking;

import com.cookiecraftmods.roadbuilder.config.RoadBuilderServerPolicy;
import com.cookiecraftmods.roadbuilder.placement.ConstructionLimits;
import com.cookiecraftmods.roadbuilder.preset.TrafficHandedness;
import net.minecraft.network.FriendlyByteBuf;

final class RoadServerPolicyPacketCodec {
    private RoadServerPolicyPacketCodec() {
    }

    static RoadBuilderServerPolicy read(FriendlyByteBuf buffer) {
        return new RoadBuilderServerPolicy(
                buffer.readVarInt(),
                new ConstructionLimits(
                        buffer.readDouble(),
                        buffer.readVarInt(),
                        buffer.readVarInt(),
                        buffer.readVarInt(),
                        buffer.readDouble(),
                        buffer.readVarInt()
                ),
                buffer.readVarInt(),
                buffer.readVarInt(),
                buffer.readEnum(TrafficHandedness.class),
                buffer.readBoolean()
        );
    }

    static void write(FriendlyByteBuf buffer, RoadBuilderServerPolicy policy) {
        ConstructionLimits limits = policy.constructionLimits();
        buffer.writeVarInt(policy.schemaVersion());
        buffer.writeDouble(limits.maximumDistance());
        buffer.writeVarInt(limits.maximumAffectedBlocks());
        buffer.writeVarInt(limits.maximumTouchedChunks());
        buffer.writeVarInt(limits.maximumPlanningCandidates());
        buffer.writeDouble(limits.maximumGrade());
        buffer.writeVarInt(limits.minimumRoadTypeLength());
        buffer.writeVarInt(policy.transitionsPerTick());
        buffer.writeVarInt(policy.forceRestorePermissionLevel());
        buffer.writeEnum(policy.trafficHandedness());
        buffer.writeBoolean(policy.durableJournalRequired());
    }
}
