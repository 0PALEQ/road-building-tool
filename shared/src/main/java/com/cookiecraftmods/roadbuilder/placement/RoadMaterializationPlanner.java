package com.cookiecraftmods.roadbuilder.placement;

import com.cookiecraftmods.roadbuilder.network.PreparedRoadNetworkMutation;
import com.cookiecraftmods.roadbuilder.network.RoadDecorationSpacing;
import com.cookiecraftmods.roadbuilder.network.RoadSegment;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

public final class RoadMaterializationPlanner {
    private final StraightRoadSegmentMaterializer segmentMaterializer;
    private final RoadStructurePlanner structurePlanner;
    private final RoadClearancePlanner clearancePlanner;
    private final RoadTunnelPlanner tunnelPlanner;

    public BlockPlanResult plan(
            ResourceKey<Level> dimension,
            PreparedRoadNetworkMutation mutation,
            PlacementBlockWorld world,
            PlacementOwnershipLedger ledger,
            ConstructionLimits limits
    ) {
        var result = planRoads(dimension, mutation, world, ledger, limits);
        if (!(result instanceof BlockPlanResult.Success success)) return result;
        return restoreReplacedFootprint(success.plan(), mutation, world, ledger, limits);
    }

    public BlockPlanResult planRoads(
            ResourceKey<Level> dimension,
            PreparedRoadNetworkMutation mutation,
            PlacementBlockWorld world, PlacementOwnershipLedger ledger, ConstructionLimits limits) {
        return planRoads(dimension, mutation, world, ledger, limits, false).withDecorations(List.of(), limits);
    }

    public PlannedRoads planRoadsForJunctions(
            ResourceKey<Level> dimension,
            PreparedRoadNetworkMutation mutation,
            PlacementBlockWorld world, PlacementOwnershipLedger ledger, ConstructionLimits limits) {
        return planRoads(dimension, mutation, world, ledger, limits, true);
    }

    public PlannedRoads planRoadsForJunctions(
            ResourceKey<Level> dimension, List<RoadSegment> segments,
            PlacementBlockWorld world, Predicate<BlockPos> existingRoadPosition, ConstructionLimits limits
    ) {
        return plan(dimension, segments, world, existingRoadPosition, limits, true);
    }

    private PlannedRoads planRoads(
            ResourceKey<Level> dimension,
            PreparedRoadNetworkMutation mutation,
            PlacementBlockWorld world, PlacementOwnershipLedger ledger, ConstructionLimits limits,
            boolean protectJunctionApproaches) {
        // A topology-only split retains the existing blocks and their physical clearance constraints.
        var replaced = mutation.rebuildsExistingGeometry()
                ? replacedOperations(mutation, dimension, ledger, limits) : List.<PlacementOperationId>of();
        var planningWorld = MaterializationRebuildWorld.forRoadConstruction(world, ledger, replaced);
        var segments = replaced.isEmpty() ? mutation.placedSegments() : mutation.materializedSegments();
        return plan(dimension, segments, planningWorld,
                planningWorld::isMaterializedRoadPosition, limits, protectJunctionApproaches);
    }

    public BlockPlanResult restoreReplacedFootprint(BlockPlacementPlan plan,
            PreparedRoadNetworkMutation mutation,
            PlacementBlockWorld world, PlacementOwnershipLedger ledger, ConstructionLimits limits) {
        if (!mutation.rebuildsExistingGeometry()) return new BlockPlanResult.Success(plan);
        var dimension = plan.dimension();
        var replaced = replacedOperations(mutation, dimension, ledger, limits);
        var rebuilding = new MaterializationRebuildWorld(world, ledger, replaced);
        java.util.Map<BlockPos,PlannedBlock> targets = new java.util.LinkedHashMap<>();
        plan.blocks().forEach(block -> targets.put(block.position(), block));
        for (var id : replaced) ledger.operation(id).ifPresent(operation -> operation.positions().forEach(position ->
                targets.computeIfAbsent(position, key -> new PlannedBlock(key, rebuilding.blockState(key)))));
        if (targets.size()>limits.maximumAffectedBlocks()) return new BlockPlanResult.Failure(BlockPlanFailureCode.BLOCK_LIMIT_EXCEEDED);
        return new BlockPlanResult.Success(BlockPlacementPlan.create(dimension,targets.values()));
    }

