package com.cookiecraftmods.roadbuilder.placement;

import com.cookiecraftmods.roadbuilder.geometry.RoadPoint;
import com.cookiecraftmods.roadbuilder.geometry.PathSample;
import com.cookiecraftmods.roadbuilder.geometry.ReferenceGeometry;
import com.cookiecraftmods.roadbuilder.network.ApproachEnd;
import com.cookiecraftmods.roadbuilder.geometry.RoadVector;
import com.cookiecraftmods.roadbuilder.network.RoadNode;
import com.cookiecraftmods.roadbuilder.network.RoadSegment;
import com.cookiecraftmods.roadbuilder.network.JunctionDefinition;
import com.cookiecraftmods.roadbuilder.network.JunctionSolveResult;
import com.cookiecraftmods.roadbuilder.network.JunctionSolver;
import com.cookiecraftmods.roadbuilder.network.SolvedJunctionApproach;
import com.cookiecraftmods.roadbuilder.preset.IntersectionControl;
import com.cookiecraftmods.roadbuilder.preset.RoadSurfaceRole;
import com.cookiecraftmods.roadbuilder.preset.RoadSurfaceBand;
import com.cookiecraftmods.roadbuilder.preset.RoadSurfaceColumn;
import com.cookiecraftmods.roadbuilder.preset.RoadMarkingPattern;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.ToDoubleBiFunction;

public final class JunctionMarkingMaterializer {
    private static final int[] CROSSWALK_DISTANCES = {2, 4};
    private static final int STOP_LINE_DISTANCE = 6;

    public BlockPlanResult plan(
            ResourceKey<Level> dimension,
            RoadNode node,
            List<RoadSegment> incidentSegments,
            JunctionDefinition definition,
            int maximumAffectedBlocks
    ) {
        JunctionSolveResult solved = new JunctionSolver().solve(
                node,
                incidentSegments,
                definition
        );
        if (solved instanceof JunctionSolveResult.Failure) {
            return new BlockPlanResult.Failure(
                    BlockPlanFailureCode.INVALID_GEOMETRY
            );
        }
        List<SolvedJunctionApproach> approaches =
                ((JunctionSolveResult.Success) solved).approaches();
        boolean largeIntersection = approaches.size() >= 4
                || approaches.stream().mapToDouble(approach ->
                        approach.drivableHalfWidth() * 2.0).max().orElse(0.0)
                        >= 9.0;
        JunctionSurfaceElevation elevation = new JunctionSurfaceElevation(node, incidentSegments);
        Map<BlockPos, PlannedBlock> crosswalkClearZones =
                new LinkedHashMap<>();
        Map<BlockPos, PlannedBlock> crosswalks = new LinkedHashMap<>();
        for (SolvedJunctionApproach approach : approaches) {
            if (!approach.crosswalk()) {
                continue;
            }
            int maximumDistance = Math.max(
                    1,
                    (int) Math.floor(
                            approach.segment().referenceGeometry().length()
                                    - 1.0
                    )
            );
            int crosswalkDistance = Math.min(
                    maximumDistance,
                    Math.max(1, (int) Math.ceil(approach.trimDistance())) + 1
            );
            int crosswalkRows = largeIntersection ? 3 : 2;
            var materials = crosswalkSection(approach.segment());
            if (materials.materials() instanceof RoadSurfaceResolver.Result.Failure failure) {
                return new BlockPlanResult.Failure(failure.code());
            }
            addCrosswalk(crosswalkClearZones, crosswalks, approach.segment(),
                    approach.key().end() == ApproachEnd.START, crosswalkDistance,
                    maximumDistance, crosswalkRows, materials,
                    (pos, cell) -> elevation.height(pos.getX() + 0.5, pos.getZ() + 0.5));
        }
        Map<BlockPos, PlannedBlock> blocks =
                new LinkedHashMap<>(crosswalkClearZones);
        blocks.putAll(crosswalks);
        for (SolvedJunctionApproach approach : approaches) {
            int halfWidth = Math.max(
                    0,
                    (int) Math.floor(approach.drivableHalfWidth() - 0.5)
            );
            int conflictEdge = Math.max(
                    1,
                    (int) Math.ceil(approach.trimDistance())
            );
            int maximumDistance = Math.max(
                    1,
                    (int) Math.floor(
                            approach.segment().referenceGeometry().length()
                                    - 1.0
                    )
            );
            int crosswalkRows = largeIntersection ? 3 : 2;
            int crosswalkDistance = Math.min(
                    maximumDistance,
                    conflictEdge + 1
            );
            if (approach.control() != IntersectionControl.FREE) {
                approach.segment().presetSnapshot().intersectionStyle()
                        .stopLineBlock()
                        .flatMap(BuiltInRegistries.BLOCK::getOptional)
                        .map(RoadBlockStateFactory::solid)
                        .filter(state -> !state.isAir())
                        .ifPresent(state -> {
                            List<PlannedBlock> line = new ArrayList<>();
                            int distance = Math.min(
                                    maximumDistance,
                                    crosswalkDistance
                                            + (approach.crosswalk()
                                                    ? crosswalkRows * 2
                                                    : 1)
                            );
                            if (approach.control() == IntersectionControl.YIELD) {
                                addDashedTransverseLine(
                                        line,
                                        approach.segment(),
                                        approach.key().end() == ApproachEnd.START,
                                        distance,
                                        halfWidth,
                                        state
                                );
                            } else {
                                addTransverseLine(
                                        line,
                                        approach.segment(),
                                        approach.key().end() == ApproachEnd.START,
                                        distance,
                                        halfWidth,
                                        state
                                );
                            }
                            ResolvedRoadSurface stopLine = new ResolvedRoadSurface(1, state);
                            for (PlannedBlock block : line) {
                                BlockPos pos = block.position();
                                var placement = stopLine.targetPlacement(
                                        0, 0.0, pos.getX(), pos.getZ(), elevation.height(pos.getX() + 0.5, pos.getZ() + 0.5));
                                if (!crosswalkClearZones.containsKey(placement.position())) {
                                    blocks.put(placement.position(), new PlannedBlock(placement.position(), placement.state()));
                                }
                            }
                        });
            }
            if (blocks.size() > maximumAffectedBlocks) {
                return new BlockPlanResult.Failure(
                        BlockPlanFailureCode.BLOCK_LIMIT_EXCEEDED
                );
            }
        }
        if (blocks.isEmpty()) {
            return new BlockPlanResult.Failure(
                    BlockPlanFailureCode.INVALID_GEOMETRY
            );
        }
        return new BlockPlanResult.Success(BlockPlacementPlan.create(dimension, blocks.values()));
    }

