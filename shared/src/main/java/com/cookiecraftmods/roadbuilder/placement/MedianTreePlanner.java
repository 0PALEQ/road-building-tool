package com.cookiecraftmods.roadbuilder.placement;

import com.cookiecraftmods.roadbuilder.geometry.RoadPoint;
import com.cookiecraftmods.roadbuilder.network.RoadSegment;
import com.cookiecraftmods.roadbuilder.network.RoadStructureSettings;
import com.cookiecraftmods.roadbuilder.persistence.RoadTreeSchematics;
import com.cookiecraftmods.roadbuilder.preset.MedianTrees;
import com.cookiecraftmods.roadbuilder.preset.RoadMaterialNoise;
import com.cookiecraftmods.roadbuilder.preset.RoadSurfaceBand;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class MedianTreePlanner {
    static final int SPACING = 20;

    private MedianTreePlanner() {}

    static List<RoadDecoration> plan(RoadDecorationPlacement placement, List<RoadSegment> segments) {
        List<RoadDecoration> trees = new ArrayList<>();
        Map<RoadDecorationStations.Endpoint, RoadDecorationStations.Spacing> continuingBands = new HashMap<>();
        for (RoadSegment segment : segments) {
            boolean tunnel = segment.presetSnapshot().structure().type() == RoadStructureSettings.Type.TUNNEL;
            int column = 0;
            for (RoadSurfaceBand band : segment.presetSnapshot().surfaceBands()) {
                if (hasTrees(band)) {
                    double center = (segment.presetSnapshot().surfaceBlockWidth() - band.width()) / 2.0 - column;
                    var start = new RoadDecorationStations.Endpoint(segment.roadId(), segment.startNodeId(), center);
                    var end = new RoadDecorationStations.Endpoint(segment.roadId(), segment.endNodeId(), center);
                    var spacing = continuingBands.getOrDefault(start, new RoadDecorationStations.Spacing(SPACING, 0));
                    continuingBands.put(end, RoadDecorationStations.visit(segment.referenceGeometry(), center, SPACING,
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
}
