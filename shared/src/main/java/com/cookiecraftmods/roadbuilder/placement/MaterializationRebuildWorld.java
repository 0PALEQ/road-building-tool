package com.cookiecraftmods.roadbuilder.placement;

import com.cookiecraftmods.roadbuilder.compat.MinecraftIds;
import com.cookiecraftmods.roadbuilder.geometry.RoadPoint;
import com.cookiecraftmods.roadbuilder.network.JunctionDefinition;
import com.cookiecraftmods.roadbuilder.network.JunctionSolveResult;
import com.cookiecraftmods.roadbuilder.network.JunctionSolver;
import com.cookiecraftmods.roadbuilder.network.PreparedRoadNetworkMutation;
import com.cookiecraftmods.roadbuilder.network.PreparedSegmentSplit;
import com.cookiecraftmods.roadbuilder.network.RoadGraphSnapshot;
import com.cookiecraftmods.roadbuilder.network.RoadNodeId;
import com.cookiecraftmods.roadbuilder.network.RoadSegmentId;
import com.cookiecraftmods.roadbuilder.network.RoadLane;
import com.cookiecraftmods.roadbuilder.network.RoadSegment;
import com.cookiecraftmods.roadbuilder.network.RoadStructureSettings;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Read-only terrain and ownership view with any rebuilt operations virtually removed. */
public final class MaterializationRebuildWorld implements PlacementBlockWorld {
    private static final ResourceLocation DIRT = MinecraftIds.id("minecraft", "dirt");
    private static final ResourceLocation GRASS = MinecraftIds.id("minecraft", "grass_block");
    private static final ConstructionLimits SURFACE_LOOKUP_LIMITS = new ConstructionLimits(
            ConstructionLimits.MAXIMUM_CONFIGURABLE_DISTANCE, Integer.MAX_VALUE,
            ConstructionLimits.MAXIMUM_CONFIGURABLE_TOUCHED_CHUNKS,
            ConstructionLimits.MAXIMUM_CONFIGURABLE_PLANNING_CANDIDATES);

    private final PlacementBlockWorld world;
    private final PlacementOwnershipLedger ledger;
    private final Set<PlacementOperationId> removedIds;
    private final RoadGraphSnapshot network;
    private final RoadDecorationLookup roadDecorations;
    private final Set<BlockPos> pierClearanceSurfaces;
    private final JunctionPlanning junctionPlanning;
    private final Map<RoadMaterializationOwner, Set<ResourceLocation>> surfaceSoils = new HashMap<>();
    private final Map<RoadMaterializationOwner, Optional<Set<BlockPos>>> surfaceFootprints = new HashMap<>();
    private final Map<RoadMaterializationOwner, Map<Long, Integer>> surfaceHeights = new HashMap<>();
    private final Map<RoadMaterializationOwner, RoadStructureProfile> laneProfiles = new HashMap<>();
    private final Map<RoadMaterializationOwner, Boolean> quayOwners = new HashMap<>();
    private final Map<BlockPos, BlockState> restoredStates = new HashMap<>();
    private Map<Long, Integer> restorationHeights;

    public MaterializationRebuildWorld(PlacementBlockWorld world,
            PlacementOwnershipLedger ledger, Collection<PlacementOperationId> removedIds) {
        this(world, ledger, removedIds, world instanceof MaterializationRebuildWorld view ? view.network : null);
    }

    public MaterializationRebuildWorld(PlacementBlockWorld world,
            PlacementOwnershipLedger ledger, Collection<PlacementOperationId> removedIds, RoadGraphSnapshot network) {
        this(world, ledger, removedIds, network,
                world instanceof MaterializationRebuildWorld view && view.roadDecorations != null,
                world instanceof MaterializationRebuildWorld view ? view.pierClearanceSurfaces : null,
                world instanceof MaterializationRebuildWorld view ? view.junctionPlanning : null);
    }