    private static CrosswalkSection crosswalkSection(RoadSegment segment) {
        var snapshot = segment.presetSnapshot();
        var style = snapshot.intersectionStyle();
        List<RoadSurfaceBand> bands = snapshot.surfaceBands();
        List<RoadSurfaceRole> roles = snapshot.surfaceColumnRoles();
        var source = snapshot.surfaceColumns();
        int width = roles.size();
        int firstRoad = 0;
        while (firstRoad < width && !isRoadway(roles.get(firstRoad))) {
            firstRoad++;
        }
        int lastRoad = width - 1;
        while (lastRoad >= firstRoad && !isRoadway(roles.get(lastRoad))) {
            lastRoad--;
        }
        int leftSidewalk = roles.indexOf(RoadSurfaceRole.SIDEWALK);
        int rightSidewalk = roles.lastIndexOf(RoadSurfaceRole.SIDEWALK);
        int first = firstRoad;
        int last = lastRoad;
        if (leftSidewalk >= 0 && leftSidewalk < firstRoad) {
            first = leftSidewalk + 1;
            while (first < firstRoad && roles.get(first) == RoadSurfaceRole.SIDEWALK) {
                first++;
            }
        }
        if (rightSidewalk > lastRoad && firstRoad < width) {
            last = rightSidewalk - 1;
            while (last > lastRoad && roles.get(last) == RoadSurfaceRole.SIDEWALK) {
                last--;
            }
        }

        List<ResourceLocation> pavement = materialBlocks(bands, RoadSurfaceRole.PAVEMENT);
        if (pavement.isEmpty()) {
            pavement = List.of(snapshot.surfaceBlock());
        }
        List<ResourceLocation> paint = style.crosswalkMaterialOverride().map(List::of)
                .orElseGet(() -> materialBlocks(bands, RoadSurfaceRole.MARKING));
        if (paint.isEmpty()) {
            paint = List.of(style.markingBlock().orElse(snapshot.surfaceBlock()));
        }
        List<RoadSurfaceColumn> columns = new ArrayList<>(width);
        for (int column = 0; column < width; column++) {
            RoadSurfaceRole role = roles.get(column);
            if (role == RoadSurfaceRole.PAVEMENT) {
                columns.add(new RoadSurfaceColumn(paint, source.get(column).blocks(), RoadMarkingPattern.CONTINUOUS));
            } else if (role == RoadSurfaceRole.MARKING) {
                columns.add(new RoadSurfaceColumn(paint, source.get(column).underlayBlocks(), RoadMarkingPattern.CONTINUOUS));
            } else {
                // Carry the adjacent sidewalk through the verge, and use it as a refuge on
                // a divided carriageway. With no sidewalk palette, continue the zebra.
                int sidewalk = leftSidewalk;
                if (rightSidewalk >= 0 && (leftSidewalk < 0
                        || Math.abs(rightSidewalk - column) < Math.abs(leftSidewalk - column))) {
                    sidewalk = rightSidewalk;
                }
                List<ResourceLocation> path = sidewalk < 0 ? pavement : source.get(sidewalk).blocks();
                columns.add(new RoadSurfaceColumn(sidewalk < 0 ? paint : path, path, RoadMarkingPattern.CONTINUOUS));
            }
        }
        return new CrosswalkSection(first, last, RoadSurfaceResolver.resolve(columns));
    }

