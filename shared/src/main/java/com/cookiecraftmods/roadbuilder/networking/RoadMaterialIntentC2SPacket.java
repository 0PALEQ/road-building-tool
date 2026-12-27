package com.cookiecraftmods.roadbuilder.networking;

import com.cookiecraftmods.roadbuilder.compat.MinecraftIds;
import com.cookiecraftmods.roadbuilder.preset.RoadMaterialPalette;
import com.cookiecraftmods.roadbuilder.preset.RoadSurfaceRole;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

public record RoadMaterialIntentC2SPacket(RoadPacket intent, RoadMaterialPalette materials) implements RoadPacket {
    public static final RoadPacketType<RoadMaterialIntentC2SPacket> TYPE = RoadPacketType.create(
            MinecraftIds.id("roadbuilder", "road_material_intent_v1"), RoadMaterialIntentC2SPacket::read);

    public RoadMaterialIntentC2SPacket {
        if (!(intent instanceof StraightRoadIntentC2SPacket || intent instanceof RoadPathIntentC2SPacket
                || intent instanceof SegmentReplaceIntentC2SPacket replacement && replacement.lateralOffset() == 0)) {
            throw new IllegalArgumentException("unsupported material intent");
        }
        for (RoadSurfaceRole role : RoadSurfaceRole.values()) {
            materials.blockSetFor(role).forEach(id -> PacketValidation.requireBoundedId(id, "material"));
        }
    }

    @Override
    public void write(FriendlyByteBuf buffer) {
        RoadPresetPacketCodecs.writeIntent(buffer, intent);
        for (RoadSurfaceRole role : RoadSurfaceRole.values()) {
            List<ResourceLocation> blocks = materials.blockSetFor(role);
            buffer.writeByte(blocks.size());
            blocks.forEach(id -> PacketValidation.writeBoundedId(buffer, id));
        }
    }

    static RoadMaterialIntentC2SPacket read(FriendlyByteBuf buffer) {
        PacketValidation.requirePayloadSize(buffer, 16_384, "road material intent");
        RoadPacket intent = RoadPresetPacketCodecs.readIntent(buffer);
        RoadMaterialPalette materials = RoadMaterialPalette.DEFAULTS;
        for (RoadSurfaceRole role : RoadSurfaceRole.values()) {
            int count = buffer.readUnsignedByte();
            if (count < 1 || count > RoadMaterialPalette.MAX_BLOCKS) {
                throw new IllegalArgumentException("invalid material block count");
            }
            List<ResourceLocation> blocks = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                blocks.add(PacketValidation.readBoundedId(buffer, "material"));
            }
            materials = materials.withBlockSet(role, blocks);
        }
        PacketValidation.requireFullyRead(buffer, "road material intent");
        return new RoadMaterialIntentC2SPacket(intent, materials);
    }

    @Override
    public RoadPacketType<?> packetType() {
        return TYPE;
    }
}
