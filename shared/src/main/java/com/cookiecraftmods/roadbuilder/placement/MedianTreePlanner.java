package com.cookiecraftmods.roadbuilder.placement;

import com.cookiecraftmods.roadbuilder.geometry.RoadPoint;
import com.cookiecraftmods.roadbuilder.network.RoadSegment;
import com.cookiecraftmods.roadbuilder.network.RoadStructureSettings;
import com.cookiecraftmods.roadbuilder.persistence.RoadTreeSchematics;
import com.cookiecraftmods.roadbuilder.preset.MedianTrees;
import com.cookiecraftmods.roadbuilder.preset.RoadMaterialNoise;
import com.cookiecraftmods.roadbuilder.preset.RoadSurfaceBand;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class MedianTreePlanner {
    private MedianTreePlanner() {}

    static List<RoadDecoration> plan(RoadDecorationPlacement placement, List<RoadSegment> segments) {
        List<RoadDecoration> trees = new ArrayList<>();
        Map<TreeRowEndpoint, RoadDecorationStations.Spacing> continuingBands = new HashMap<>();
        for (RoadSegment segment : segments) {
            boolean tunnel = segment.presetSnapshot().structure().type() == RoadStructureSettings.Type.TUNNEL;
            int interval = segment.presetSnapshot().structure().decorationSpacing().trees();
            int column = 0;
            for (RoadSurfaceBand band : segment.presetSnapshot().surfaceBands()) {
                if (hasTrees(band)) {
                    double center = (segment.presetSnapshot().surfaceBlockWidth() - band.width()) / 2.0 - column;
                    var start = new TreeRowEndpoint(new RoadDecorationStations.Endpoint(
                            segment.roadId(), segment.startNodeId(), center), interval);
                    var end = new TreeRowEndpoint(new RoadDecorationStations.Endpoint(
                            segment.roadId(), segment.endNodeId(), center), interval);
                    var spacing = continuingBands.getOrDefault(start, new RoadDecorationStations.Spacing(interval, 0));
                    continuingBands.put(end, RoadDecorationStations.visit(segment.referenceGeometry(), center, interval,
                            spacing, (sample, station) -> {
                                if (!tunnel) {
                                    RoadDecoration tree = treeAt(placement, sample.position(), band, station);
                                    if (tree != null) {
                                        trees.add(tree);
                                    }
                                }
                            }));
                }
                column += band.width();
            }
        }
        return List.copyOf(trees);
    }

    static boolean hasTrees(RoadSurfaceBand band) {
        return band.medianTrees() != MedianTrees.OFF && band.width() >= MedianTrees.MINIMUM_WIDTH;
    }

    static boolean isTrunk(Block block) {
        return block == Blocks.BIRCH_WOOD || block == Blocks.OAK_WOOD;
    }

    private static RoadDecoration treeAt(RoadDecorationPlacement placement, RoadPoint site,
            RoadSurfaceBand band, int station) {
        BlockPos approximate = RoadDecorationPlacement.approximateGround(site);
        BlockPos ground = null;
        for (BlockPos candidate : List.of(approximate, approximate.above(), approximate.below())) {
            BlockState state = placement.plannedState(candidate);
            if (placement.isSurface(candidate) && state != null && state.blocksMotion()
                    && RoadStructurePlanner.matchesBandMaterial(state, band)) {
                ground = candidate;
                break;
            }
        }
        if (ground == null) {
            return null;
        }

        MedianTrees species = band.medianTrees();
        if (species == MedianTrees.MIXED) {
            species = station % 2 == 0 ? MedianTrees.BIRCH : MedianTrees.OAK;
        }
        List<List<PlannedBlock>> variants = RoadTreeSchematics.variants(species);
        if (variants.isEmpty()) {
            return null;
        }
        BlockPos trunk = ground.above();
        int variant = RoadMaterialNoise.sampleIndex(trunk.getX(), trunk.getY(), trunk.getZ(), variants.size());
        Rotation[] rotations = Rotation.values();
        Rotation rotation = rotations[RoadMaterialNoise.sampleIndex(
                trunk.getX(), trunk.getY() + 1, trunk.getZ(), rotations.length)];
        return placement.place(ground, variants.get(variant), rotation, Set.of());
    }

    private record TreeRowEndpoint(RoadDecorationStations.Endpoint endpoint, int interval) {}
}