    private MaterializationRebuildWorld(PlacementBlockWorld world,
            PlacementOwnershipLedger ledger, Collection<PlacementOperationId> removedIds,
            RoadGraphSnapshot network, boolean clearRoadDecorations, Set<BlockPos> pierClearanceSurfaces,
            JunctionPlanning junctionPlanning) {
        this.ledger = java.util.Objects.requireNonNull(ledger, "ledger");
        java.util.Objects.requireNonNull(world, "world");
        if (world instanceof MaterializationRebuildWorld view && view.ledger == ledger) {
            this.world = view.world;
            Set<PlacementOperationId> allRemoved = new HashSet<>(view.removedIds);
            allRemoved.addAll(removedIds);
            this.removedIds = Set.copyOf(allRemoved);
        } else {
            this.world = world;
            this.removedIds = Set.copyOf(removedIds);
        }
        this.network = network;
        this.pierClearanceSurfaces = pierClearanceSurfaces;
        this.junctionPlanning = junctionPlanning;
        this.roadDecorations = clearRoadDecorations
                ? new RoadDecorationLookup(this::retainedLayer, this::layerHistory, this::blockState)
                : null;
    }

    public static MaterializationRebuildWorld forRoadConstruction(PlacementBlockWorld world,
            PlacementOwnershipLedger ledger, Collection<PlacementOperationId> removedIds) {
        return forRoadConstruction(world, ledger, removedIds,
                world instanceof MaterializationRebuildWorld view ? view.network : null);
    }

    public static MaterializationRebuildWorld forRoadConstruction(PlacementBlockWorld world,
            PlacementOwnershipLedger ledger, Collection<PlacementOperationId> removedIds, RoadGraphSnapshot network) {
        return new MaterializationRebuildWorld(world, ledger, removedIds, network, true,
                world instanceof MaterializationRebuildWorld view ? view.pierClearanceSurfaces : null,
                world instanceof MaterializationRebuildWorld view ? view.junctionPlanning : null);
    }

    public MaterializationRebuildWorld withPierRelocation() {
        return new MaterializationRebuildWorld(this, ledger, List.of(), network, roadDecorations != null,
                new HashSet<>(), junctionPlanning);
    }

    public MaterializationRebuildWorld withJunctionPlanning(PreparedRoadNetworkMutation mutation) {
        return withJunctionPlanning(mutation.placedSegments(), mutation.segmentSplits());
    }

    public MaterializationRebuildWorld withJunctionPlanning(
            Collection<RoadSegment> placed, Collection<PreparedSegmentSplit> splits
    ) {
        Map<RoadNodeId, RoadPoint> connections = new HashMap<>();
        for (RoadSegment segment : placed) {
            var geometry = segment.referenceGeometry();
            connections.putIfAbsent(segment.startNodeId(), geometry.start());
            connections.putIfAbsent(segment.endNodeId(), geometry.end());
        }
        Map<RoadSegmentId, List<RoadSegment>> splitChildren = new HashMap<>();
        splits.forEach(split -> splitChildren.put(split.original().id(), split.replacements()));
        return new MaterializationRebuildWorld(this, ledger, List.of(), network, roadDecorations != null,
                pierClearanceSurfaces, new JunctionPlanning(connections, splitChildren,
                        new HashMap<>(), new HashMap<>(), new HashMap<>()));
    }

    boolean canKeepJunctionShoulder(BlockPos floor, BlockPos shoulder) {
        if (network == null || junctionPlanning == null || !sharesRoadMaterialization(shoulder, floor)
                || !hasKnownRoadSurface(shoulder) || occupiesExistingVehicleLane(shoulder, 0)) {
            return false;
        }
        var owner = materializationOwner(retainedLayer(shoulder));
        if (owner.type() == RoadMaterializationOwner.Type.NODE) {
            return nearConnection(shoulder, owner.nodeId());
        }
        var segment = network.segments().get(owner.segmentId());
        if (segment == null) return false;
        return junctionPlanning.splitChildren().getOrDefault(segment.id(), List.of(segment)).stream()
                .anyMatch(child -> nearConnection(shoulder, child.startNodeId())
                        || nearConnection(shoulder, child.endNodeId()));
    }

