package com.cookiecraftmods.roadbuilder.placement;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.properties.SlabType;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

public final class SunkenRoadPlanner {
    private static final int[][] DIRECTIONS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    static Set<BlockPos> surfacePositions(BlockPlacementPlan surface,
            List<RoadStructurePlanner.StructureSpan> spans) {
        if (spans.stream().noneMatch(RoadStructurePlanner.StructureSpan::sunkenRoad)) return Set.of();
        Map<Column, List<BlockPos>> columns = new HashMap<>();
        for (PlannedBlock block : surface.blocks()) {
            if (!block.targetState().isAir()) {
                columns.computeIfAbsent(Column.of(block.position()), key -> new ArrayList<>())
                        .add(block.position());
            }
        }
        Set<BlockPos> result = new HashSet<>();
        for (var span : spans) {
            if (!span.sunkenRoad()) continue;
            var geometry = span.geometry();
            double length = geometry.length();
            for (double distance = 0; distance <= length + 0.5; distance += 0.5) {
                var sample = geometry.sample(Math.min(distance, length));
                for (double lateral = -span.roadWidth() / 2.0 - 0.5;
                        lateral <= span.roadWidth() / 2.0 + 0.5; lateral += 0.5) {
                    var point = sample.offsetLaterally(lateral).position();
                    var column = new Column((int) Math.floor(point.x()), (int) Math.floor(point.z()));
                    for (BlockPos position : columns.getOrDefault(column, List.of())) {
                        if (Math.abs(position.getY() - point.y()) <= 2) result.add(position);
                    }
                }
            }
        }
        return result;
    }

    public BlockPlanResult excavate(BlockPlacementPlan structures, Set<BlockPos> surfaces,
            PlacementBlockWorld world, Predicate<BlockPos> existingRoad, int maximumBlocks) {
        return excavate(structures, surfaces, Set.of(), world, existingRoad, maximumBlocks);
    }