    private static boolean isRoadway(RoadSurfaceRole role) {
        return role == RoadSurfaceRole.PAVEMENT || role == RoadSurfaceRole.MARKING;
    }

    private record CrosswalkSection(int first, int last, RoadSurfaceResolver.Result materials) {}

    private static List<ResourceLocation> materialBlocks(List<RoadSurfaceBand> bands, RoadSurfaceRole role) {
        return bands.stream().filter(band -> band.role() == role)
                .flatMap(band -> band.blockSet().stream()).distinct().toList();
    }

    public BlockPlanResult planTerminalCrosswalk(
            ResourceKey<Level> dimension,
            RoadNode node,
            RoadSegment segment,
            int maximumAffectedBlocks
    ) {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(node, "node");
        Objects.requireNonNull(segment, "segment");
        if (segment.presetSnapshot().classification().roadClass()
                == com.cookiecraftmods.roadbuilder.preset.RoadClass.HIGHWAY) {
            return new BlockPlanResult.Failure(BlockPlanFailureCode.INVALID_GEOMETRY);
        }
        if (maximumAffectedBlocks < 1) {
            throw new IllegalArgumentException(
                    "maximumAffectedBlocks must be positive"
            );
        }
        boolean atStart = segment.startNodeId().equals(node.id());
        if (!atStart && !segment.endNodeId().equals(node.id())) {
            return new BlockPlanResult.Failure(
                    BlockPlanFailureCode.INVALID_GEOMETRY
            );
        }
        RoadVector tangent = segment.referenceGeometry().sample(
                atStart ? 0.0 : segment.referenceGeometry().length()
        ).tangent();
        RoadVector away = atStart ? tangent : tangent.scale(-1.0);
        double horizontalLength = away.horizontalLength();
        if (horizontalLength == 0.0) {
            return new BlockPlanResult.Failure(
                    BlockPlanFailureCode.INVALID_GEOMETRY
            );
        }
        int maximumDistance = Math.max(
                1,
                (int) Math.floor(
                        segment.referenceGeometry().length() - 1.0
                )
        );
        int startDistance = Math.min(2, maximumDistance);
        int rows = 2;
        Map<BlockPos, PlannedBlock> blocks = new LinkedHashMap<>();
        var materials = crosswalkSection(segment);
        if (materials.materials() instanceof RoadSurfaceResolver.Result.Failure failure) {
            return new BlockPlanResult.Failure(failure.code());
        }
        Map<BlockPos, PlannedBlock> stripes = new LinkedHashMap<>();
        addCrosswalk(blocks, stripes, segment, atStart, startDistance, maximumDistance, rows,
                materials,
                (pos, cell) -> cell.height());
        blocks.putAll(stripes);
        if (blocks.isEmpty()) {
            return new BlockPlanResult.Failure(
                    BlockPlanFailureCode.INVALID_GEOMETRY
            );
        }
        if (blocks.size() > maximumAffectedBlocks) {
            return new BlockPlanResult.Failure(
                    BlockPlanFailureCode.BLOCK_LIMIT_EXCEEDED
            );
        }
        return new BlockPlanResult.Success(BlockPlacementPlan.create(
                dimension,
                blocks.values()
        ));
    }