    private boolean nearConnection(BlockPos position, RoadNodeId id) {
        RoadPoint point = junctionPlanning.connections().get(id);
        return point != null && Math.abs(point.y() - position.getY()) <= 2
                && Math.hypot(point.x() - position.getX() - 0.5, point.z() - position.getZ() - 0.5)
                        <= StraightRoadIntersectionMaterializer.MAXIMUM_LOCAL_FOOTPRINT_RADIUS;
    }

    boolean recoverLegacyJunctionSurface(BlockPos position, BlockState state) {
        if (junctionPlanning == null || network == null) return false;
        PositionChangeStack stack = ledger.stack(position).orElse(null);
        // An older junction rebuild could put its pavement in the approach's operation.
        // Leave stacked history and anything since changed by a player alone.
        if (stack == null || stack.layers().size() != 1 || removedIds.contains(stack.top().operationId())
                || !stack.top().beforeState().isAir() || !stack.top().afterState().equals(state)) return false;
        PlacementOperation operation = ledger.operation(stack.top().operationId()).orElseThrow();
        RoadMaterializationOwner owner = operation.materializationOwner().orElse(null);
        if (owner == null || owner.type() != RoadMaterializationOwner.Type.SEGMENT
                || junctionPlanning.splitChildren().containsKey(owner.segmentId())) return false;
        RoadSegment segment = network.segments().get(owner.segmentId());
        if (segment == null) return false;

        boolean besideJunction = false;
        for (RoadNodeId nodeId : List.of(segment.startNodeId(), segment.endNodeId())) {
            var node = network.nodes().get(nodeId);
            var junction = RoadMaterializationOwner.node(nodeId);
            if (node == null || ledger.operation(junction).isEmpty()
                    || Math.abs(node.position().y() - position.getY()) > 2
                    || Math.hypot(node.position().x() - position.getX() - 0.5,
                            node.position().z() - position.getZ() - 0.5)
                            > StraightRoadIntersectionMaterializer.MAXIMUM_LOCAL_FOOTPRINT_RADIUS) continue;
            List<RoadSegment> approaches = ownerSegments(junction);
            if (!supersededByJunction(junction, position)
                    && (approaches.stream().anyMatch(approach -> onOrNearPavement(
                            RoadMaterializationOwner.segment(approach.id()), position))
                        || onOrNearPavement(junction, position))) return false;
            besideJunction |= approaches.stream().anyMatch(approach ->
                    junctionPlanning.surfaceMaterials().computeIfAbsent(approach.id(), ignored ->
                            surfaceMaterials(approach)).contains(state.getBlock()));
        }
        if (!besideJunction || !junctionPlanning.liveFootprints().computeIfAbsent(operation.id(),
                ignored -> surfaceFootprints.computeIfAbsent(owner, this::surfaceFootprint)
                        .map(footprint -> operation.positions().stream().anyMatch(footprint::contains))
                        .orElse(false))) return false;
        junctionPlanning.recovered().put(position.immutable(), operation);
        return true;
    }

    private boolean supersededByJunction(RoadMaterializationOwner junction, BlockPos position) {
        BlockPos floor = position.below();
        BlockChangeLayer layer = retainedLayer(floor);
        if (layer == null || !junction.equals(materializationOwner(layer))
                || !isMaterializedRoadPosition(floor)) return false;
        return surfaceFootprints.computeIfAbsent(junction, this::surfaceFootprint)
                .map(footprint -> footprint.contains(floor) && !footprint.contains(position)).orElse(false);
    }