    public static List<PlacementOperationId> replacedOperations(
            PreparedRoadNetworkMutation mutation,
            ResourceKey<Level> dimension, PlacementOwnershipLedger ledger, ConstructionLimits limits) {
        var resolver = new RoadMaterializationResolver(limits);
        java.util.Set<PlacementOperationId> ids = new java.util.LinkedHashSet<>();
        mutation.segmentSplits().forEach(split -> resolver.resolve(split.original(),dimension,ledger)
                .map(PlacementOperation::id).ifPresent(ids::add));
        if (mutation.rebuildsExistingGeometry()) mutation.allUpsertedSegments().forEach(segment -> {
            ledger.operation(RoadMaterializationOwner.node(segment.startNodeId())).map(PlacementOperation::id).ifPresent(ids::add);
            ledger.operation(RoadMaterializationOwner.node(segment.endNodeId())).map(PlacementOperation::id).ifPresent(ids::add);
        });
        return List.copyOf(ids);
    }

    public RoadMaterializationPlanner() {
        this(
                new StraightRoadSegmentMaterializer(),
                new RoadStructurePlanner(),
                new RoadClearancePlanner(),
                new RoadTunnelPlanner()
        );
    }

    public RoadMaterializationPlanner(
            StraightRoadSegmentMaterializer segmentMaterializer,
            RoadStructurePlanner structurePlanner,
            RoadClearancePlanner clearancePlanner,
            RoadTunnelPlanner tunnelPlanner
    ) {
        this.segmentMaterializer = Objects.requireNonNull(
                segmentMaterializer,
                "segmentMaterializer"
        );
        this.structurePlanner = Objects.requireNonNull(
                structurePlanner,
                "structurePlanner"
        );
        this.clearancePlanner = Objects.requireNonNull(
                clearancePlanner,
                "clearancePlanner"
        );
        this.tunnelPlanner = Objects.requireNonNull(tunnelPlanner, "tunnelPlanner");
    }

    public RoadMaterializationPlanner(
            StraightRoadSegmentMaterializer segmentMaterializer,
            RoadStructurePlanner structurePlanner,
            RoadClearancePlanner clearancePlanner
    ) {
        this(
                segmentMaterializer,
                structurePlanner,
                clearancePlanner,
                new RoadTunnelPlanner()
        );
    }

    public BlockPlanResult plan(
            ResourceKey<Level> dimension,
            List<RoadSegment> segments,
            PlacementBlockWorld world,
            PlacementOwnershipLedger ledger,
            ConstructionLimits limits
    ) {
        var planningWorld = MaterializationRebuildWorld.forRoadConstruction(world, ledger, List.of());
        return plan(dimension, segments, planningWorld, planningWorld::isMaterializedRoadPosition, limits);
    }

    public BlockPlanResult plan(
            ResourceKey<Level> dimension,
            List<RoadSegment> segments,
            PlacementBlockWorld world,
            Predicate<BlockPos> existingRoadPosition,
            ConstructionLimits limits
    ) {
        return plan(dimension, segments, world, existingRoadPosition, limits, false).withDecorations(List.of(), limits);
    }

