package com.cookiecraftmods.roadbuilder.placement;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class RoadPierRelocationPlanner {
    private static final int SEARCH_RADIUS = 24;
    private static final int CLEARANCE = RoadOverpassPlanner.MINIMUM_FREE_HEIGHT;
    private static final List<BlockPos> OFFSETS = offsets();

    private RoadPierRelocationPlanner() {
    }

    static Result plan(BlockPlacementPlan road, MaterializationRebuildWorld world, ConstructionLimits limits) {
        Result unchanged = new Result(new BlockPlanResult.Success(road), List.of());
        if (world == null) return unchanged;
        Set<BlockPos> surfaces = world.pierClearanceSurfaces();

        Map<BlockPos, PlacementOperation> collisions = new LinkedHashMap<>();
        for (BlockPos surface : surfaces.stream().sorted().toList()) {
            for (int height = 0; height <= CLEARANCE; height++) {
                BlockPos pos = surface.above(height);
                PlacementOperation owner = world.roadPierAt(pos);
                if (owner != null) collisions.putIfAbsent(pos, owner);
            }
        }
        if (collisions.isEmpty()) return unchanged;

        Map<BlockPos, PlannedBlock> targets = new LinkedHashMap<>();
        road.blocks().forEach(block -> targets.put(block.position(), block));
        Set<BlockPos> roadClearance = new HashSet<>();
        for (BlockPos surface : surfaces) {
            for (int height = 0; height <= CLEARANCE; height++) roadClearance.add(surface.above(height));
        }
        Map<PlacementOperation, Set<BlockPos>> removals = new LinkedHashMap<>();
        Map<PlacementOperation, Set<BlockPos>> additions = new LinkedHashMap<>();
        Set<BlockPos> oldPiers = new HashSet<>();
        Set<BlockPos> newPiers = new HashSet<>();
        for (var collision : collisions.entrySet()) {
            BlockPos hit = collision.getKey();
            if (oldPiers.contains(hit)) continue;
            PlacementOperation operation = collision.getValue();
            Set<BlockPos> pier = connectedPier(hit, operation, world);
            if (pier.isEmpty()) return failure(BlockPlanFailureCode.EXCAVATION_OBSTRUCTED);
            Set<BlockPos> moved = findSite(pier, operation, world, roadClearance, targets.keySet(), newPiers);
            if (moved.isEmpty()) return failure(BlockPlanFailureCode.EXCAVATION_OBSTRUCTED);

            oldPiers.addAll(pier);
            newPiers.addAll(moved);
            Set<BlockPos> released = removals.computeIfAbsent(operation, id -> new HashSet<>());
            released.addAll(pier);
            for (BlockPos pos : moved) {
                BlockChangeLayer layer = world.retainedChange(pos);
                if (layer != null && operation.id().equals(layer.operationId())) released.add(pos);
            }
            additions.computeIfAbsent(operation, id -> new HashSet<>()).addAll(moved);
        }

        for (BlockPos pos : oldPiers) {
            targets.putIfAbsent(pos, new PlannedBlock(pos, world.retainedChange(pos).beforeState()));
        }
        for (BlockPos pos : newPiers) {
            targets.put(pos, new PlannedBlock(pos, Blocks.STONE_BRICKS.defaultBlockState()));
        }
        if (targets.size() > limits.maximumAffectedBlocks()) {
            return failure(BlockPlanFailureCode.BLOCK_LIMIT_EXCEEDED);
        }
        List<MaterializationPartition> patches = new ArrayList<>();
        additions.forEach((op, positions) -> patches.add(new MaterializationPartition(
                op.id(), op.materializationOwner().orElseThrow(), positions.stream().sorted().toList(),
                removals.get(op).stream().sorted().toList())));
        return new Result(new BlockPlanResult.Success(BlockPlacementPlan.create(road.dimension(), targets.values())),
                List.copyOf(patches));
    }

    private static Set<BlockPos> connectedPier(
            BlockPos start, PlacementOperation operation, MaterializationRebuildWorld world
    ) {
        Set<BlockPos> pier = new HashSet<>();
        Set<BlockPos> visited = new HashSet<>();
        ArrayDeque<BlockPos> pending = new ArrayDeque<>();
        pending.add(start);
        visited.add(start);
        while (!pending.isEmpty()) {
            BlockPos pos = pending.removeFirst();
            PlacementOperation materialization = world.roadPierAt(pos);
            if (materialization == null || !materialization.id().equals(operation.id())) continue;
            if (Math.abs(pos.getX() - start.getX()) > SEARCH_RADIUS
                    || Math.abs(pos.getZ() - start.getZ()) > SEARCH_RADIUS) return Set.of();
            pier.add(pos);
            for (Direction direction : Direction.values()) {
                BlockPos neighbor = pos.relative(direction);
                if (visited.add(neighbor)) pending.addLast(neighbor);
            }
        }
        return pier;
    }

    private static Set<BlockPos> findSite(
            Set<BlockPos> pier, PlacementOperation operation, MaterializationRebuildWorld world,
            Set<BlockPos> roadClearance, Set<BlockPos> roadTargets, Set<BlockPos> otherPiers
    ) {
        RoadMaterializationOwner owner = operation.materializationOwner().orElseThrow();
        Map<BlockPos, List<BlockPos>> columns = new HashMap<>();
        for (BlockPos pos : pier) {
            columns.computeIfAbsent(new BlockPos(pos.getX(), 0, pos.getZ()), key -> new ArrayList<>()).add(pos);
        }
        for (List<BlockPos> column : columns.values()) {
            column.sort(java.util.Comparator.comparingInt(BlockPos::getY));
        }
        for (BlockPos offset : OFFSETS) {
            Set<BlockPos> moved = new HashSet<>();
            Set<BlockPos> foundations = new HashSet<>();
            boolean valid = true;
            for (var entry : columns.entrySet()) {
                BlockPos source = entry.getKey();
                BlockPos destination = source.offset(offset);
                int deckY = world.pierDeckY(owner, destination);
                if (deckY == world.minimumBuildHeight()) {
                    valid = false;
                    break;
                }
                List<BlockPos> column = entry.getValue();
                int lift = deckY - world.pierDeckY(owner, source);
                int bottom = column.get(0).getY() + lift;
                int top = column.get(column.size() - 1).getY() + lift;
                int foundation = world.minimumBuildHeight() - 1;
                if (isSolid(world.retainedChange(column.get(0)).beforeState())) {
                    foundation = findFoundation(destination, deckY, pier, world);
                    if (Math.abs(foundation - bottom) > SEARCH_RADIUS || foundation > top) {
                        valid = false;
                        break;
                    }
                    foundations.add(destination.above(foundation));
                    for (int y = foundation; y <= bottom; y++) moved.add(destination.above(y));
                }
                for (BlockPos pos : column) {
                    int y = pos.getY() + lift;
                    if (y >= foundation) moved.add(destination.above(y));
                }
            }
            if (valid && moved.stream().allMatch(pos -> !roadClearance.contains(pos)
                    && !roadTargets.contains(pos) && !otherPiers.contains(pos)
                    && canMoveInto(pos, foundations, pier, operation, world))) return moved;
        }
        return Set.of();
    }

    private static int findFoundation(
            BlockPos column, int deckY, Set<BlockPos> pier, MaterializationRebuildWorld world
    ) {
        int minimum = Math.max(world.minimumBuildHeight(), deckY - RoadStructurePlanner.MAXIMUM_GROUND_SCAN_DEPTH);
        for (int y = deckY - RoadStructurePlanner.DECK_THICKNESS - 1; y >= minimum; y--) {
            BlockPos pos = column.above(y);
            BlockState state = pier.contains(pos) ? world.retainedChange(pos).beforeState() : world.blockState(pos);
            if (isSolid(state)) return y;
        }
        return Integer.MIN_VALUE / 2;
    }

    private static boolean canMoveInto(
            BlockPos pos, Set<BlockPos> foundations, Set<BlockPos> pier, PlacementOperation operation,
            MaterializationRebuildWorld world
    ) {
        if (pos.getY() < world.minimumBuildHeight() || world.hasBlockEntity(pos)) return false;
        BlockChangeLayer layer = world.retainedChange(pos);
        if (layer != null && (!operation.id().equals(layer.operationId())
                || !layer.afterState().isAir() && !pier.contains(pos))) return false;
        BlockState state = world.blockState(pos);
        if (pier.contains(pos)) state = layer.beforeState();
        return foundations.contains(pos) || state.isAir() || !state.getFluidState().isEmpty()
                || RoadStructurePlanner.isVegetation(state);
    }

    private static boolean isSolid(BlockState state) {
        return state.blocksMotion() && state.getFluidState().isEmpty() && !RoadStructurePlanner.isVegetation(state);
    }

    private static List<BlockPos> offsets() {
        List<BlockPos> offsets = new ArrayList<>();
        for (int x = -SEARCH_RADIUS; x <= SEARCH_RADIUS; x++) {
            for (int z = -SEARCH_RADIUS; z <= SEARCH_RADIUS; z++) {
                if ((x != 0 || z != 0) && x * x + z * z <= SEARCH_RADIUS * SEARCH_RADIUS) {
                    offsets.add(new BlockPos(x, 0, z));
                }
            }
        }
        offsets.sort(java.util.Comparator.comparingDouble(pos -> pos.distSqr(BlockPos.ZERO)));
        return List.copyOf(offsets);
    }

    public record Result(BlockPlanResult result, List<MaterializationPartition> patches) {
    }

    private static Result failure(BlockPlanFailureCode code) {
        return new Result(new BlockPlanResult.Failure(code), List.of());
    }
}