    private boolean onOrNearPavement(RoadMaterializationOwner owner, BlockPos position) {
        var footprint = surfaceFootprints.computeIfAbsent(owner, this::surfaceFootprint);
        if (footprint.isEmpty()) return true;
        for (BlockPos neighbor : BlockPos.betweenClosed(position.offset(-1, -2, -1), position.offset(1, 2, 1))) {
            if (footprint.orElseThrow().contains(neighbor)) return true;
        }
        return false;
    }

    private static Set<Block> surfaceMaterials(RoadSegment segment) {
        var preset = segment.presetSnapshot();
        var style = preset.intersectionStyle();
        Set<ResourceLocation> materials = new HashSet<>(preset.pavementBlocks());
        for (var column : preset.surfaceColumns()) {
            materials.addAll(column.blocks());
            materials.addAll(column.underlayBlocks());
        }
        materials.add(style.pavementBlock());
        style.markingBlock().ifPresent(materials::add);
        style.crosswalkBlock().ifPresent(materials::add);
        style.stopLineBlock().ifPresent(materials::add);
        Set<Block> blocks = new HashSet<>();
        for (var id : materials) {
            BuiltInRegistries.BLOCK.getOptional(id).ifPresent(block -> {
                blocks.add(block);
                RoadBlockStateFactory.slabCompanion(block.defaultBlockState())
                        .ifPresent(companion -> blocks.add(companion.getBlock()));
            });
        }
        return blocks;
    }

    List<MaterializationPartition> releaseRecoveredSurface(BlockPlacementPlan plan,
            List<MaterializationPartition> existingPatches) {
        if (junctionPlanning == null || junctionPlanning.recovered().isEmpty()) return existingPatches;
        Map<PlacementOperation, List<BlockPos>> removals = new java.util.LinkedHashMap<>();
        for (PlannedBlock block : plan.blocks()) {
            PlacementOperation operation = junctionPlanning.recovered().get(block.position());
            if (operation != null) {
                removals.computeIfAbsent(operation, ignored -> new java.util.ArrayList<>()).add(block.position());
            }
        }
        Map<PlacementOperationId, MaterializationPartition> patches = new java.util.LinkedHashMap<>();
        existingPatches.forEach(patch -> patches.put(patch.operationId(), patch));
        removals.forEach((operation, positions) -> {
            MaterializationPartition existing = patches.get(operation.id());
            List<BlockPos> additions = existing == null ? List.of() : existing.positions();
            if (existing != null) positions.addAll(existing.removedPositions());
            var removed = positions.stream().distinct().toList();
            patches.put(operation.id(), new MaterializationPartition(operation.id(),
                    operation.materializationOwner().orElseThrow(), additions, removed));
        });
        return List.copyOf(patches.values());
    }

    private record JunctionPlanning(Map<RoadNodeId, RoadPoint> connections,
                                    Map<RoadSegmentId, List<RoadSegment>> splitChildren,
                                    Map<BlockPos, PlacementOperation> recovered,
                                          Map<PlacementOperationId, Boolean> liveFootprints,
                                          Map<RoadSegmentId, Set<Block>> surfaceMaterials) {}

    boolean canRelocatePier(BlockPos position) {
        return pierClearanceSurfaces != null && roadPierAt(position) != null;
    }

    void recordPierClearanceSurfaces(BlockPlacementPlan surface) {
        if (pierClearanceSurfaces != null) pierClearanceSurfaces.addAll(BlockPositionSets.nonAirTargets(surface));
    }

    Set<BlockPos> pierClearanceSurfaces() {
        return pierClearanceSurfaces == null ? Set.of() : pierClearanceSurfaces;
    }

    @Override
    public ResourceKey<Level> dimension() {
        return world.dimension();
    }

    @Override
    public int minimumBuildHeight() {
        return world.minimumBuildHeight();
    }

    @Override
    public int maximumBuildHeight() { return world.maximumBuildHeight(); }