    private PlannedRoads plan(
            ResourceKey<Level> dimension,
            List<RoadSegment> segments,
            PlacementBlockWorld world,
            Predicate<BlockPos> existingRoadPosition,
            ConstructionLimits limits,
            boolean protectJunctionApproaches
    ) {
        Objects.requireNonNull(dimension, "dimension");
        segments = List.copyOf(Objects.requireNonNull(segments, "segments"));
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(existingRoadPosition, "existingRoadPosition");
        Objects.requireNonNull(limits, "limits");
        if (segments.isEmpty()) {
            throw new IllegalArgumentException("segments must not be empty");
        }

        List<SegmentSurface> surfaces = new ArrayList<>(segments.size());
        List<LayeredBlockPlan> surfaceLayers = new ArrayList<>(segments.size());
        for (RoadSegment segment : segments) {
            BlockPlanResult result = segmentMaterializer.plan(
                    dimension,
                    segment,
                    limits
            );
            if (!(result instanceof BlockPlanResult.Success success)) {
                return new PlannedRoads(result, Set.of());
            }
            surfaces.add(new SegmentSurface(segment, success.plan()));
            surfaceLayers.add(new LayeredBlockPlan(
                    success.plan(),
                    MaterialLayer.SEGMENT_SURFACE,
                    "segment",
                    segment.id().toString()
            ));
        }
        BlockPlacementPlan mergedSurface = BlockPlacementPlans.mergeLayered(
                dimension,
                surfaceLayers
        );

        List<LayeredBlockPlan> materialLayers = new ArrayList<>();
        List<RoadStructurePlanner.StructureSpan> structureSpans = surfaces
                .stream()
                .map(surface -> RoadStructurePlanner.StructureSpan.forSegment(surface.segment()))
                .toList();
        mergedSurface = structurePlanner.prepareStructureSurface(
                mergedSurface, structureSpans, world, existingRoadPosition);
        BlockPlanResult structures = structurePlanner.addStructures(
                mergedSurface,
                world,
                structureSpans,
                existingRoadPosition,
                limits.maximumAffectedBlocks()
        );
        if (!(structures instanceof BlockPlanResult.Success structured)) {
            return new PlannedRoads(structures, Set.of());
        }
        BlockPlacementPlan structurePlan = structured.plan();
        Set<BlockPos> structurePositions = BlockPositionSets.copyOf(structurePlan.positions());
        Set<BlockPos> railings = BlockPositionSets.nonAirTargets(structurePlan, block ->
                structurePlanner.isBarrier(block.targetState()) || structurePlanner.isBarrierCap(block.targetState()));
        materialLayers.add(new LayeredBlockPlan(
                structurePlan,
                MaterialLayer.ROAD_STRUCTURE,
                "road-structure",
                segments.get(0).roadId().toString()
        ));
        RoadTunnelPlanner.Result tunnels = tunnelPlanner.addTunnels(
                mergedSurface,
                segments,
                world,
                existingRoadPosition, limits.maximumAffectedBlocks(), true, railings
        );
        if (tunnels.plan().isEmpty()) {
            return new PlannedRoads(new BlockPlanResult.Failure(BlockPlanFailureCode.BLOCK_LIMIT_EXCEEDED), Set.of());
        }
        BlockPlanResult clearance = clearancePlanner.addClearance(
                mergedSurface,
                world,
                RoadClearancePlanner.DEFAULT_CLEARANCE_HEIGHT,
                position -> existingRoadPosition.test(position)
                        || tunnels.protectedRoofPositions().contains(position)
                        || structurePositions.contains(position),
                railings,
                limits.maximumAffectedBlocks()
        );
        if (!(clearance instanceof BlockPlanResult.Success cleared)) {
            return new PlannedRoads(clearance, Set.of());
        }
        materialLayers.add(new LayeredBlockPlan(
                cleared.plan(),
                MaterialLayer.SEGMENT_SURFACE,
                "road-surface",
                segments.get(0).roadId().toString()
        ));
        materialLayers.add(new LayeredBlockPlan(
                tunnels.plan().orElseThrow(),
                MaterialLayer.TUNNEL,
                "road-tunnel",
                segments.get(0).roadId().toString()
        ));
        BlockPlacementPlan plan = BlockPlacementPlans.mergeLayered(
                dimension,
                materialLayers
        );
        if (plan.affectedBlockCount() > limits.maximumAffectedBlocks()) {
            return new PlannedRoads(new BlockPlanResult.Failure(BlockPlanFailureCode.BLOCK_LIMIT_EXCEEDED), Set.of());
        }
        Set<BlockPos> protectedPositions = Set.of();
        if (protectJunctionApproaches) {
            Set<BlockPos> surfacePositions = new HashSet<>(BlockPositionSets.nonAirTargets(mergedSurface));
            surfacePositions.addAll(tunnels.protectedRoofPositions());
            protectedPositions = BlockPositionSets.nonAirTargets(plan, block ->
                    surfacePositions.contains(block.position()) || !structurePlanner.isLandscaping(block.targetState()));
        }
        var decorationPlacement = new RoadDecorationPlacement(plan, mergedSurface, world,
                existingRoadPosition, structureSpans);
        List<RoadDecoration> decorations = new ArrayList<>(MedianTreePlanner.plan(decorationPlacement, segments));
        decorations.addAll(new StreetLampPlanner(decorationPlacement, structurePlanner).plan(segments));
        var preserved = BlockPlacementPlans.preserveSolidBlockEntityFloor(plan, mergedSurface, world);
        return new PlannedRoads(preserved, protectedPositions, List.copyOf(decorations),
                world instanceof MaterializationRebuildWorld materialized ? materialized : null);
    }

