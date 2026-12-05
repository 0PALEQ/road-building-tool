package com.cookiecraftmods.roadbuilder.placement;

import com.cookiecraftmods.roadbuilder.compat.MinecraftIds;
import com.cookiecraftmods.roadbuilder.network.JunctionDefinition;
import com.cookiecraftmods.roadbuilder.network.JunctionSolveResult;
import com.cookiecraftmods.roadbuilder.network.JunctionSolver;
import com.cookiecraftmods.roadbuilder.network.RoadGraphSnapshot;
import com.cookiecraftmods.roadbuilder.network.RoadLane;
import com.cookiecraftmods.roadbuilder.network.RoadSegment;
import com.cookiecraftmods.roadbuilder.network.RoadStructureSettings;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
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
    private final Map<RoadMaterializationOwner, Set<ResourceLocation>> surfaceSoils = new HashMap<>();
    private final Map<RoadMaterializationOwner, Optional<Set<BlockPos>>> surfaceFootprints = new HashMap<>();
    private final Map<RoadMaterializationOwner, Map<Long, Integer>> solidBaseSurfaceHeights = new HashMap<>();
    private final Map<BlockPos, BlockState> restoredStates = new HashMap<>();
    private Map<Long, Integer> restorationHeights;

    public MaterializationRebuildWorld(PlacementBlockWorld world,
            PlacementOwnershipLedger ledger, Collection<PlacementOperationId> removedIds) {
        this(world, ledger, removedIds, world instanceof MaterializationRebuildWorld view ? view.network : null);
    }

    public MaterializationRebuildWorld(PlacementBlockWorld world,
            PlacementOwnershipLedger ledger, Collection<PlacementOperationId> removedIds, RoadGraphSnapshot network) {
        this(world, ledger, removedIds, network,
                world instanceof MaterializationRebuildWorld view && view.roadDecorations != null);
    }

    private MaterializationRebuildWorld(PlacementBlockWorld world,
            PlacementOwnershipLedger ledger, Collection<PlacementOperationId> removedIds,
            RoadGraphSnapshot network, boolean clearRoadDecorations) {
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
        return new MaterializationRebuildWorld(world, ledger, removedIds, network, true);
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

    boolean isSolidBaseFoundation(BlockPos position) {
        if (network == null) return false;
        var layer = retainedLayer(position);
        var owner = layer == null ? null : materializationOwner(layer);
        if (owner == null || owner.type() != RoadMaterializationOwner.Type.SEGMENT) return false;
        var segment = network.segments().get(owner.segmentId());
        if (segment == null || segment.presetSnapshot().structure().type() != RoadStructureSettings.Type.SOLID_BASE) {
            return false;
        }
        Map<Long, Integer> surfaceHeights = solidBaseSurfaceHeights.computeIfAbsent(owner, key -> {
            Map<Long, Integer> heights = new HashMap<>();
            surfaceFootprints.computeIfAbsent(key, this::surfaceFootprint).ifPresent(positions ->
                    positions.forEach(surface -> heights.merge(columnKey(surface.getX(), surface.getZ()),
                            surface.getY(), Math::min)));
            return heights;
        });
        return position.getY() < surfaceHeights.getOrDefault(
                columnKey(position.getX(), position.getZ()), minimumBuildHeight());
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
    public boolean hasBlockEntity(BlockPos position) {
        return world.hasBlockEntity(position);
    }

    @Override
    public boolean setBlockState(BlockPos position, BlockState state) {
        throw new UnsupportedOperationException("Rebuild planning must not modify the world");
    }
}