    @Override
    public int highestBlockY(int x, int z) {
        if (removedIds.isEmpty()) return world.highestBlockY(x, z);
        if (restorationHeights == null) {
            restorationHeights = new HashMap<>();
            for (var id : removedIds) {
                ledger.operation(id).ifPresent(operation -> {
                    for (BlockPos position : operation.positions()) {
                        long column = columnKey(position.getX(), position.getZ());
                        restorationHeights.merge(column, position.getY(), Math::max);
                    }
                });
            }
        }
        return Math.max(world.highestBlockY(x, z),
                restorationHeights.getOrDefault(columnKey(x, z), minimumBuildHeight() - 1));
    }

    private static long columnKey(int x, int z) {
        return ((long) x << 32) | (z & 0xffffffffL);
    }

    @Override
    public BlockState blockState(BlockPos position) {
        if (removedIds.isEmpty()) return world.blockState(position);
        return restoredStates.computeIfAbsent(position.immutable(), this::restoreState);
    }

    private BlockState restoreState(BlockPos position) {
        BlockState current = world.blockState(position);
        PositionChangeStack stack = ledger.stack(position).orElse(null);
        if (stack == null || !BlockTransitionStateMatcher.matchesUpdateDrivenTarget(
                current, stack.top().afterState())) {
            return current;
        }
        for (BlockChangeLayer layer : stack.layers()) {
            if (!removedIds.contains(layer.operationId())) continue;
            StackRemoval removal = stack.remove(layer.operationId());
            if (removal.wasTop()) return removal.removedLayer().beforeState();
            stack = removal.updatedStack().orElseThrow();
        }
        return current;
    }

    public boolean isMaterializedRoadPosition(BlockPos position) {
        BlockChangeLayer layer = retainedLayer(position);
        if (layer == null || layer.afterState().isAir()) return false;
        BlockState visible = blockState(position);
        return PlacementOwnershipLedger.protectsVisibleRoad(layer.afterState(), visible)
                && !isEmbankment(position, layer, visible)
                && !isRoadDecoration(position);
    }

    boolean hasConflictingRoadLayer(BlockPos position, BlockState visible) {
        BlockChangeLayer layer = retainedLayer(position);
        return layer != null && !layer.afterState().isAir()
                && !PlacementOwnershipLedger.protectsVisibleRoad(layer.afterState(), visible);
    }

    boolean isRoadDecoration(BlockPos position) {
        return roadDecorations != null && !roadDecorations.decorationAt(position).isEmpty();
    }

    boolean isRoadTreeBase(BlockPos position) {
        return roadDecorations != null && roadDecorations.isTreeBase(position);
    }

    void collectRoadDecorationRemoval(BlockPos position, Set<BlockPos> removed) {
        if (roadDecorations != null && !removed.contains(position)) {
            roadDecorations.collectRemoval(position, removed);
        }
    }

    private boolean isEmbankment(BlockPos position, BlockChangeLayer layer, BlockState visible) {
        BlockState placed = layer.afterState();
        ResourceLocation material = placed.is(Blocks.DIRT) ? DIRT : placed.is(Blocks.GRASS_BLOCK) ? GRASS : null;
        if (material == null || network == null
                || !BlockTransitionStateMatcher.matchesUpdateDrivenTarget(visible, placed)) return false;
        var owner = materializationOwner(layer);
        if (owner == null) return false;
        // A preset can use the same soil for its surface and the fill below or beside it.
        return !surfaceSoils.computeIfAbsent(owner, this::surfaceSoils).contains(material)
                || surfaceFootprints.computeIfAbsent(owner, this::surfaceFootprint)
                        .map(footprint -> !footprint.contains(position)).orElse(false);
    }

    boolean hasKnownRoadSurface(BlockPos position) {
        var layer = retainedLayer(position);
        var owner = layer == null ? null : materializationOwner(layer);
        return network != null && owner != null && surfaceFootprints.computeIfAbsent(owner, this::surfaceFootprint)
                .map(footprint -> footprint.contains(position)).orElse(false);
    }

