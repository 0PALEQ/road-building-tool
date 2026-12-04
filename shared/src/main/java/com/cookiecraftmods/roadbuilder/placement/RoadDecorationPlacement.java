package com.cookiecraftmods.roadbuilder.placement;

import com.cookiecraftmods.roadbuilder.geometry.RoadPoint;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

final class RoadDecorationPlacement {
    private final Map<BlockPos, BlockState> road = new HashMap<>();
    private final Set<BlockPos> surface;
    private final PlacementBlockWorld world;
    private final Predicate<BlockPos> existingRoad;

    RoadDecorationPlacement(BlockPlacementPlan plan, BlockPlacementPlan surface,
            PlacementBlockWorld world, Predicate<BlockPos> existingRoad) {
        plan.blocks().forEach(block -> road.put(block.position(), block.targetState()));
        this.surface = BlockPositionSets.nonAirTargets(surface);
        this.world = world;
        this.existingRoad = existingRoad;
    }

    static BlockPos approximateGround(RoadPoint point) {
        return BlockPos.containing(point.x(), Math.rint(point.y() * 2) / 2 + 0.5, point.z());
    }

    boolean isSurface(BlockPos position) {
        return surface.contains(position);
    }

    BlockState plannedState(BlockPos position) {
        return road.get(position);
    }

    BlockState resultingState(BlockPos position) {
        BlockState state = road.get(position);
        return state == null ? world.blockState(position) : state;
    }

    RoadDecoration place(BlockPos ground, List<PlannedBlock> template, Rotation rotation,
            Set<BlockPos> replaceable) {
        BlockPos base = ground.above();
        List<PlannedBlock> blocks = new ArrayList<>(template.size());
        for (PlannedBlock block : template) {
            BlockPos position = base.offset(block.position().rotate(rotation));
            if (!hasRoom(position, replaceable)) {
                return null;
            }
            blocks.add(new PlannedBlock(position, block.targetState().rotate(rotation)));
        }
        return new RoadDecoration(ground, blocks);
    }

    private boolean hasRoom(BlockPos position, Set<BlockPos> replaceable) {
        if (position.getY() < world.minimumBuildHeight() || position.getY() >= world.maximumBuildHeight()
                || existingRoad.test(position) || world.hasBlockEntity(position)) {
            return false;
        }
        BlockState state = road.get(position);
        if (state != null) {
            return state.isAir() || replaceable.contains(position);
        }
        state = world.blockState(position);
        return state.isAir() || (state.canBeReplaced() && state.getFluidState().isEmpty()
                && !(world instanceof MaterializationRebuildWorld materialized
                && materialized.isRoadDecoration(position)));
    }
}
