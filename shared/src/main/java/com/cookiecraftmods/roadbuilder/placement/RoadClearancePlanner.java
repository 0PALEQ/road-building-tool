package com.cookiecraftmods.roadbuilder.placement;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.BannerBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

public final class RoadClearancePlanner {
    public static final int DEFAULT_CLEARANCE_HEIGHT = 12;
    public static final int VEGETATION_MARGIN = 3;
    public static final int TREE_CLEARANCE_HEIGHT = 32;
    private static final int LOWER_STUMP_SEARCH_DEPTH = 3;
    private static final int LEAF_SUPPORT_DISTANCE = 6;

    public BlockPlanResult addClearance(
            BlockPlacementPlan surfacePlan,
            PlacementBlockWorld world,
            int maximumAffectedBlocks
    ) {
        return addClearance(
                surfacePlan,
                world,
                DEFAULT_CLEARANCE_HEIGHT,
                position -> false,
                maximumAffectedBlocks
        );
    }

    public BlockPlanResult addClearance(
            BlockPlacementPlan surfacePlan,
            PlacementBlockWorld world,
            int clearanceHeight,
            int maximumAffectedBlocks
    ) {
        return addClearance(
                surfacePlan,
                world,
                clearanceHeight,
                position -> false,
                maximumAffectedBlocks
        );
    }

    public BlockPlanResult addClearance(
            BlockPlacementPlan surfacePlan,
            PlacementBlockWorld world,
            Predicate<BlockPos> preservedPosition,
            int maximumAffectedBlocks
    ) {
        return addClearance(
                surfacePlan,
                world,
                DEFAULT_CLEARANCE_HEIGHT,
                preservedPosition,
                maximumAffectedBlocks
        );
    }

    public BlockPlanResult addClearance(
            BlockPlacementPlan surfacePlan,
            PlacementBlockWorld world,
            int clearanceHeight,
            Predicate<BlockPos> preservedPosition,
            int maximumAffectedBlocks
    ) {
        return addClearance(surfacePlan, world, clearanceHeight, preservedPosition, Set.of(), maximumAffectedBlocks);
    }

    BlockPlanResult addClearance(
            BlockPlacementPlan surfacePlan, PlacementBlockWorld world, int clearanceHeight,
            Predicate<BlockPos> preservedPosition, Set<BlockPos> plannedRailings, int maximumAffectedBlocks
    ) {
        Objects.requireNonNull(surfacePlan, "surfacePlan");
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(preservedPosition, "preservedPosition");
        if (!surfacePlan.dimension().equals(world.dimension())) {
            throw new IllegalArgumentException("plan and world dimensions differ");
        }
        if (clearanceHeight < 1) {
            throw new IllegalArgumentException("clearanceHeight must be positive");
        }
        if (maximumAffectedBlocks < 1) {
            throw new IllegalArgumentException(
                    "maximumAffectedBlocks must be positive"
            );
        }

        Map<BlockPos, PlannedBlock> targets = new LinkedHashMap<>();
        for (PlannedBlock block : surfacePlan.blocks()) {
            targets.put(block.position(), block);
        }
        for (PlannedBlock surface : surfacePlan.blocks()) {
            if (surface.targetState().isAir()) {
                continue;
            }
            for (int offset = 1; offset <= clearanceHeight; offset++) {
                BlockPos position = surface.position().above(offset);
                if (targets.containsKey(position) || plannedRailings.contains(position)) {
                    continue;
                }
                var state = world.blockState(position);
                if (state.isAir() || (offset == 1 && keepsSupportedBanner(state, surface))) continue;
                if (preservedPosition.test(position)) {
                    // Clearance ends at an existing protected roof or deck.
                    if (state.blocksMotion()) break;
                    continue;
                }
                if (targets.size() >= maximumAffectedBlocks) {
                    return new BlockPlanResult.Failure(
                            BlockPlanFailureCode.BLOCK_LIMIT_EXCEEDED
                    );
                }
                targets.put(
                        position,
                        new PlannedBlock(position, Blocks.AIR.defaultBlockState())
                );
            }
        }
        if (!clearEdgeVegetation(surfacePlan, world, clearanceHeight, preservedPosition, targets, maximumAffectedBlocks)) {
            return new BlockPlanResult.Failure(BlockPlanFailureCode.BLOCK_LIMIT_EXCEEDED);
        }
        return new BlockPlanResult.Success(
                BlockPlacementPlan.create(surfacePlan.dimension(), targets.values())
        );
    }

    static boolean keepsSupportedBanner(BlockState state, PlannedBlock surface) {
        return state.getBlock() instanceof BannerBlock && surface != null
                && surface.targetState().isFaceSturdy(EmptyBlockGetter.INSTANCE, surface.position(), Direction.UP);
    }