    boolean occupiesExistingVehicleLane(BlockPos position, int clearanceHeight) {
        if (network == null) return false;
        for (int height = 0; height <= clearanceHeight; height++) {
            BlockPos surface = position.below(height);
            BlockChangeLayer layer = retainedLayer(surface);
            if (layer == null || layer.afterState().isAir()) continue;
            RoadMaterializationOwner owner = materializationOwner(layer);
            if (owner != null && PlacementOwnershipLedger.protectsVisibleRoad(layer.afterState(), blockState(surface))
                    && laneProfiles.computeIfAbsent(owner, key -> new RoadStructureProfile(ownerSegments(key).stream()
                            .map(RoadStructurePlanner.StructureSpan::forSegment).toList()))
                            .occupiesVehicleLane(position, clearanceHeight)) {
                return true;
            }
        }
        return false;
    }

    PlacementOperation roadPierAt(BlockPos position) {
        BlockChangeLayer layer = retainedLayer(position);
        if (network == null || layer == null || !layer.afterState().is(Blocks.STONE_BRICKS)
                || !blockState(position).equals(layer.afterState()) || hasBlockEntity(position)) return null;
        PlacementOperation operation = ledger.operation(layer.operationId()).orElse(null);
        if (operation == null || operation.materializationOwner().isEmpty()) return null;
        RoadMaterializationOwner owner = operation.materializationOwner().orElseThrow();
        int deckY = pierDeckY(owner, position);
        return position.getY() < deckY - RoadStructurePlanner.DECK_THICKNESS ? operation : null;
    }

    int pierDeckY(RoadMaterializationOwner owner, BlockPos position) {
        int deckY = surfaceY(owner, position);
        if (deckY == minimumBuildHeight()) return deckY;
        // Half-block slopes and merged deck bands can put the built soffit a block
        // above or below the pavement column rasterized from the current preset.
        for (int offset : new int[]{0, 1, -1}) {
            int y = deckY + offset;
            BlockPos base = new BlockPos(position.getX(), y - RoadStructurePlanner.DECK_THICKNESS, position.getZ());
            BlockChangeLayer layer = retainedLayer(base);
            if (layer != null && owner.equals(materializationOwner(layer))) {
                BlockState soffit = blockState(base);
                if (soffit.is(Blocks.SMOOTH_STONE)) return y;
            }
        }
        return minimumBuildHeight();
    }

    BlockChangeLayer retainedChange(BlockPos position) {
        return retainedLayer(position);
    }

    boolean isSolidBaseFoundation(BlockPos position) {
        if (network == null) return false;
        var layer = retainedLayer(position);
        var owner = layer == null ? null : materializationOwner(layer);
        if (owner == null || owner.type() != RoadMaterializationOwner.Type.SEGMENT) return false;
        var segment = network.segments().get(owner.segmentId());
        if (segment == null || segment.presetSnapshot().structure().type() != RoadStructureSettings.Type.SOLID_BASE) {
            return false;
        }
        if (position.getY() < surfaceY(owner, position)) return true;

        // A solid base can extend outside the rasterized surface at the edge of a junction.
        // A continuous owned block directly above closes this column to traffic.
        BlockPos above = position.above();
        BlockState cap = blockState(above);
        return (cap.blocksMotion() || cap.getBlock() instanceof net.minecraft.world.level.block.SlabBlock)
                && cap.getFluidState().isEmpty() && sharesRoadMaterialization(above, position);
    }

