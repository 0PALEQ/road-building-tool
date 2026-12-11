package com.cookiecraftmods.roadbuilder.placement;

import net.minecraft.core.BlockPos;

import java.util.List;
import java.util.Objects;

public record MaterializationPartition(
        PlacementOperationId operationId,
        RoadMaterializationOwner owner,
        List<BlockPos> positions,
        List<BlockPos> removedPositions
) {
    public MaterializationPartition(
            PlacementOperationId operationId, RoadMaterializationOwner owner, List<BlockPos> positions
    ) {
        this(operationId, owner, positions, List.of());
    }

    public MaterializationPartition {
        Objects.requireNonNull(operationId, "operationId");
        Objects.requireNonNull(owner, "owner");
        positions = List.copyOf(Objects.requireNonNull(positions, "positions"));
        removedPositions = List.copyOf(Objects.requireNonNull(removedPositions, "removedPositions"));
        if (positions.isEmpty() && removedPositions.isEmpty()) {
            throw new IllegalArgumentException("a materialization partition cannot be empty");
        }
    }
}