    public BlockPlanResult excavate(BlockPlacementPlan structures, Set<BlockPos> surfaces,
            Set<BlockPos> retainingWalls, PlacementBlockWorld world,
            Predicate<BlockPos> existingRoad, int maximumBlocks) {
        if (surfaces.isEmpty()) return new BlockPlanResult.Success(structures);
        Map<BlockPos, PlannedBlock> targets = new LinkedHashMap<>();
        structures.blocks().forEach(block -> targets.put(block.position(), block));
        Map<Column, Integer> floors = new HashMap<>();
        Map<Column, Integer> streetLevels = new HashMap<>();
        ArrayDeque<BlockPos> pending = new ArrayDeque<>();
        for (BlockPos position : surfaces) {
            offer(position, floors, pending);
            streetLevels.merge(Column.of(position), position.getY(), Math::max);
        }
        Set<Column> retainedColumns = new HashSet<>();
        retainingWalls.forEach(position -> retainedColumns.add(Column.of(position)));
        List<BlockPos> excavation = new ArrayList<>();
        var wallMaterial = RoadStructureMaterialSet.standard().retainingWall().getBlock();

        while (!pending.isEmpty()) {
            BlockPos floor = pending.removeFirst();
            Column column = Column.of(floor);
            if (floor.getY() != floors.get(column)) continue;
            excavation.clear();
            boolean cutTerrain = false;
            boolean blockedSlope = false;
            boolean coveredRoad = false;
            Integer streetLevel = streetLevels.get(column);
            boolean roadColumn = streetLevel != null;
            int floorY = floor.getY();
            int highest = world.highestBlockY(floor.getX(), floor.getZ());
            int wallTop = floorY;
            if (roadColumn && world.blockState(floor).is(wallMaterial) && existingRoad.test(floor)) {
                var materialized = world instanceof MaterializationRebuildWorld view ? view : null;
                for (int[] direction : DIRECTIONS) {
                    BlockPos neighbor = floor.offset(direction[0], 0, direction[1]);
                    var neighborState = world.blockState(neighbor);
                    if ((neighborState.blocksMotion() || neighborState.getBlock() instanceof SlabBlock)
                            && !neighborState.is(wallMaterial)
                            && existingRoad.test(neighbor) && world.blockState(neighbor.above()).isAir()) {
                        // Open a short roadside wall where the new pavement meets the old lane.
                        // A taller solid stack could carry another road and remains protected.
                        int limit = floorY + RoadTunnelPlanner.FREE_HEIGHT;
                        boolean tunnelOpening = materialized != null && materialized.isTunnelWallOpening(floor, neighbor);
                        int y = floorY + 1;
                        for (; y <= highest && y <= limit; y++) {
                            BlockPos wall = floor.above(y - floorY);
                            if (!world.blockState(wall).is(wallMaterial) || !existingRoad.test(wall)
                                    || (tunnelOpening && !materialized.sharesRoadMaterialization(floor, wall))) break;
                        }
                        if (tunnelOpening || y <= limit || y > highest) wallTop = y - 1;
                        break;
                    }
                }
            }
            for (int y = floorY + 1; y <= highest; y++) {
                BlockPos position = new BlockPos(floor.getX(), y, floor.getZ());
                var state = world.blockState(position);
                if (state.isAir()) continue;
                if (roadColumn && y - floorY <= RoadOverpassPlanner.MINIMUM_FREE_HEIGHT
                        && world instanceof MaterializationRebuildWorld materialized
                        && materialized.canRelocatePier(position)) continue;
                PlannedBlock planned = targets.get(position);
                if (roadColumn && y == floorY + 1 && planned == null
                        && RoadClearancePlanner.keepsSupportedBanner(state, targets.get(floor))) {
                    continue;
                }
                // Junction rebuilding already plans which old surface blocks to
                // keep or clear, including slab companions above the new floor.
                // Protect other roads without rejecting those explicit changes.
                boolean protectedRoad = planned == null && y > wallTop && existingRoad.test(position);
                if (protectedRoad && roadColumn && world instanceof MaterializationRebuildWorld materialized
                        && (RoadStructurePlanner.isVegetation(state) || materialized.hasConflictingRoadLayer(position, state))
                        && !materialized.isMaterializedRoadPosition(position)) {
                    // A reserved approach can still be occupied by vegetation or by terrain that replaced an old road.
                    protectedRoad = false;
                }
                // Only the final, authorized plan can request removal. Never widen a side slope for it.
                boolean blockEntity = roadColumn ? world.hasProtectedBlockEntity(position, state)
                        && world.blockEntityClearance() == null
                        : state.hasBlockEntity() || world.hasBlockEntity(position);
                boolean fluid = !state.getFluidState().isEmpty();
                if (protectedRoad && roadColumn && !blockEntity && !fluid
                        && world instanceof MaterializationRebuildWorld materialized
                        && materialized.recoverLegacyJunctionSurface(position, state)) {
                    protectedRoad = false;
                }
                if (protectedRoad || blockEntity || fluid) {
                    if (!roadColumn) {
                        // The side slope can end here. Keep the entire blocked column intact.
                        blockedSlope = true;
                        break;
                    }
                    if (protectedRoad && !blockEntity && !fluid && y == floorY + 1
                            && world instanceof MaterializationRebuildWorld materialized
                            && materialized.canKeepJunctionShoulder(floor, position)) {
                        // Keep the higher shoulder on the shared approach and check the rest of the column.
                        continue;
                    }
                    if (protectedRoad && !blockEntity && !fluid && y == floorY + 1
                            && state.getBlock() instanceof SlabBlock && state.getValue(SlabBlock.TYPE) == SlabType.BOTTOM
                            && world.blockState(floor).blocksMotion()) {
                        // Keep the existing half-block road step and check the space above it.
                        continue;
                    }
                    if (protectedRoad && state.blocksMotion()
                            && y - floorY > RoadOverpassPlanner.MINIMUM_FREE_HEIGHT) {
                        // A protected roof or deck can stay over a road with enough headroom.
                        coveredRoad = true;
                        break;
                    }
                    com.cookiecraftmods.roadbuilder.RoadBuilder.LOGGER.warn(
                            "Rejected sunken-road excavation: floor={}, position={}, state={}, protectedRoad={}, blockEntity={}, fluid={}",
                            floor.toShortString(), position.toShortString(), state, protectedRoad, blockEntity, fluid);
                    return new BlockPlanResult.Failure(BlockPlanFailureCode.EXCAVATION_OBSTRUCTED);
                }
                if (planned != null && !planned.targetState().isAir()) continue;
                cutTerrain |= RoadTunnelPlanner.isTerrain(state);
                excavation.add(position);
            }
            if (blockedSlope) continue;
            for (BlockPos position : excavation) {
                targets.put(position, new PlannedBlock(position, Blocks.AIR.defaultBlockState()));
            }
            if (targets.size() > maximumBlocks) {
                return new BlockPlanResult.Failure(BlockPlanFailureCode.BLOCK_LIMIT_EXCEEDED);
            }
            if (!cutTerrain || coveredRoad) continue;
            for (int[] direction : DIRECTIONS) {
                // Leave one block of level ground before the cut starts stepping up.
                int nextY = roadColumn ? streetLevel : floorY + 1;
                BlockPos next = new BlockPos(floor.getX() + direction[0], nextY, floor.getZ() + direction[1]);
                if (streetLevels.containsKey(Column.of(next)) || retainedColumns.contains(Column.of(next))
                        || existingRoad.test(next)
                        || world.hasBlockEntity(next)) continue;
                offer(next, floors, pending);
            }
            if (floors.size() > maximumBlocks) {
                return new BlockPlanResult.Failure(BlockPlanFailureCode.BLOCK_LIMIT_EXCEEDED);
            }
        }
        return new BlockPlanResult.Success(BlockPlacementPlan.create(structures.dimension(), targets.values()));
    }

    private static void offer(BlockPos floor, Map<Column, Integer> floors, ArrayDeque<BlockPos> pending) {
        Column column = Column.of(floor);
        Integer previous = floors.get(column);
        if (previous == null || floor.getY() < previous) {
            floors.put(column, floor.getY());
            pending.addLast(floor);
        }
    }

    private record Column(int x, int z) {
        static Column of(BlockPos position) { return new Column(position.getX(), position.getZ()); }
    }
}