    public BlockPlanResult plan(
            ResourceKey<Level> dimension,
            RoadNode node,
            List<RoadSegment> incidentSegments,
            BlockState markingState,
            int maximumAffectedBlocks
    ) {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(node, "node");
        incidentSegments = List.copyOf(Objects.requireNonNull(
                incidentSegments,
                "incidentSegments"
        ));
        Objects.requireNonNull(markingState, "markingState");
        if (maximumAffectedBlocks < 1) {
            throw new IllegalArgumentException(
                    "maximumAffectedBlocks must be positive"
            );
        }
        List<PlannedBlock> blocks = new ArrayList<>();
        for (RoadSegment segment : incidentSegments.stream()
                .sorted(Comparator.comparing(RoadSegment::id))
                .toList()) {
            boolean atStart = segment.startNodeId().equals(node.id());
            if (!atStart && !segment.endNodeId().equals(node.id())) {
                continue;
            }
            RoadVector tangent = segment.referenceGeometry().sample(
                    atStart ? 0.0 : segment.referenceGeometry().length()
            ).tangent();
            RoadVector away = atStart ? tangent : tangent.scale(-1.0);
            double horizontalLength = away.horizontalLength();
            if (horizontalLength == 0.0) {
                continue;
            }
            int surfaceWidth =
                    segment.presetSnapshot().surfaceBlockWidth();
            int edgeInset = Math.max(
                    segment.presetSnapshot().surfaceBands().get(0).role()
                            == RoadSurfaceRole.SIDEWALK
                            ? segment.presetSnapshot().surfaceBands()
                                    .get(0).width()
                            : 0,
                    segment.presetSnapshot().surfaceBands()
                                    .get(segment.presetSnapshot()
                                            .surfaceBands().size() - 1)
                                    .role()
                            == RoadSurfaceRole.SIDEWALK
                            ? segment.presetSnapshot().surfaceBands()
                                    .get(segment.presetSnapshot()
                                            .surfaceBands().size() - 1)
                                    .width()
                            : 0
            );
            int halfWidth = Math.max(
                    0,
                    (surfaceWidth - 1) / 2 - edgeInset
            );
            for (int distance : CROSSWALK_DISTANCES) {
                addTransverseLine(
                        blocks,
                        segment,
                        atStart,
                        distance,
                        halfWidth,
                        markingState
                );
            }
            addTransverseLine(
                    blocks,
                    segment,
                    atStart,
                    STOP_LINE_DISTANCE,
                    halfWidth,
                    markingState
            );
            if (blocks.size() > maximumAffectedBlocks) {
                return new BlockPlanResult.Failure(
                        BlockPlanFailureCode.BLOCK_LIMIT_EXCEEDED
                );
            }
        }
        if (blocks.isEmpty()) {
            return new BlockPlanResult.Failure(
                    BlockPlanFailureCode.INVALID_GEOMETRY
            );
        }
        Map<BlockPos, PlannedBlock> unique = new LinkedHashMap<>();
        blocks.forEach(block -> unique.put(block.position(), block));
        return new BlockPlanResult.Success(
                BlockPlacementPlan.create(dimension, unique.values())
        );
    }

    private static void addTransverseLine(
            List<PlannedBlock> blocks,
            RoadSegment segment,
            boolean atStart,
            int distance,
            int halfWidth,
            BlockState state
    ) {
        addMarkingPatch(blocks, segment, atStart, distance, distance,
                halfWidth, state, false);
    }

    private static void addDashedTransverseLine(
            List<PlannedBlock> blocks,
            RoadSegment segment,
            boolean atStart,
            int distance,
            int halfWidth,
            BlockState state
    ) {
        addMarkingPatch(blocks, segment, atStart, distance, distance,
                halfWidth, state, true);
    }

