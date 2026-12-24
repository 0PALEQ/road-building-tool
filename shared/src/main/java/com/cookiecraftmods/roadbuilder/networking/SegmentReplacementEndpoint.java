package com.cookiecraftmods.roadbuilder.networking;

import com.cookiecraftmods.roadbuilder.network.JunctionDefinition;
import com.cookiecraftmods.roadbuilder.network.JunctionSolveResult;
import com.cookiecraftmods.roadbuilder.network.JunctionSolver;
import com.cookiecraftmods.roadbuilder.network.PreparedSegmentReplacement;
import com.cookiecraftmods.roadbuilder.network.PreparedSegmentDirectionInversion;
import com.cookiecraftmods.roadbuilder.network.RoadGraph;
import com.cookiecraftmods.roadbuilder.network.RoadNode;
import com.cookiecraftmods.roadbuilder.network.RoadNodeId;
import com.cookiecraftmods.roadbuilder.network.RoadSegment;
import com.cookiecraftmods.roadbuilder.network.RoadSegmentId;
import com.cookiecraftmods.roadbuilder.placement.BlockPlacementPlan;
import com.cookiecraftmods.roadbuilder.placement.MaterializationRebuildWorld;
import com.cookiecraftmods.roadbuilder.placement.BlockPlacementPlans;
import com.cookiecraftmods.roadbuilder.placement.BlockPlanCommitter;
import com.cookiecraftmods.roadbuilder.placement.BlockPlanResult;
import com.cookiecraftmods.roadbuilder.placement.BlockTransitionStateMatcher;
import com.cookiecraftmods.roadbuilder.placement.ConstructionAuthorizer;
import com.cookiecraftmods.roadbuilder.placement.ConstructionLimits;
import com.cookiecraftmods.roadbuilder.placement.ConstructionValidationResult;
import com.cookiecraftmods.roadbuilder.placement.JunctionMarkingMaterializer;
import com.cookiecraftmods.roadbuilder.placement.LayeredBlockPlan;
import com.cookiecraftmods.roadbuilder.placement.MaterialLayer;
import com.cookiecraftmods.roadbuilder.placement.MaterializationPartition;
import com.cookiecraftmods.roadbuilder.placement.PlacementCommitResult;
import com.cookiecraftmods.roadbuilder.placement.PlacementOperation;
import com.cookiecraftmods.roadbuilder.placement.PlacementOperationId;
import com.cookiecraftmods.roadbuilder.placement.PlacementOwnershipLedger;
import com.cookiecraftmods.roadbuilder.placement.PlannedBlock;
import com.cookiecraftmods.roadbuilder.placement.PositionChangeStack;
import com.cookiecraftmods.roadbuilder.placement.RoadMaterializationOwner;
import com.cookiecraftmods.roadbuilder.placement.RoadMaterializationPlanner;
import com.cookiecraftmods.roadbuilder.placement.RoadMaterializationResolver;
import com.cookiecraftmods.roadbuilder.placement.RoadMaterializationRepartitioner;
import com.cookiecraftmods.roadbuilder.placement.ServerLevelPlacementBlockWorld;
import com.cookiecraftmods.roadbuilder.placement.BlockEntityClearance;
import com.cookiecraftmods.roadbuilder.placement.StackRemoval;
import com.cookiecraftmods.roadbuilder.placement.StraightRoadIntersectionMaterializer;
import com.cookiecraftmods.roadbuilder.placement.SmoothRoadTransitionMaterializer;
import com.cookiecraftmods.roadbuilder.placement.RoadTransitionPlanPreparer;
import com.cookiecraftmods.roadbuilder.preset.RoadPreset;
import com.cookiecraftmods.roadbuilder.preset.RoadPresetLookup;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class SegmentReplacementEndpoint {
    private final RoadPresetLookup presets;
    private final ConstructionAuthorizer authorizer;
    private final ConstructionLimits limits;
    private final BlockPlanCommitter committer;

    public SegmentReplacementEndpoint(
            RoadPresetLookup presets,
            ConstructionAuthorizer authorizer,
            ConstructionLimits limits,
            BlockPlanCommitter committer
    ) {
        this.presets = Objects.requireNonNull(presets, "presets");
        this.authorizer = Objects.requireNonNull(authorizer, "authorizer");
        this.limits = Objects.requireNonNull(limits, "limits");
        this.committer = Objects.requireNonNull(committer, "committer");
    }

    public PlacementResultS2CPacket handle(
            SegmentReplaceIntentC2SPacket packet,
            ServerPlayer player,
            PlacementOwnershipLedger ledger,
            RoadGraph graph
    ) {
        return handle(packet, player, ledger, graph, limits.minimumRoadTypeLength());
    }

    PlacementResultS2CPacket handle(
            SegmentReplaceIntentC2SPacket packet,
            ServerPlayer player,
            PlacementOwnershipLedger ledger,
            RoadGraph graph,
            int minimumRoadTypeLength
    ) {
        return handle(packet, player, ledger, graph, minimumRoadTypeLength, null);
    }

    PlacementResultS2CPacket handle(SegmentReplaceIntentC2SPacket packet, ServerPlayer player,
            PlacementOwnershipLedger ledger, RoadGraph graph, int minimumRoadTypeLength, BlockEntityClearance clearance) {
        ConstructionValidationResult playerCheck = authorizer.validatePlayer(player);
        if (!playerCheck.isAllowed()) {
            return rejected(packet, PlacementResultCode.NOT_AUTHORIZED);
        }
        if (!player.serverLevel().dimension().location().equals(packet.dimensionId())
                || !graph.dimension().equals(player.serverLevel().dimension())
                || !ledger.dimension().equals(player.serverLevel().dimension())) {
            return rejected(packet, PlacementResultCode.DIMENSION_MISMATCH);
        }
        if (graph.revision() != packet.expectedGraphRevision()) {
            return rejected(packet, PlacementResultCode.GRAPH_REVISION_MISMATCH);
        }
        boolean offset = packet.lateralOffset() != 0;
        RoadPreset preset = null;
        if (!offset) {
            preset = presets.find(packet.presetId()).orElse(null);
            if (preset == null) {
                return rejected(packet, PlacementResultCode.UNKNOWN_PRESET);
            }
            if (preset.revision() != packet.expectedPresetRevision()) {
                return rejected(packet, PlacementResultCode.PRESET_REVISION_MISMATCH);
            }
        }
        RoadSegment selected = graph.segment(new RoadSegmentId(packet.segmentId()))
                .orElse(null);
        if (selected == null) {
            return rejected(packet, PlacementResultCode.INVALID_GEOMETRY);
        }
        PlacementOperation oldSegment = new RoadMaterializationResolver(limits)
                .resolve(selected, graph.dimension(), ledger)
                .orElse(null);
        if (oldSegment == null) {
            return rejected(packet, PlacementResultCode.PERSISTENCE_INCOMPATIBLE);
        }

        ServerLevelPlacementBlockWorld world =
                new ServerLevelPlacementBlockWorld(player.serverLevel(), clearance);
        List<PlacementOperationId> replacedIds = new ArrayList<>();
        replacedIds.add(oldSegment.id());
        for (RoadNodeId nodeId : List.of(selected.startNodeId(), selected.endNodeId())) {
            ledger.operation(RoadMaterializationOwner.node(nodeId))
                    .map(PlacementOperation::id)
                    .filter(id -> !replacedIds.contains(id))
                    .ifPresent(replacedIds::add);
        }
        MaterializationRebuildWorld planningWorld = MaterializationRebuildWorld.forRoadConstruction(
                world, ledger, replacedIds, graph.snapshot()).withPierRelocation();
        PreparedSegmentReplacement replacement;
        RoadGraph preparedGraph;
        try {
            replacement = offset ? graph.prepareSegmentOffset(selected.id(), packet.lateralOffset())
                    : graph.prepareSegmentReplacement(selected.id(), packet.presetId(), preset, packet.structure(),
                            planningWorld, planningWorld::isMaterializedRoadPosition, minimumRoadTypeLength);
            preparedGraph = graph.previewSegmentReplacement(replacement);
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            return rejected(packet, PlacementResultCode.MUTATION_FAILED);
        }
        var junctionWorld = planningWorld.withJunctionPlanning(replacement.replacements(), List.of());
        var plannedRoads = new RoadMaterializationPlanner().planRoadsForJunctions(
                graph.dimension(),
                replacement.replacements(),
                junctionWorld,
                junctionWorld::isMaterializedRoadPosition,
                limits
        );
        if (plannedRoads.result() instanceof BlockPlanResult.Failure failure) {
            com.cookiecraftmods.roadbuilder.RoadBuilder.LOGGER.warn(
                    "Could not plan replacement of road segment {}: {}", selected.id(), failure.code());
            PlacementResultCode code = failure.code()
                    == com.cookiecraftmods.roadbuilder.placement.BlockPlanFailureCode.EXCAVATION_OBSTRUCTED
                    ? PlacementResultCode.WORLD_CONFLICT : PlacementResultCode.CONSTRUCTION_LIMIT_EXCEEDED;
            return rejected(packet, code);
        }
        Map<RoadNodeId, BlockPlacementPlan> junctions;
        try {
            junctions = endpointJunctionPlans(
                    preparedGraph, replacement.affectedNodes(),
                    preparedGraph.snapshot().segments().values(),
                    preparedGraph.snapshot().junctionDefinitions(),
                    junctionWorld, plannedRoads.protectedPositions()
            );
        } catch (RuntimeException failure) {
            return rejected(packet, PlacementResultCode.MUTATION_FAILED);
        }

        BlockPlanResult decorated = plannedRoads.withDecorations(junctions.values(), limits);
        if (!(decorated instanceof BlockPlanResult.Success road)) {
            return rejected(packet, PlacementResultCode.CONSTRUCTION_LIMIT_EXCEEDED);
        }
        if (offset) {
            Set<BlockPos> priorFootprint = new HashSet<>(oldSegment.positions());
            junctions.values().forEach(junction -> priorFootprint.addAll(junction.positions()));
            if (road.plan().positions().stream().anyMatch(position ->
                    !priorFootprint.contains(position) && junctionWorld.isMaterializedRoadPosition(position))) {
                return rejected(packet, PlacementResultCode.WORLD_CONFLICT);
            }
        }
        List<BlockPlacementPlan> newPlans = new ArrayList<>();
        newPlans.add(road.plan());
        newPlans.addAll(junctions.values());
        var relocation = plannedRoads.updateExistingMaterializations(BlockPlacementPlans.merge(graph.dimension(), newPlans), limits);
        if (!(relocation.result() instanceof BlockPlanResult.Success relocated)) {
            return rejected(packet, PlacementResultCode.WORLD_CONFLICT);
        }
        BlockPlacementPlan overlay = finalStateOverlay(world, ledger, replacedIds, List.of(relocated.plan()));
        ConstructionValidationResult footprint = authorizer
                .validateExistingFootprint(player, overlay, limits);
        if (!footprint.isAllowed()) {
            return rejected(packet, PlacementResultCode.NOT_AUTHORIZED);
        }
        PlacementOperationId overlayId = committer.nextOperationId();
        List<MaterializationPartition> partitions;
        try {
            if (replacement.replacements().size() == 1) {
                partitions = new ArrayList<>();
                partitions.add(new MaterializationPartition(overlayId,
                        RoadMaterializationOwner.segment(selected.id()), road.plan().positions()));
                junctions.entrySet().stream().sorted(Map.Entry.comparingByKey())
                        .forEach(entry -> partitions.add(new MaterializationPartition(PlacementOperationId.create(),
                                RoadMaterializationOwner.node(entry.getKey()), entry.getValue().positions())));
            } else {
                var positions = newPlans.stream().flatMap(plan -> plan.positions().stream())
                        .collect(java.util.stream.Collectors.toSet());
                var footprintPlan = PlacementOperation.create(overlayId, graph.dimension(), positions);
                partitions = new ArrayList<>(new RoadMaterializationRepartitioner(limits)
                        .prepare(footprintPlan, replacement.replacements(), graph.dimension(), junctions).partitions());
            }
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            return rejected(packet, PlacementResultCode.MUTATION_FAILED);
        }
        partitions.addAll(relocation.patches());
        PlacementCommitResult commit = committer.commitRestorationOverlay(
                overlayId, overlay, world, ledger
        );
        if (!(commit instanceof PlacementCommitResult.Success)) {
            return rejected(packet, PlacementResultCode.WORLD_CONFLICT);
        }

        try {
            ledger.publishMaterializationRebuild(replacedIds, overlayId, partitions);
            graph.applySegmentReplacement(replacement);
        } catch (RuntimeException failure) {
            return rejected(packet, PlacementResultCode.MUTATION_FAILED);
        }
        return PlacementResultS2CPacket.accepted(
                packet.requestId(), overlayId.value(), overlay.affectedBlockCount()
        );
    }

    public PlacementResultS2CPacket handleDirectionInversion(
            SegmentDirectionInvertIntentC2SPacket packet,
            ServerPlayer player,
            PlacementOwnershipLedger ledger,
            RoadGraph graph
    ) {
        return handleDirectionInversion(packet, player, ledger, graph, null);
    }

    PlacementResultS2CPacket handleDirectionInversion(SegmentDirectionInvertIntentC2SPacket packet,
            ServerPlayer player, PlacementOwnershipLedger ledger, RoadGraph graph, BlockEntityClearance clearance) {
        ConstructionValidationResult playerCheck =
                authorizer.validatePlayer(player);
        if (!playerCheck.isAllowed()) {
            return rejected(packet, PlacementResultCode.NOT_AUTHORIZED);
        }
        if (!player.serverLevel().dimension().location()
                        .equals(packet.dimensionId())
                || !graph.dimension().equals(player.serverLevel().dimension())
                || !ledger.dimension().equals(
                        player.serverLevel().dimension()
                )) {
            return rejected(packet, PlacementResultCode.DIMENSION_MISMATCH);
        }
        if (graph.revision() != packet.expectedGraphRevision()) {
            return rejected(
                    packet,
                    PlacementResultCode.GRAPH_REVISION_MISMATCH
            );
        }
        RoadSegment selected = graph.segment(
                new RoadSegmentId(packet.segmentId())
        ).orElse(null);
        if (selected == null) {
            return rejected(packet, PlacementResultCode.INVALID_GEOMETRY);
        }
        PlacementOperation oldSegment = new RoadMaterializationResolver(limits)
                .resolve(selected, graph.dimension(), ledger)
                .orElse(null);
        if (oldSegment == null) {
            return rejected(
                    packet,
                    PlacementResultCode.PERSISTENCE_INCOMPATIBLE
            );
        }

        PreparedSegmentDirectionInversion inversion = graph
                .prepareSegmentDirectionInversion(selected.id());
        ServerLevelPlacementBlockWorld world =
                new ServerLevelPlacementBlockWorld(player.serverLevel(), clearance);
        List<PlacementOperationId> replacedIds = new ArrayList<>();
        replacedIds.add(oldSegment.id());
        for (RoadNodeId nodeId : List.of(
                selected.startNodeId(),
                selected.endNodeId()
        )) {
            ledger.operation(RoadMaterializationOwner.node(nodeId))
                    .map(PlacementOperation::id)
                    .filter(id -> !replacedIds.contains(id))
                    .ifPresent(replacedIds::add);
        }
        MaterializationRebuildWorld junctionWorld = MaterializationRebuildWorld.forRoadConstruction(
                world, ledger, replacedIds, graph.snapshot()).withPierRelocation();
        var plannedRoads = new RoadMaterializationPlanner().planRoadsForJunctions(
                graph.dimension(),
                List.of(inversion.replacement()),
                junctionWorld,
                junctionWorld::isMaterializedRoadPosition,
                limits
        );
        if (plannedRoads.result() instanceof BlockPlanResult.Failure failure) {
            return rejected(
                    packet,
                    PlacementResultCode.CONSTRUCTION_LIMIT_EXCEEDED
            );
        }
        Map<RoadNodeId, BlockPlacementPlan> junctions;
        try {
            junctions = endpointJunctionPlans(
                    graph,
                    inversion.original(),
                    inversion.replacement(),
                    inversion.junctionDefinitions(),
                    junctionWorld, plannedRoads.protectedPositions()
            );
        } catch (RuntimeException failure) {
            return rejected(packet, PlacementResultCode.MUTATION_FAILED);
        }

        BlockPlanResult decorated = plannedRoads.withDecorations(junctions.values(), limits);
        if (!(decorated instanceof BlockPlanResult.Success road)) {
            return rejected(packet, PlacementResultCode.CONSTRUCTION_LIMIT_EXCEEDED);
        }
        List<BlockPlacementPlan> newPlans = new ArrayList<>();
        newPlans.add(road.plan());
        newPlans.addAll(junctions.values());
        var relocation = plannedRoads.relocatePiers(BlockPlacementPlans.merge(graph.dimension(), newPlans), limits);
        if (!(relocation.result() instanceof BlockPlanResult.Success relocated)) {
            return rejected(packet, PlacementResultCode.WORLD_CONFLICT);
        }
        BlockPlacementPlan overlay = finalStateOverlay(world, ledger, replacedIds, List.of(relocated.plan()));
        ConstructionValidationResult footprint = authorizer
                .validateExistingFootprint(player, overlay, limits);
        if (!footprint.isAllowed()) {
            return rejected(packet, PlacementResultCode.NOT_AUTHORIZED);
        }
        PlacementOperationId overlayId = committer.nextOperationId();
        PlacementCommitResult commit = committer.commitRestorationOverlay(
                overlayId,
                overlay,
                world,
                ledger
        );
        if (!(commit instanceof PlacementCommitResult.Success)) {
            return rejected(packet, PlacementResultCode.WORLD_CONFLICT);
        }

        List<MaterializationPartition> partitions = new ArrayList<>();
        partitions.add(new MaterializationPartition(
                overlayId,
                RoadMaterializationOwner.segment(selected.id()),
                road.plan().positions()
        ));
        junctions.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(entry -> partitions.add(
                        new MaterializationPartition(
                                PlacementOperationId.create(),
                                RoadMaterializationOwner.node(entry.getKey()),
                                entry.getValue().positions()
                        )
                ));
        partitions.addAll(relocation.patches());
        try {
            ledger.publishMaterializationRebuild(
                    replacedIds,
                    overlayId,
                    partitions
            );
            graph.applySegmentDirectionInversion(inversion);
        } catch (RuntimeException failure) {
            return rejected(packet, PlacementResultCode.MUTATION_FAILED);
        }
        return PlacementResultS2CPacket.accepted(
                packet.requestId(),
                overlayId.value(),
                overlay.affectedBlockCount()
        );
    }

    private Map<RoadNodeId, BlockPlacementPlan> endpointJunctionPlans(
            RoadGraph graph,
            RoadSegment original,
            RoadSegment replacement,
            Map<RoadNodeId, JunctionDefinition> definitions,
            MaterializationRebuildWorld world,
            Set<BlockPos> proposedRoadPositions
    ) {
        List<RoadSegment> segments = graph.snapshot().segments().values().stream()
                .map(segment -> segment.id().equals(original.id()) ? replacement : segment)
                .toList();
        return endpointJunctionPlans(graph, List.of(replacement.startNodeId(), replacement.endNodeId()),
                segments, definitions, world, proposedRoadPositions);
    }

    private Map<RoadNodeId, BlockPlacementPlan> endpointJunctionPlans(
            RoadGraph graph, List<RoadNodeId> affectedNodes, Collection<RoadSegment> segments,
            Map<RoadNodeId, JunctionDefinition> definitions, MaterializationRebuildWorld world,
            Set<BlockPos> proposedRoadPositions
    ) {
        LinkedHashMap<RoadNodeId, BlockPlacementPlan> result = new LinkedHashMap<>();
        RoadTransitionPlanPreparer transitionPreparer = new RoadTransitionPlanPreparer();
        java.util.function.Predicate<BlockPos> protectedPosition = position ->
                proposedRoadPositions.contains(position) || world.isMaterializedRoadPosition(position);
        for (RoadNodeId nodeId : affectedNodes) {
            List<RoadSegment> incident = segments.stream()
                    .filter(segment -> segment.startNodeId().equals(nodeId)
                            || segment.endNodeId().equals(nodeId))
                    .toList();
            RoadNode node = graph.node(nodeId).orElseThrow();
            JunctionDefinition definition = definitions.getOrDefault(
                    nodeId, JunctionDefinition.automatic(nodeId));
            if (incident.size() == 1) {
                RoadSegment replacement = incident.get(0);
                var override = definition.approachOverrides().get(
                        com.cookiecraftmods.roadbuilder.network.ApproachKey.at(replacement, nodeId));
                if (override != null && override.crosswalk()
                        && replacement.presetSnapshot().classification().roadClass()
                        != com.cookiecraftmods.roadbuilder.preset.RoadClass.HIGHWAY) {
                    BlockPlanResult markings = new JunctionMarkingMaterializer()
                            .planTerminalCrosswalk(graph.dimension(), node, replacement,
                                    limits.maximumAffectedBlocks());
                    if (!(markings instanceof BlockPlanResult.Success success)) {
                        throw new IllegalStateException("replacement terminal crosswalk failed");
                    }
                    result.put(nodeId, success.plan());
                }
                continue;
            }
            if (SmoothRoadTransitionMaterializer.supports(node, incident)) {
                BlockPlanResult transition = transitionPreparer.plan(
                        graph.dimension(),
                        node,
                        incident,
                        world,
                        protectedPosition,
                        limits
                );
                if (!(transition instanceof BlockPlanResult.Success success)) {
                    throw new IllegalStateException(
                            "replacement transition could not be materialized"
                    );
                }
                BlockPlacementPlan transitionPlan = success.plan();
                if (definitions.containsKey(nodeId)) {
                    BlockPlanResult markings = new JunctionMarkingMaterializer().plan(
                            graph.dimension(), node, incident, definition,
                            limits.maximumAffectedBlocks());
                    if (markings instanceof BlockPlanResult.Success marked) {
                        transitionPlan = BlockPlacementPlans.mergeLayered(graph.dimension(), List.of(
                                new LayeredBlockPlan(transitionPlan, MaterialLayer.JUNCTION_SURFACE,
                                        "node", nodeId.toString()),
                                new LayeredBlockPlan(marked.plan(), MaterialLayer.JUNCTION_MARKING,
                                        "node-marking", nodeId.toString())));
                    }
                }
                result.put(nodeId, transitionPlan);
                continue;
            }
            if (!isJunction(nodeId, incident) && !definitions.containsKey(nodeId)) {
                continue;
            }
            JunctionSolveResult solved = new JunctionSolver().solve(
                    node, incident, definition
            );
            if (!(solved instanceof JunctionSolveResult.Success success)) {
                throw new IllegalStateException("replacement junction could not be solved");
            }
            RoadSegment primary = success.approaches().stream()
                    .filter(approach -> approach.primary())
                    .map(approach -> approach.segment())
                    .findFirst().orElse(incident.get(0));
            BlockPlanResult surface = new StraightRoadIntersectionMaterializer().planWithMarkings(
                    graph.dimension(), node, incident,
                    primary,
                    limits.maximumAffectedBlocks(),
                    limits.maximumPlanningCandidates(), definition
            );
            if (!(surface instanceof BlockPlanResult.Success surfacePlan)) {
                throw new IllegalStateException("replacement junction surface failed");
            }
            BlockPlacementPlan combined = surfacePlan.plan();
            if (incident.stream().anyMatch(segment -> segment.presetSnapshot().sunkenRoad()
                    || segment.presetSnapshot().structure().type()
                            != com.cookiecraftmods.roadbuilder.network.RoadStructureSettings.Type.LEGACY)) {
                BlockPlanResult completed = transitionPreparer.complete(
                        combined, node, incident, world, protectedPosition, limits
                );
                if (!(completed instanceof BlockPlanResult.Success successPlan)) {
                    throw new IllegalStateException("replacement sunken junction could not be materialized");
                }
                combined = successPlan.plan();
            }
            result.put(nodeId, combined);
        }
        return Map.copyOf(result);
    }

    private static boolean isJunction(RoadNodeId nodeId, List<RoadSegment> incident) {
        if (incident.size() >= 3) return true;
        if (!com.cookiecraftmods.roadbuilder.network.AuxiliaryLanePorts
                .attachments(nodeId, incident).isEmpty()) return true;
        if (incident.size() != 2) return false;
        var first = outwardTangent(incident.get(0), nodeId);
        var second = outwardTangent(incident.get(1), nodeId);
        double lengths = first.horizontalLength() * second.horizontalLength();
        if (lengths == 0.0) return true;
        double dot = (first.x() * second.x() + first.z() * second.z()) / lengths;
        return dot > -Math.cos(Math.toRadians(5.0));
    }

    private static com.cookiecraftmods.roadbuilder.geometry.RoadVector outwardTangent(
            RoadSegment segment, RoadNodeId nodeId) {
        boolean start = segment.startNodeId().equals(nodeId);
        var tangent = segment.referenceGeometry().sample(
                start ? 0.0 : segment.referenceGeometry().length()
        ).tangent();
        return start ? tangent : tangent.scale(-1.0);
    }

    private static BlockPlacementPlan finalStateOverlay(
            ServerLevelPlacementBlockWorld world,
            PlacementOwnershipLedger ledger,
            Collection<PlacementOperationId> removedIds,
            Collection<BlockPlacementPlan> newPlans
    ) {
        Set<BlockPos> positions = new HashSet<>();
        removedIds.forEach(id -> ledger.operation(id)
                .ifPresent(operation -> positions.addAll(operation.positions())));
        newPlans.forEach(plan -> positions.addAll(plan.positions()));
        Map<BlockPos, BlockState> targets = new LinkedHashMap<>();
        for (BlockPos position : positions) {
            BlockState current = world.blockState(position);
            BlockState expected = ledger.expectedVisibleState(position).orElse(current);
            targets.put(position, BlockTransitionStateMatcher.matchesUpdateDrivenTarget(
                    current, expected)
                    ? stateAfterRemoving(ledger, position, removedIds, current)
                    : current);
        }
        for (BlockPlacementPlan plan : newPlans) {
            for (PlannedBlock block : plan.blocks()) {
                targets.put(block.position(), block.targetState());
            }
        }
        return BlockPlacementPlan.create(
                world.dimension(),
                targets.entrySet().stream()
                        .map(entry -> new PlannedBlock(entry.getKey(), entry.getValue()))
                        .toList()
        );
    }

    private static BlockState stateAfterRemoving(
            PlacementOwnershipLedger ledger,
            BlockPos position,
            Collection<PlacementOperationId> operationIds,
            BlockState fallback
    ) {
        PositionChangeStack stack = ledger.stack(position).orElse(null);
        if (stack == null) return fallback;
        BlockState result = stack.top().afterState();
        for (PlacementOperationId operationId : operationIds) {
            if (stack.layer(operationId).isEmpty()) continue;
            StackRemoval removal = stack.remove(operationId);
            if (removal.updatedStack().isPresent()) {
                stack = removal.updatedStack().orElseThrow();
                result = stack.top().afterState();
            } else {
                result = removal.removedLayer().beforeState();
                break;
            }
        }
        return result;
    }

    private static PlacementResultS2CPacket rejected(
            SegmentReplaceIntentC2SPacket packet,
            PlacementResultCode code
    ) {
        return PlacementResultS2CPacket.rejected(packet.requestId(), code);
    }

    private static PlacementResultS2CPacket rejected(
            SegmentDirectionInvertIntentC2SPacket packet,
            PlacementResultCode code
    ) {
        return PlacementResultS2CPacket.rejected(packet.requestId(), code);
    }
}
