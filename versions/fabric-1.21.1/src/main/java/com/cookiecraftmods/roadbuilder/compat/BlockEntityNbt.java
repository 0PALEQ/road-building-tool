package com.cookiecraftmods.roadbuilder.compat;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;

public final class BlockEntityNbt {
    private BlockEntityNbt() {
    }

    public static CompoundTag saveData(BlockEntity entity, ServerLevel level) {
        return entity.saveWithoutMetadata(level.registryAccess());
    }
}
