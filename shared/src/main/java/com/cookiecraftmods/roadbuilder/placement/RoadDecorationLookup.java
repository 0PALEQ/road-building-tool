package com.cookiecraftmods.roadbuilder.placement;

import com.cookiecraftmods.roadbuilder.persistence.RoadTreeSchematics;
import com.cookiecraftmods.roadbuilder.preset.MedianTrees;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** Recovers the footprints of road decorations using recorded block ownership. */
final class RoadDecorationLookup {
    private final Function<BlockPos, BlockChangeLayer> retainedLayer;
    private final Function<BlockPos, List<BlockChangeLayer>> layerHistory;
    private final Function<BlockPos, BlockState> visibleState;
    private final Set<BlockPos> checkedBases = new HashSet<>();
    private final Set<BlockPos> treeBases = new HashSet<>();
    private final Map<BlockPos, List<PlannedBlock>> decorationsByPosition = new HashMap<>();

    RoadDecorationLookup(Function<BlockPos, BlockChangeLayer> retainedLayer,
            Function<BlockPos, List<BlockChangeLayer>> layerHistory,
            Function<BlockPos, BlockState> visibleState) {
        this.retainedLayer = retainedLayer;
        this.layerHistory = layerHistory;
        this.visibleState = visibleState;
    }

    List<PlannedBlock> decorationAt(BlockPos position) {
        BlockChangeLayer layer = retainedLayer.apply(position);
        if (layer == null || layer.afterState().isAir()) {
            return List.of();
        }

        Block block = layer.afterState().getBlock();
        Set<BlockPos> offsets = Templates.INDEX.offsetsByBlock().get(block);
        if (offsets == null || !visibleState.apply(position).is(block)) {
            return List.of();
        }

        for (BlockPos offset : offsets) {
            if (decorationsByPosition.containsKey(position)) {
                break;
            }
            BlockPos base = position.subtract(offset);
            if (!checkedBases.add(base)) {
                continue;
            }
            for (BlockChangeLayer baseLayer : layerHistory.apply(base)) {
                recordDecoration(base, baseLayer.afterState().getBlock());
            }
        }
        return decorationsByPosition.getOrDefault(position, List.of());
    }

    void collectRemoval(BlockPos position, Set<BlockPos> removed) {
        for (PlannedBlock block : decorationAt(position)) {
            BlockPos part = block.position();
            Block expected = block.targetState().getBlock();
            // A player can replace an individual block without changing its ownership history.
            if (isRecordedBlock(part, expected) && visibleState.apply(part).is(expected)) {
                removed.add(part);
            }
        }
    }

    boolean isTreeBase(BlockPos position) {
        BlockChangeLayer layer = retainedLayer.apply(position);
        return layer != null && MedianTreePlanner.isTrunk(layer.afterState().getBlock())
                && !decorationAt(position.immutable()).isEmpty() && treeBases.contains(position);
    }

    private void recordDecoration(BlockPos base, Block baseBlock) {
        for (List<PlannedBlock> template : Templates.INDEX.footprintsByBase().getOrDefault(baseBlock, List.of())) {
            // A neighboring road can already cover part of this decoration.
            // The complete footprint still exists in the ownership history.
            if (template.stream().allMatch(block ->
                    wasRecordedBlock(base.offset(block.position()), block.targetState().getBlock()))) {
                if (MedianTreePlanner.isTrunk(baseBlock)) {
                    treeBases.add(base);
                }
                List<PlannedBlock> decoration = template.stream().map(block ->
                        new PlannedBlock(base.offset(block.position()), block.targetState())).toList();
                for (PlannedBlock block : decoration) {
                    BlockPos position = block.position();
                    if (isRecordedBlock(position, block.targetState().getBlock())) {
                        decorationsByPosition.putIfAbsent(position, decoration);
                    }
                }
                return;
            }
        }
    }

    private boolean wasRecordedBlock(BlockPos position, Block block) {
        return layerHistory.apply(position).stream().anyMatch(layer -> layer.afterState().is(block));
    }

    private boolean isRecordedBlock(BlockPos position, Block block) {
        BlockChangeLayer layer = retainedLayer.apply(position);
        return layer != null && layer.afterState().is(block);
    }

    private record TemplateIndex(Map<Block, Set<BlockPos>> offsetsByBlock,
            Map<Block, List<List<PlannedBlock>>> footprintsByBase) {}

    private static final class Templates {
        private static final TemplateIndex INDEX = createIndex();

        private static TemplateIndex createIndex() {
            List<List<PlannedBlock>> templates = new ArrayList<>(StreetLampPlanner.lampTemplates());
            templates.addAll(RoadTreeSchematics.variants(MedianTrees.BIRCH));
            templates.addAll(RoadTreeSchematics.variants(MedianTrees.OAK));
            // A shorter layout can match part of a larger decoration at the same base.
            templates.sort(Comparator.<List<PlannedBlock>>comparingInt(List::size).reversed());

            Map<Block, Set<BlockPos>> offsetsByBlock = new HashMap<>();
            Map<Block, List<List<PlannedBlock>>> footprintsByBase = new HashMap<>();
            for (List<PlannedBlock> template : templates) {
                var base = template.stream().filter(block -> block.position().equals(BlockPos.ZERO)).findFirst();
                if (base.isEmpty()) {
                    continue;
                }
                var footprints = footprintsByBase.computeIfAbsent(base.orElseThrow().targetState().getBlock(),
                        ignored -> new ArrayList<>());
                for (Rotation rotation : Rotation.values()) {
                    List<PlannedBlock> footprint = template.stream()
                            .map(block -> new PlannedBlock(block.position().rotate(rotation), block.targetState()))
                            .toList();
                    footprints.add(footprint);
                    for (PlannedBlock block : footprint) {
                        offsetsByBlock.computeIfAbsent(block.targetState().getBlock(), ignored -> new HashSet<>())
                                .add(block.position());
                    }
                }
            }
            return new TemplateIndex(offsetsByBlock, footprintsByBase);
        }
    }
}