    private static boolean clearEdgeVegetation(
            BlockPlacementPlan surfacePlan, PlacementBlockWorld world, int clearanceHeight,
            Predicate<BlockPos> preserved, Map<BlockPos, PlannedBlock> targets, int limit
    ) {
        Set<BlockPos> columns = new HashSet<>();
        for (PlannedBlock surface : surfacePlan.blocks()) {
            if (surface.targetState().isAir()) continue;
            for (int x = -VEGETATION_MARGIN; x <= VEGETATION_MARGIN; x++) {
                for (int z = -VEGETATION_MARGIN; z <= VEGETATION_MARGIN; z++) {
                    columns.add(surface.position().offset(x, 0, z));
                }
            }
        }
        Set<BlockPos> trunks = new HashSet<>();
        for (BlockPos column : columns) {
            if (!clearLowerTrunk(column, world, preserved, targets, trunks, limit)) return false;
            for (int height = 0; height <= Math.max(clearanceHeight, TREE_CLEARANCE_HEIGHT); height++) {
                BlockPos pos = column.above(height);
                if (preserved.test(pos) || world.hasBlockEntity(pos)) {
                    if (height == 0) continue;
                    break;
                }
                var state = world.blockState(pos);
                PlannedBlock planned = targets.get(pos);
                if (planned != null && !planned.targetState().isAir()) {
                    if (height == 0) continue;
                    break;
                }
                if (state.isAir()
                        || world instanceof MaterializationRebuildWorld materialized && materialized.isRoadDecoration(pos)) {
                    continue;
                }
                if (!isVegetation(state)) {
                    // Only excavations already authorized by the road may be crossed.
                    if (height == 0 || (planned != null && planned.targetState().isAir())) continue;
                    break;
                }
                if (isLog(state)) trunks.add(pos);
                if (!clear(targets, pos, limit)) return false;
            }
        }
        return clearCanopy(world, preserved, targets, trunks, limit);
    }

    private static boolean clearLowerTrunk(
            BlockPos column, PlacementBlockWorld world, Predicate<BlockPos> preserved,
            Map<BlockPos, PlannedBlock> targets, Set<BlockPos> trunks, int limit
    ) {
        // Look for low stumps near road level, then follow continuous logs down to the ground.
        for (int depth = 0; depth <= TREE_CLEARANCE_HEIGHT; depth++) {
            BlockPos pos = column.below(depth);
            if (pos.getY() < world.minimumBuildHeight()) break;
            PlannedBlock planned = targets.get(pos);
            if ((planned != null && !planned.targetState().isAir())
                    || preserved.test(pos) || world.hasBlockEntity(pos)) break;
            BlockState state = world.blockState(pos);
            if (isLog(state)) {
                if (world instanceof MaterializationRebuildWorld materialized
                        && materialized.isRoadDecoration(pos)) break;
                if (depth > 0) {
                    if (!clear(targets, pos, limit)) return false;
                    trunks.add(pos);
                }
            } else if (depth >= LOWER_STUMP_SEARCH_DEPTH || (!state.isAir() && !isVegetation(state))) {
                break;
            }
        }
        return true;
    }

    private static boolean clearCanopy(
            PlacementBlockWorld world, Predicate<BlockPos> preserved,
            Map<BlockPos, PlannedBlock> targets, Set<BlockPos> trunks, int limit
    ) {
        Set<BlockPos> candidates = connectedLeaves(trunks, LEAF_SUPPORT_DISTANCE, pos -> {
            PlannedBlock planned = targets.get(pos);
            return (planned == null || planned.targetState().isAir())
                    && !preserved.test(pos) && !world.hasBlockEntity(pos) && isLeaves(world.blockState(pos));
        });
        candidates.removeAll(targets.keySet());
        if (candidates.isEmpty()) return true;

        // A connected canopy can belong to several trees. Find the standing logs
        // close enough to support these leaves after the planned removal.
        Set<BlockPos> nearbyLeaves = connectedLeaves(candidates, LEAF_SUPPORT_DISTANCE - 1,
                pos -> !targets.containsKey(pos) && isLeaves(world.blockState(pos)));
        nearbyLeaves.addAll(candidates);
        Set<BlockPos> standingLogs = new HashSet<>();
        Set<BlockPos> checked = new HashSet<>(nearbyLeaves);
        for (BlockPos leaf : nearbyLeaves) {
            for (Direction direction : Direction.values()) {
                BlockPos pos = leaf.relative(direction);
                if (checked.add(pos) && !targets.containsKey(pos) && isLog(world.blockState(pos))) {
                    standingLogs.add(pos);
                }
            }
        }

        candidates.removeAll(connectedLeaves(standingLogs, LEAF_SUPPORT_DISTANCE, nearbyLeaves::contains));
        for (BlockPos leaf : candidates) {
            if (!clear(targets, leaf, limit)) return false;
        }
        return true;
    }

    private static Set<BlockPos> connectedLeaves(
            Set<BlockPos> origins, int distance, Predicate<BlockPos> canVisitLeaf
    ) {
        Set<BlockPos> visited = new HashSet<>(origins);
        Set<BlockPos> leaves = new HashSet<>();
        Set<BlockPos> frontier = origins;
        for (int step = 0; step < distance && !frontier.isEmpty(); step++) {
            Set<BlockPos> next = new HashSet<>();
            for (BlockPos pos : frontier) {
                for (Direction direction : Direction.values()) {
                    BlockPos neighbor = pos.relative(direction);
                    if (visited.add(neighbor) && canVisitLeaf.test(neighbor)) {
                        next.add(neighbor);
                    }
                }
            }
            leaves.addAll(next);
            frontier = next;
        }
        return leaves;
    }

    private static boolean isLog(BlockState state) {
        if (state.isAir()) return false;
        String path = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        return state.is(BlockTags.LOGS) || path.endsWith("_log") || path.endsWith("_wood")
                || path.endsWith("_stem") || path.endsWith("_hyphae");
    }

    private static boolean isLeaves(BlockState state) {
        return state.getBlock() instanceof LeavesBlock || state.is(BlockTags.LEAVES);
    }

    private static boolean isVegetation(BlockState state) {
        return isLog(state) || isLeaves(state) || (state.canBeReplaced() && state.getFluidState().isEmpty());
    }

    private static boolean clear(Map<BlockPos, PlannedBlock> targets, BlockPos pos, int limit) {
        if (!targets.containsKey(pos) && targets.size() >= limit) return false;
        targets.put(pos, new PlannedBlock(pos, Blocks.AIR.defaultBlockState()));
        return true;
    }

}
