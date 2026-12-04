package com.cookiecraftmods.roadbuilder.placement;

import net.minecraft.core.BlockPos;

import java.util.List;

record RoadDecoration(BlockPos ground, List<PlannedBlock> blocks) {
    boolean isTree() {
        BlockPos base = ground.above();
        return blocks.stream().anyMatch(block ->
                block.position().equals(base) && MedianTreePlanner.isTrunk(block.targetState().getBlock()));
    }
}