    boolean isBelowOrBesideQuay(BlockPos position) {
        if (network == null) return false;
        var layer = retainedLayer(position);
        var owner = layer == null ? null : materializationOwner(layer);
        if (owner == null || !quayOwners.computeIfAbsent(owner, key -> ownerSegments(key).stream().anyMatch(segment ->
                segment.presetSnapshot().structure().quaySide() != RoadStructureSettings.QuaySide.NONE))) {
            return false;
        }
        if (surfaceFootprints.computeIfAbsent(owner, this::surfaceFootprint).isEmpty()) return false;
        return position.getY() < surfaceHeights(owner).getOrDefault(
                columnKey(position.getX(), position.getZ()), Integer.MAX_VALUE);
    }

    int surfaceY(RoadMaterializationOwner owner, BlockPos position) {
        return surfaceHeights(owner).getOrDefault(columnKey(position.getX(), position.getZ()), minimumBuildHeight());
    }

    private Map<Long, Integer> surfaceHeights(RoadMaterializationOwner owner) {
        return surfaceHeights.computeIfAbsent(owner, key -> {
            Map<Long, Integer> heights = new HashMap<>();
            surfaceFootprints.computeIfAbsent(key, this::surfaceFootprint).ifPresent(positions ->
                    positions.forEach(surface -> heights.merge(columnKey(surface.getX(), surface.getZ()),
                            surface.getY(), Math::min)));
            return heights;
        });
    }

    private RoadMaterializationOwner materializationOwner(BlockChangeLayer layer) {
        return ledger.operation(layer.operationId()).flatMap(PlacementOperation::materializationOwner).orElse(null);
    }

    private Set<ResourceLocation> surfaceSoils(RoadMaterializationOwner owner) {
        boolean junction = owner.type() == RoadMaterializationOwner.Type.NODE;
        List<RoadSegment> segments = ownerSegments(owner);
        // Without the owning surface recipe, a soil block could be pavement or a median.
        if (segments.isEmpty()) return Set.of(DIRT, GRASS);

        var materials = new HashSet<ResourceLocation>();
        for (RoadSegment segment : segments) {
            var preset = segment.presetSnapshot();
            for (var column : preset.surfaceColumns()) {
                materials.addAll(column.blocks());
                materials.addAll(column.underlayBlocks());
            }
            if (junction) {
                var style = preset.intersectionStyle();
                materials.addAll(preset.pavementBlocks());
                materials.add(style.pavementBlock());
                style.markingBlock().ifPresent(materials::add);
                style.crosswalkBlock().ifPresent(materials::add);
                style.stopLineBlock().ifPresent(materials::add);
            }
        }
        materials.retainAll(Set.of(DIRT, GRASS));
        return Set.copyOf(materials);
    }

    private List<RoadSegment> ownerSegments(RoadMaterializationOwner owner) {
        if (owner.type() == RoadMaterializationOwner.Type.SEGMENT) {
            var segment = network.segments().get(owner.segmentId());
            return segment == null ? List.of() : List.of(segment);
        }
        var node = owner.nodeId();
        return network.segments().values().stream()
                .filter(segment -> segment.startNodeId().equals(node) || segment.endNodeId().equals(node))
                .toList();
    }

