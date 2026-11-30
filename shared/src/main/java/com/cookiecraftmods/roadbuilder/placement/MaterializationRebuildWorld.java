package com.cookiecraftmods.roadbuilder.placement;

import com.cookiecraftmods.roadbuilder.compat.MinecraftIds;
import com.cookiecraftmods.roadbuilder.network.RoadGraphSnapshot;
import com.cookiecraftmods.roadbuilder.network.RoadSegment;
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
import java.util.Set;

/** Read-only terrain and ownership view with any rebuilt operations virtually removed. */
public final class MaterializationRebuildWorld implements PlacementBlockWorld {
    private static final ResourceLocation DIRT = MinecraftIds.id("minecraft", "dirt");
    private static final ResourceLocation GRASS = MinecraftIds.id("minecraft", "grass_block");

    private final PlacementBlockWorld world;
    private final PlacementOwnershipLedger ledger;
    private final Set<PlacementOperationId> removedIds;
    private final RoadGraphSnapshot network;
    private final RoadDecorationLookup roadDecorations;
    private final Map<RoadMaterializationOwner, Set<ResourceLocation>> usedEmbankmentMaterials = new HashMap<>();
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
        this.world = java.util.Objects.requireNonNull(world, "world");
        this.ledger = java.util.Objects.requireNonNull(ledger, "ledger");
        this.removedIds = Set.copyOf(removedIds);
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
        for (PlacementOperationId id : removedIds) {
            if (stack.layer(id).isEmpty()) continue;
            StackRemoval removal = stack.remove(id);
            if (removal.updatedStack().isEmpty()) {
                return removal.removedLayer().beforeState();
            }
            stack = removal.updatedStack().orElseThrow();
        }
        return stack.top().afterState();
    }

    public boolean isMaterializedRoadPosition(BlockPos position) {
        BlockChangeLayer layer = retainedLayer(position);
        if (layer == null || layer.afterState().isAir()) return false;
        BlockState visible = blockState(position);
        return PlacementOwnershipLedger.protectsVisibleRoad(layer.afterState(), visible)
                && !isEmbankment(layer, visible)
                && !isRoadDecoration(position);
    }

    boolean isRoadDecoration(BlockPos position) {
        return roadDecorations != null && !roadDecorations.decorationAt(position).isEmpty();
    }

    void collectRoadDecorationRemoval(BlockPos position, Set<BlockPos> removed) {
        if (roadDecorations != null && !removed.contains(position)) {
            roadDecorations.collectRemoval(position, removed);
        }
    }

    private boolean isEmbankment(BlockChangeLayer layer, BlockState visible) {
        if (network == null || !visible.is(layer.afterState().getBlock())) return false;
        ResourceLocation material = visible.is(Blocks.DIRT) ? DIRT : visible.is(Blocks.GRASS_BLOCK) ? GRASS : null;
        if (material == null) return false;
        var owner = ledger.operation(layer.operationId()).flatMap(PlacementOperation::materializationOwner);
        return owner.isPresent()
                && !usedEmbankmentMaterials.computeIfAbsent(owner.orElseThrow(), this::surfaceSoils).contains(material);
    }

    private Set<ResourceLocation> surfaceSoils(RoadMaterializationOwner owner) {
        boolean junction = owner.type() == RoadMaterializationOwner.Type.NODE;
        List<RoadSegment> segments;
        if (junction) {
            var node = owner.nodeId();
            segments = network.segments().values().stream()
                    .filter(segment -> segment.startNodeId().equals(node) || segment.endNodeId().equals(node))
                    .toList();
        } else {
            var segment = network.segments().get(owner.segmentId());
            segments = segment == null ? List.of() : List.of(segment);
        }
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
                materials.add(style.pavementBlock());
                style.markingBlock().ifPresent(materials::add);
                style.crosswalkBlock().ifPresent(materials::add);
                style.stopLineBlock().ifPresent(materials::add);
            }
        }
        materials.retainAll(Set.of(DIRT, GRASS));
        return Set.copyOf(materials);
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