    public record PlannedRoads(BlockPlanResult result, Set<BlockPos> protectedPositions,
            List<RoadDecoration> decorations, MaterializationRebuildWorld world) {
        private PlannedRoads(BlockPlanResult result, Set<BlockPos> protectedPositions) {
            this(result, protectedPositions, List.of(), null);
        }

        public RoadPierRelocationPlanner.Result relocatePiers(BlockPlacementPlan plan, ConstructionLimits limits) {
            return RoadPierRelocationPlanner.plan(plan, world, limits);
        }

        public RoadPierRelocationPlanner.Result updateExistingMaterializations(BlockPlacementPlan plan,
                ConstructionLimits limits) {
            var relocation = relocatePiers(plan, limits);
            if (world == null || !(relocation.result() instanceof BlockPlanResult.Success success)) {
                return relocation;
            }
            return new RoadPierRelocationPlanner.Result(relocation.result(),
                    world.releaseRecoveredSurface(success.plan(), relocation.patches()));
        }

        public BlockPlanResult withDecorations(Collection<BlockPlacementPlan> junctions, ConstructionLimits limits) {
            if (!(result instanceof BlockPlanResult.Success success)) {
                return result;
            }

            BlockPlacementPlan plan = success.plan();
            Set<BlockPos> junctionPositions = new HashSet<>();
            junctions.forEach(junction -> junctionPositions.addAll(junction.positions()));
            Set<BlockPos> junctionSurfaces = new HashSet<>();
            junctions.forEach(junction -> junctionSurfaces.addAll(BlockPositionSets.nonAirTargets(junction)));
            var structures = new RoadStructurePlanner();
            Set<BlockPos> supersededBarriers = new HashSet<>();
            for (PlannedBlock block : plan.blocks()) {
                if (structures.isBarrier(block.targetState()) && junctionSurfaces.contains(block.position().below())) {
                    supersededBarriers.add(block.position());
                }
            }
            Set<BlockPos> decorationRemoval = new HashSet<>();
            if (world != null) {
                plan.blocks().forEach(block -> world.collectRoadDecorationRemoval(block.position(), decorationRemoval));
                junctionPositions.forEach(position -> world.collectRoadDecorationRemoval(position, decorationRemoval));
            }
            if (decorations.isEmpty() && decorationRemoval.isEmpty() && supersededBarriers.isEmpty()) {
                return result;
            }
            Map<BlockPos, PlannedBlock> targets = new LinkedHashMap<>();
            for (PlannedBlock block : plan.blocks()) {
                BlockPos position = block.position();
                if (!supersededBarriers.contains(position)
                        && !(structures.isBarrierCap(block.targetState())
                        && supersededBarriers.contains(position.below()))) {
                    targets.put(position, block);
                }
            }
            decorationRemoval.stream().filter(position -> !junctionPositions.contains(position)).forEach(position ->
                    targets.putIfAbsent(position, new PlannedBlock(position,
                            Blocks.AIR.defaultBlockState())));
            Set<BlockPos> occupied = new HashSet<>(junctionPositions);
            for (BlockPos surface : junctionSurfaces) {
                for (int height = 1; height <= RoadOverpassPlanner.MINIMUM_FREE_HEIGHT; height++) {
                    occupied.add(surface.above(height));
                }
            }
            Set<BlockPos> treeBases = new HashSet<>();
            for (RoadDecoration decoration : decorations) {
                if (occupied.contains(decoration.ground()) || decoration.blocks().stream()
                        .anyMatch(block -> occupied.contains(block.position()))) {
                    continue;
                }
                if (decoration.isTree()) {
                    BlockPos base = decoration.ground().above();
                    if (hasNearbyTree(base, treeBases, decorationRemoval)) {
                        continue;
                    }
                    treeBases.add(base);
                }
                occupied.add(decoration.ground());
                decoration.blocks().forEach(block -> {
                    occupied.add(block.position());
                    targets.put(block.position(), block);
                });
            }
            if (targets.size() > limits.maximumAffectedBlocks()) {
                return new BlockPlanResult.Failure(BlockPlanFailureCode.BLOCK_LIMIT_EXCEEDED);
            }
            return new BlockPlanResult.Success(BlockPlacementPlan.create(plan.dimension(), targets.values()));
        }

        private boolean hasNearbyTree(BlockPos base, Set<BlockPos> treeBases, Set<BlockPos> removed) {
            int minimum = RoadDecorationSpacing.MIN_TREES;
            int radius = minimum - 1;
            for (BlockPos neighbor : BlockPos.betweenClosed(
                    base.offset(-radius, -radius, -radius), base.offset(radius, radius, radius))) {
                if (base.distSqr(neighbor) < minimum * minimum
                        && (treeBases.contains(neighbor)
                        || (world != null && !removed.contains(neighbor) && world.isRoadTreeBase(neighbor)))) {
                    return true;
                }
            }
            return false;
        }
    }

    private record SegmentSurface(
            RoadSegment segment,
            BlockPlacementPlan plan
    ) {
    }
}
