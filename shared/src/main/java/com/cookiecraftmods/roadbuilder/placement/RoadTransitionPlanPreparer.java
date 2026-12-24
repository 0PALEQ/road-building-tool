package com.cookiecraftmods.roadbuilder.placement;

import com.cookiecraftmods.roadbuilder.network.RoadNode;
import com.cookiecraftmods.roadbuilder.network.RoadSegment;
import com.cookiecraftmods.roadbuilder.network.RoadStructureSettings;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.util.List;
import java.util.ArrayList;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

public final class RoadTransitionPlanPreparer {
    public BlockPlanResult plan(
            ResourceKey<Level> dimension,
            RoadNode node,
            List<RoadSegment> incident,
            PlacementBlockWorld world,
            Predicate<BlockPos> protectedPosition,
            ConstructionLimits limits
    ) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(protectedPosition, "protectedPosition");
        Objects.requireNonNull(limits, "limits");
        BlockPlanResult surface = new SmoothRoadTransitionMaterializer().plan(
                dimension,
                node,
                incident,
                limits.maximumAffectedBlocks(),
                limits.maximumPlanningCandidates()
        );
        if (!(surface instanceof BlockPlanResult.Success transition)) {
            return surface;
        }
        return complete(transition.plan(), node, incident, world, protectedPosition, limits);
    }

    public BlockPlanResult complete(
            BlockPlacementPlan surfacePlan,
            RoadNode node,
            List<RoadSegment> incident,
            PlacementBlockWorld world,
            Predicate<BlockPos> protectedPosition,
            ConstructionLimits limits
    ) {
        var dimension = surfacePlan.dimension();
        List<RoadStructurePlanner.StructureSpan> structureSpans = incident
                .stream()
                .map(RoadStructurePlanner.StructureSpan::forSegment)
                .toList();
        RoadStructurePlanner structurePlanner = new RoadStructurePlanner();
        surfacePlan = structurePlanner.prepareStructureSurface(
                surfacePlan, structureSpans, world, protectedPosition);
        BlockPlanResult structures = structurePlanner.addJunctionStructures(
                surfacePlan,
                world,
                structureSpans,
                protectedPosition,
                limits.maximumAffectedBlocks()
        );
        if (!(structures instanceof BlockPlanResult.Success structured)) {
            return structures;
        }
        Set<BlockPos> structurePositions = BlockPositionSets.copyOf(
                structured.plan().positions()
        );
        var tunnel = incident.stream().anyMatch(segment ->
                segment.presetSnapshot().structure().type() == RoadStructureSettings.Type.TUNNEL)
                ? new RoadTunnelPlanner().addTunnels(surfacePlan, incident, world, protectedPosition,
                        limits.maximumAffectedBlocks(), false, Set.of()) : null;
        if (tunnel != null && tunnel.plan().isEmpty()) {
            return new BlockPlanResult.Failure(BlockPlanFailureCode.BLOCK_LIMIT_EXCEEDED);
        }
        BlockPlanResult clearance = new RoadClearancePlanner().addClearance(
                surfacePlan,
                world,
                position -> protectedPosition.test(position)
                        || structurePositions.contains(position)
                        || (tunnel != null && tunnel.protectedRoofPositions().contains(position)),
                limits.maximumAffectedBlocks()
        );
        if (!(clearance instanceof BlockPlanResult.Success cleared)) {
            return clearance;
        }
        List<LayeredBlockPlan> layers = new ArrayList<>(List.of(
                        new LayeredBlockPlan(
                                structured.plan(),
                                MaterialLayer.ROAD_STRUCTURE,
                                "transition-structure",
                                node.id().toString()
                        ),
                        new LayeredBlockPlan(
                                cleared.plan(),
                                MaterialLayer.JUNCTION_SURFACE,
                                "transition",
                                node.id().toString()
                        )
        ));
        if (tunnel != null) {
            layers.add(new LayeredBlockPlan(tunnel.plan().orElseThrow(),
                    MaterialLayer.TUNNEL, "junction-tunnel", node.id().toString()));
        }
        return BlockPlacementPlans.preserveSolidBlockEntityFloor(
                BlockPlacementPlans.mergeLayered(dimension, layers), surfacePlan, world);
    }
}