    private static void addCrosswalk(Map<BlockPos, PlannedBlock> gaps, Map<BlockPos, PlannedBlock> stripes,
            RoadSegment segment, boolean atStart, int startDistance, int maximumDistance,
            int rows, CrosswalkSection section, ToDoubleBiFunction<BlockPos, MarkingCell> surfaceHeight) {
        if (section.first() > section.last()) {
            return;
        }
        var materials = ((RoadSurfaceResolver.Result.Success) section.materials()).surface();
        int endDistance = Math.min(maximumDistance, startDistance + rows * 2 - 2);
        double centerColumn = (materials.blockWidth() - 1) / 2.0;
        double left = centerColumn - section.first();
        double right = centerColumn - section.last();
        rasterizePatch(segment, atStart, startDistance, endDistance,
                atStart ? right : -left, atStart ? left : -right).forEach((pos, cell) -> {
            double lateral = atStart ? cell.lateral() : -cell.lateral();
            int column = (int) Math.round(centerColumn - lateral);
            double height = surfaceHeight.applyAsDouble(pos, cell);
            var background = materials.targetCrosswalkPlacement(column, false, pos.getX(), pos.getZ(), height);
            BlockPos position = background.position();
            gaps.put(position, new PlannedBlock(position, background.state()));
            if ((column - section.first()) % 2 == 0) {
                var stripe = materials.targetCrosswalkPlacement(column, true, pos.getX(), pos.getZ(), height);
                stripes.put(position, new PlannedBlock(position, stripe.state()));
            }
        });
    }

    /** Rasterize in the road's moving frame, including its elevation. */
    private static void addMarkingPatch(
            List<PlannedBlock> blocks,
            RoadSegment segment,
            boolean atStart,
            double startDistance,
            double endDistance,
            int halfWidth,
            BlockState marking,
            boolean striped
    ) {
        List<RoadSurfaceRole> roles = segment.presetSnapshot().surfaceColumnRoles();
        double centerColumn = (roles.size() - 1) / 2.0;
        rasterizePatch(segment, atStart, startDistance, endDistance, -halfWidth, halfWidth).forEach((pos, cell) -> {
            int column = (int) Math.round(centerColumn - (atStart ? cell.lateral() : -cell.lateral()));
            if (isRoadway(roles.get(column)) && (!striped || isStripe(cell, halfWidth))) {
                blocks.add(new PlannedBlock(pos, marking));
            }
        });
    }

    private static boolean isStripe(MarkingCell cell, int halfWidth) {
        return (int) Math.floor(cell.lateral() + halfWidth + 0.5) % 2 == 0;
    }

    private static Map<BlockPos, MarkingCell> rasterizePatch(RoadSegment segment, boolean atStart,
            double startDistance, double endDistance, double minLateral, double maxLateral) {
        ReferenceGeometry geometry = segment.referenceGeometry();
        double from = Math.min(startDistance, geometry.length());
        double to = Math.min(endDistance, geometry.length());
        // Sub-block sampling fills diagonal rows as well as the outside of
        // bends. Resolve overlapping columns by distance to the cell center.
        Map<BlockPos, MarkingCell> cells = new LinkedHashMap<>();
        int steps = Math.max(1, (int) Math.ceil((to - from) / 0.125));
        int lateralSteps = Math.max(1, (int) Math.ceil((maxLateral - minLateral) / 0.125));
        for (int step = 0; step <= steps; step++) {
            double distance = from + (to - from) * step / steps;
            PathSample sample = geometry.sample(atStart
                    ? distance : geometry.length() - distance);
            RoadVector left = sample.tangent().horizontalLeftUnit()
                    .scale(atStart ? 1.0 : -1.0);
            for (int lateralStep = 0; lateralStep <= lateralSteps; lateralStep++) {
                double lateral = minLateral + (maxLateral - minLateral) * lateralStep / lateralSteps;
                RoadPoint point = sample.position().add(left.scale(lateral));
                BlockPos pos = BlockPos.containing(point.x(),
                        Math.floor(point.y() + 0.5), point.z());
                double dx = pos.getX() + 0.5 - point.x();
                double dz = pos.getZ() + 0.5 - point.z();
                double score = dx * dx + dz * dz;
                MarkingCell previous = cells.get(pos);
                if (previous == null || score < previous.score() - 1.0e-12) {
                    cells.put(pos, new MarkingCell(score, lateral, point.y()));
                }
            }
        }
        return cells;
    }

    private record MarkingCell(double score, double lateral, double height) {}
}