    private Optional<Set<BlockPos>> surfaceFootprint(RoadMaterializationOwner owner) {
        List<RoadSegment> segments = ownerSegments(owner);
        BlockPlanResult surface;
        if (owner.type() == RoadMaterializationOwner.Type.SEGMENT) {
            if (segments.isEmpty()) return Optional.empty();
            surface = new StraightRoadSegmentMaterializer().plan(dimension(), segments.get(0), SURFACE_LOOKUP_LIMITS);
        } else {
            var node = network.nodes().get(owner.nodeId());
            if (node == null) return Optional.empty();
            if (SmoothRoadTransitionMaterializer.supports(node, segments)) {
                surface = new SmoothRoadTransitionMaterializer().plan(dimension(), node, segments,
                        SURFACE_LOOKUP_LIMITS.maximumAffectedBlocks(), SURFACE_LOOKUP_LIMITS.maximumPlanningCandidates());
                return surface instanceof BlockPlanResult.Success success
                        ? Optional.of(BlockPositionSets.nonAirTargets(success.plan())) : Optional.empty();
            }
            var definition = network.junctionDefinitions().getOrDefault(node.id(), JunctionDefinition.automatic(node.id()));
            if (!(new JunctionSolver().solve(node, segments, definition) instanceof JunctionSolveResult.Success solved)) {
                return Optional.empty();
            }
            var primary = solved.approaches().stream().filter(approach -> approach.primary())
                    .map(approach -> approach.segment()).findFirst().orElse(segments.get(0));
            var lanes = segments.stream().flatMap(segment -> segment.lanes().stream())
                    .map(RoadLane::id).collect(Collectors.toSet());
            var connectors = network.connectors().values().stream()
                    .filter(connector -> lanes.contains(connector.fromLaneId()) && lanes.contains(connector.toLaneId()))
                    .toList();
            surface = new StraightRoadIntersectionMaterializer().planWithMarkings(dimension(), node, segments,
                    primary, SURFACE_LOOKUP_LIMITS.maximumAffectedBlocks(),
                    SURFACE_LOOKUP_LIMITS.maximumPlanningCandidates(), definition, connectors);
        }
        return surface instanceof BlockPlanResult.Success success
                ? Optional.of(BlockPositionSets.nonAirTargets(success.plan())) : Optional.empty();
    }

    boolean sharesRoadMaterialization(BlockPos surface, BlockPos support) {
        BlockChangeLayer upper = retainedLayer(surface);
        BlockChangeLayer lower = retainedLayer(support);
        return upper != null && lower != null && upper.operationId().equals(lower.operationId())
                && ledger.operation(upper.operationId()).flatMap(PlacementOperation::materializationOwner).isPresent()
                && BlockTransitionStateMatcher.matchesUpdateDrivenTarget(blockState(surface), upper.afterState())
                && BlockTransitionStateMatcher.matchesUpdateDrivenTarget(blockState(support), lower.afterState());
    }

    boolean isTunnelWallOpening(BlockPos wall, BlockPos pavement) {
        int roofOffset = RoadTunnelPlanner.FREE_HEIGHT + 1;
        BlockPos lintel = wall.above(roofOffset);
        BlockPos roof = pavement.above(roofOffset);
        return hasKnownRoadSurface(pavement) && !hasKnownRoadSurface(wall)
                && blockState(lintel).is(Blocks.POLISHED_ANDESITE)
                && blockState(roof).is(Blocks.POLISHED_ANDESITE)
                && sharesRoadMaterialization(wall, pavement)
                && sharesRoadMaterialization(wall, lintel)
                && sharesRoadMaterialization(wall, roof);
    }

    private List<BlockChangeLayer> layerHistory(BlockPos position) {
        return ledger.stack(position).map(PositionChangeStack::layers).orElse(List.of());
    }

    private BlockChangeLayer retainedLayer(BlockPos position) {
        var stack = ledger.stack(position).orElse(null);
        if (stack == null) return null;
        for (int index = stack.layers().size() - 1; index >= 0; index--) {
            var layer = stack.layers().get(index);
            if (!removedIds.contains(layer.operationId())) {
                return layer;
            }
        }
        return null;
    }

    @Override
    public boolean canClearBeeNest(BlockPos position, BlockState state) {
        return world.canClearBeeNest(position, state);
    }

    @Override
    public BlockEntityClearance blockEntityClearance() {
        return world.blockEntityClearance();
    }

    @Override
    public boolean canClearBlockEntityForPlacement(BlockPos position, BlockState state) {
        return world.canClearBlockEntityForPlacement(position, state);
    }

    @Override
    public boolean hasBlockEntity(BlockPos position) {
        return world.hasBlockEntity(position);
    }

    @Override
    public boolean setBlockState(BlockPos position, BlockState state) {
        throw new UnsupportedOperationException("Rebuild planning must not modify the world");
    }
}
