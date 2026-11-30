package com.cookiecraftmods.roadbuilder.placement;

import com.cookiecraftmods.roadbuilder.geometry.PathSample;
import com.cookiecraftmods.roadbuilder.geometry.CubicBezierGeometry;
import com.cookiecraftmods.roadbuilder.geometry.ReferenceGeometry;
import com.cookiecraftmods.roadbuilder.geometry.RoadPoint;
import com.cookiecraftmods.roadbuilder.geometry.RoadVector;
import com.cookiecraftmods.roadbuilder.network.RoadNode;
import com.cookiecraftmods.roadbuilder.network.RoadNodePortResolver;
import com.cookiecraftmods.roadbuilder.network.RoadSegment;
import com.cookiecraftmods.roadbuilder.preset.RoadMarkingPattern;
import com.cookiecraftmods.roadbuilder.preset.RoadSurfaceBand;
import com.cookiecraftmods.roadbuilder.preset.RoadSurfaceRole;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class SmoothRoadTransitionMaterializer {
    private static final double SAMPLE_STEP = 0.20;
    private static final double LATERAL_SAMPLE_STEP = 0.20;
    private static final double MAXIMUM_TRANSITION_TURN = Math.toRadians(110.0);
    private static final double CELL_MARGIN = Math.sqrt(0.5);

    public static boolean supports(RoadNode node, List<RoadSegment> incident) {
        Objects.requireNonNull(node, "node");
        incident = List.copyOf(Objects.requireNonNull(incident, "incident"));
        if (incident.size() != 2
                || incident.get(0).presetSnapshot().surfaceBlockWidth()
                == incident.get(1).presetSnapshot().surfaceBlockWidth()
                || !RoadNodePortResolver.isValidTopology(node, incident)) {
            return false;
        }
        RoadVector first = outwardTangent(incident.get(0), node);
        RoadVector second = outwardTangent(incident.get(1), node);
        double lengths = first.horizontalLength() * second.horizontalLength();
        if (lengths == 0.0) {
            return false;
        }
        double dot = (first.x() * second.x() + first.z() * second.z()) / lengths;
        return dot <= -Math.cos(MAXIMUM_TRANSITION_TURN);
    }

    public BlockPlanResult plan(
            ResourceKey<Level> dimension,
            RoadNode node,
            List<RoadSegment> incident,
            int maximumAffectedBlocks,
            int maximumPlanningCandidates
    ) {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(node, "node");
        incident = List.copyOf(Objects.requireNonNull(incident, "incident"));
        if (!supports(node, incident)) {
            return failure(BlockPlanFailureCode.INVALID_GEOMETRY);
        }

        RoadSegment first = incident.get(0);
        RoadSegment second = incident.get(1);
        RoadSegment narrow = first.presetSnapshot().surfaceBlockWidth()
                < second.presetSnapshot().surfaceBlockWidth() ? first : second;
        RoadSegment wide = narrow == first ? second : first;
        CrossSection narrowSection = crossSection(narrow, node, false);
        CrossSection wideSection = crossSection(wide, node, true);
        Optional<ResolvedRoadSurface> narrowSurface = surface(narrow);
        Optional<ResolvedRoadSurface> wideSurface = surface(wide);
        if (narrowSurface.isEmpty() || wideSurface.isEmpty()) {
            return failure(BlockPlanFailureCode.UNKNOWN_SURFACE_BLOCK);
        }
        narrowSection = narrowSection.withSurface(narrowSurface.orElseThrow());
        wideSection = wideSection.withSurface(wideSurface.orElseThrow());

        double widthDifference = wideSection.width() - narrowSection.width();
        double boundaryOffset = boundaryPosition(wide, node)
                .distanceTo(boundaryPosition(narrow, node));
        double requestedTransitionLength = Math.max(
                Math.max(8.0, Math.max(widthDifference, boundaryOffset * 2.0) * 3.0),
                transitionTurn(node, incident) * 8.0
        );
        double transitionLength = Math.min(
                narrow.referenceGeometry().length(),
                requestedTransitionLength
        );
        ReferenceGeometry transitionGeometry = transitionGeometry(
                node,
                narrow,
                wide,
                transitionLength
        );
        int longitudinalSteps = Math.max(
                1,
                (int) Math.ceil(transitionGeometry.length() / SAMPLE_STEP)
        );
        int lateralSteps = Math.max(
                1,
                (int) Math.ceil(wideSection.width() / LATERAL_SAMPLE_STEP)
        );
        long estimatedWork = (long) (longitudinalSteps + 1)
                * (lateralSteps + 1L);
        if (estimatedWork > maximumPlanningCandidates) {
            return failure(BlockPlanFailureCode.RASTERIZATION_WORK_LIMIT_EXCEEDED);
        }

        List<MarkingTransition> markingTransitions = markingTransitions(
                wideSection,
                narrowSection
        );
        Map<Column, SurfaceCell> cells = new LinkedHashMap<>();
        for (int longitudinalIndex = 0;
             longitudinalIndex <= longitudinalSteps;
             longitudinalIndex++) {
            // Normalize first: length * steps / steps can round above length
            // on the final sample, which the curve sampler correctly rejects.
            double progress = longitudinalIndex / (double) longitudinalSteps;
            double curveDistance = transitionGeometry.length() * progress;

            PathSample sample = transitionGeometry.sample(curveDistance);
            RoadVector outward = sample.tangent();
            RoadVector right = horizontalRight(outward);
            double eased = progress * progress * (3.0 - 2.0 * progress);
            double halfWidth = interpolate(
                    wideSection.width() / 2.0,
                    narrowSection.width() / 2.0,
                    eased
            );
            double negativeSidewalk = interpolate(
                    wideSection.negativeSidewalkWidth(),
                    narrowSection.negativeSidewalkWidth(),
                    eased
            );
            double positiveSidewalk = interpolate(
                    wideSection.positiveSidewalkWidth(),
                    narrowSection.positiveSidewalkWidth(),
                    eased
            );
            CrossSection section = progress < 0.5 ? wideSection : narrowSection;
            double verticalLevel = Math.rint(sample.position().y() * 2.0) / 2.0;

            for (int lateralIndex = 0;
                 lateralIndex <= lateralSteps;
                 lateralIndex++) {
                double lateral = -wideSection.width() / 2.0
                        + wideSection.width() * lateralIndex / lateralSteps;
                if (Math.abs(lateral) > halfWidth + CELL_MARGIN) {
                    continue;
                }
                RoadPoint position = sample.position().add(right.scale(lateral));
                int blockX = floorToInt(position.x());
                int blockZ = floorToInt(position.z());
                double dx = blockX + 0.5 - sample.position().x();
                double dz = blockZ + 0.5 - sample.position().z();
                double cellLateral = dx * right.x() + dz * right.z();
                if (Math.abs(cellLateral) > halfWidth + 1.0e-9) {
                    continue;
                }
                Column column = new Column(blockX, blockZ);
                double distanceSquared = dx * dx + dz * dz;
                SurfaceCell previous = cells.get(column);
                if (previous != null && previous.distanceSquared() <= distanceSquared) continue;

                boolean targetSidewalk = cellLateral < 0.0
                        ? cellLateral <= -halfWidth + negativeSidewalk
                        : cellLateral >= halfWidth - positiveSidewalk;
                ResolvedRoadSurface.SurfacePlacement target = section.targetPlacement(
                        cellLateral, halfWidth, targetSidewalk, blockX, blockZ, verticalLevel);
                if (!targetSidewalk) {
                    double longitudinalOffset = dx * right.z() - dz * right.x();
                    double distanceFromNode = Math.max(0.0, Math.min(transitionLength,
                            transitionLength * progress + longitudinalOffset));
                    double pathDistance = progress < 0.5
                            ? wideSection.markingDistance(-distanceFromNode)
                            : narrowSection.markingDistance(distanceFromNode);
                    for (MarkingTransition marking : markingTransitions) {
                        var placement = marking.placement(cellLateral, progress, eased, pathDistance,
                                blockX, blockZ, verticalLevel);
                        if (placement != null) {
                            target = placement;
                            break;
                        }
                    }
                }
                cells.put(column, new SurfaceCell(new PlannedBlock(target.position(), target.state()), distanceSquared));
                if (cells.size() > maximumAffectedBlocks) {
                    return failure(BlockPlanFailureCode.BLOCK_LIMIT_EXCEEDED);
                }
            }
        }
        if (cells.isEmpty()) {
            return failure(BlockPlanFailureCode.INVALID_GEOMETRY);
        }
        return new BlockPlanResult.Success(BlockPlacementPlan.create(
                dimension,
                cells.values().stream().map(SurfaceCell::block).toList()
        ));
    }

    private static CrossSection crossSection(RoadSegment segment, RoadNode node, boolean intoNode) {
        boolean nodeAtEnd = segment.endNodeId().equals(node.id());
        boolean reversed = nodeAtEnd != intoNode;
        List<RoadSurfaceRole> roles = new ArrayList<>(segment.presetSnapshot().surfaceColumnRoles());
        List<RoadSurfaceBand> bands = new ArrayList<>(segment.presetSnapshot().surfaceBands());
        if (reversed) {
            Collections.reverse(roles);
            Collections.reverse(bands);
        }
        int negativeSidewalk = 0;
        while (negativeSidewalk < roles.size()
                && roles.get(negativeSidewalk) == RoadSurfaceRole.SIDEWALK) {
            negativeSidewalk++;
        }
        int positiveSidewalk = 0;
        for (int index = roles.size() - 1;
             index >= 0 && roles.get(index) == RoadSurfaceRole.SIDEWALK;
             index--) {
            positiveSidewalk++;
        }
        return new CrossSection(
                roles,
                negativeSidewalk,
                positiveSidewalk,
                null,
                reversed,
                bands,
                nodeAtEnd,
                segment.referenceGeometry().length()
        );
    }

    private static Optional<ResolvedRoadSurface> surface(RoadSegment segment) {
        RoadSurfaceResolver.Result result = RoadSurfaceResolver.resolve(
                segment.presetSnapshot().surfaceColumns()
        );
        return result instanceof RoadSurfaceResolver.Result.Success success
                ? Optional.of(success.surface())
                : Optional.empty();
    }

    static ReferenceGeometry transitionGeometry(
            RoadNode node,
            RoadSegment narrow,
            RoadSegment wide,
            double transitionLength
    ) {
        boolean narrowStartsAtNode = narrow.startNodeId().equals(node.id());
        double endDistance = narrowStartsAtNode
                ? transitionLength
                : narrow.referenceGeometry().length() - transitionLength;
        PathSample endSample = narrow.referenceGeometry().sample(endDistance);
        RoadPoint end = endSample.position();
        RoadVector startTangent = outwardTangent(wide, node).scale(-1.0);
        RoadVector endTangent = endSample.tangent().scale(narrowStartsAtNode ? 1.0 : -1.0);
        // Lane attachments share a logical node, but their reference-line
        // endpoints differ. Start at the wide end cap so the whole cross
        // section, including its outer markings, meets the existing road.
        RoadPoint start = boundaryPosition(wide, node);
        double chord = start.distanceTo(end);
        double handle = Math.min(
                transitionLength * 0.45,
                Math.max(2.0, chord * 0.4)
        );
        RoadPoint first = start.add(startTangent.scale(handle));
        RoadPoint second = end.subtract(endTangent.scale(handle));
        double minY = Math.min(start.y(), end.y());
        double maxY = Math.max(start.y(), end.y());
        double firstY = Math.max(minY, Math.min(maxY, first.y()));
        double secondY = Math.max(minY, Math.min(maxY, second.y()));
        // A tangent at the seam may point out of the elevation range of the taper.
        if ((end.y() > start.y() && firstY > secondY) || (end.y() < start.y() && firstY < secondY)) {
            firstY = (firstY + secondY) * 0.5;
            secondY = firstY;
        }
        return new CubicBezierGeometry(start, new RoadPoint(first.x(), firstY, first.z()),
                new RoadPoint(second.x(), secondY, second.z()), end);
    }

    private static RoadPoint boundaryPosition(RoadSegment segment, RoadNode node) {
        return segment.startNodeId().equals(node.id())
                ? segment.referenceGeometry().start() : segment.referenceGeometry().end();
    }

    private static double transitionTurn(
            RoadNode node,
            List<RoadSegment> incident
    ) {
        RoadVector first = outwardTangent(incident.get(0), node);
        RoadVector second = outwardTangent(incident.get(1), node);
        double denominator = first.horizontalLength() * second.horizontalLength();
        double outwardDot = (first.x() * second.x() + first.z() * second.z())
                / denominator;
        double continuationDot = Math.max(-1.0, Math.min(1.0, -outwardDot));
        return Math.acos(continuationDot);
    }

    private static List<MarkingTransition> markingTransitions(
            CrossSection wide,
            CrossSection narrow
    ) {
        List<MarkingBand> from = wide.markings();
        List<MarkingBand> to = narrow.markings();
        // Keep the lateral order, prioritizing continuous pairs of double lines.
        double unmatchedCost = (wide.width() + narrow.width()) * (Math.min(from.size(), to.size()) + 1);
        double doubleLineCost = unmatchedCost * (from.size() + to.size() + 1);
        double[][] costs = new double[from.size() + 1][to.size() + 1];
        for (int i = from.size(); i >= 0; i--) {
            for (int j = to.size(); j >= 0; j--) {
                if (i == from.size() && j == to.size()) {
                    continue;
                }
                double skipFrom = i < from.size()
                        ? skipCost(from.get(i), unmatchedCost, doubleLineCost) + costs[i + 1][j]
                        : Double.POSITIVE_INFINITY;
                double skipTo = j < to.size()
                        ? skipCost(to.get(j), unmatchedCost, doubleLineCost) + costs[i][j + 1]
                        : Double.POSITIVE_INFINITY;
                double pair = i < from.size() && j < to.size()
                        ? matchCost(from.get(i), to.get(j)) + costs[i + 1][j + 1]
                        : Double.POSITIVE_INFINITY;
                costs[i][j] = Math.min(pair, Math.min(skipFrom, skipTo));
            }
        }
        List<MarkingTransition> transitions = new ArrayList<>();
        int i = 0;
        int j = 0;
        while (i < from.size() || j < to.size()) {
            if (i < from.size() && j < to.size()
                    && costs[i][j] == matchCost(from.get(i), to.get(j)) + costs[i + 1][j + 1]) {
                transitions.add(new MarkingTransition(from.get(i++), to.get(j++)));
            } else if (i < from.size()
                    && costs[i][j] == skipCost(from.get(i), unmatchedCost, doubleLineCost) + costs[i + 1][j]) {
                transitions.add(new MarkingTransition(from.get(i++), null));
            } else {
                transitions.add(new MarkingTransition(null, to.get(j++)));
            }
        }
        // A line ending at the transition must not overwrite a line that continues through it.
        transitions.sort(java.util.Comparator.comparing(transition -> transition.start() == null || transition.end() == null));
        return List.copyOf(transitions);
    }

    private static double skipCost(MarkingBand band, double unmatchedCost, double doubleLineCost) {
        return band.pattern() == RoadMarkingPattern.DOUBLE_CONTINUOUS ? doubleLineCost : unmatchedCost;
    }

    private static double matchCost(MarkingBand start, MarkingBand end) {
        return start.pattern() == end.pattern()
                ? Math.abs(start.center() - end.center()) : Double.POSITIVE_INFINITY;
    }

    private static RoadVector outwardTangent(RoadSegment segment, RoadNode node) {
        boolean startsAtNode = segment.startNodeId().equals(node.id());
        RoadVector tangent = segment.referenceGeometry().sample(
                startsAtNode ? 0.0 : segment.referenceGeometry().length()
        ).tangent();
        return startsAtNode ? tangent : tangent.scale(-1.0);
    }

    private static RoadVector horizontalRight(RoadVector direction) {
        double length = direction.horizontalLength();
        return new RoadVector(-direction.z() / length, 0.0, direction.x() / length);
    }

    private static double interpolate(double start, double end, double progress) {
        return start + (end - start) * progress;
    }

    private static int floorToInt(double value) {
        double floor = Math.floor(value);
        if (!Double.isFinite(floor)
                || floor < Integer.MIN_VALUE
                || floor > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("transition coordinate is out of range");
        }
        return (int) floor;
    }

    private static BlockPlanResult.Failure failure(BlockPlanFailureCode code) {
        return new BlockPlanResult.Failure(code);
    }

    private record CrossSection(
            List<RoadSurfaceRole> roles,
            int negativeSidewalkWidth,
            int positiveSidewalkWidth,
            ResolvedRoadSurface surface,
            boolean reversed,
            List<RoadSurfaceBand> bands,
            boolean nodeAtEnd,
            double roadLength
    ) {
        CrossSection {
            roles = List.copyOf(roles);
            bands = List.copyOf(bands);
        }

        double width() {
            return roles.size();
        }

        ResolvedRoadSurface.SurfacePlacement targetPlacement(double lateral, double halfWidth, boolean sidewalk,
                int x, int z, double y) {
            int width = roles.size();
            int first = 0;
            int last = width - 1;
            if (sidewalk && lateral < 0 && negativeSidewalkWidth > 0) {
                last = negativeSidewalkWidth - 1;
            } else if (sidewalk && lateral >= 0 && positiveSidewalkWidth > 0) {
                first = width - positiveSidewalkWidth;
            } else if (negativeSidewalkWidth + positiveSidewalkWidth < width) {
                first = negativeSidewalkWidth;
                last = width - positiveSidewalkWidth - 1;
            }
            int column = (int) Math.floor((lateral / (2.0 * halfWidth) + 0.5) * width);
            column = Math.max(first, Math.min(last, column));
            int sourceColumn = reversed ? width - 1 - column : column;
            if (roles.get(column) == RoadSurfaceRole.MARKING) {
                return surface.targetCrosswalkPlacement(sourceColumn, false, x, z, y);
            }
            return surface.targetPlacement(sourceColumn, 0.0, x, z, y);
        }

        CrossSection withSurface(ResolvedRoadSurface resolved) {
            return new CrossSection(
                    roles,
                    negativeSidewalkWidth,
                    positiveSidewalkWidth,
                    Objects.requireNonNull(resolved, "resolved"),
                    reversed,
                    bands,
                    nodeAtEnd,
                    roadLength
            );
        }

        double markingDistance(double distanceFromNode) {
            double referenceDistance = nodeAtEnd ? roadLength - distanceFromNode : distanceFromNode;
            double period = RoadMarkingPattern.DASH_PERIOD;
            return referenceDistance - period * Math.floor(referenceDistance / period);
        }

        List<MarkingBand> markings() {
            List<MarkingBand> markings = new ArrayList<>();
            int first = 0;
            for (RoadSurfaceBand band : bands) {
                if (band.role() == RoadSurfaceRole.MARKING) {
                    markings.add(new MarkingBand(first, band.width(), band.pattern(), this));
                }
                first += band.width();
            }
            return List.copyOf(markings);
        }
    }

    private record MarkingBand(int firstColumn, int width, RoadMarkingPattern pattern, CrossSection section) {
        double center() {
            return firstColumn + (width - section.width()) / 2.0;
        }

        ResolvedRoadSurface.SurfacePlacement placement(double fraction, double pathDistance, int x, int z, double y) {
            int column = firstColumn + (int) Math.floor(fraction * width);
            int sourceColumn = section.reversed() ? section.roles().size() - 1 - column : column;
            return section.surface().targetPlacement(sourceColumn, pathDistance, x, z, y);
        }
    }

    private record MarkingTransition(MarkingBand start, MarkingBand end) {
        ResolvedRoadSurface.SurfacePlacement placement(double lateral, double progress, double eased,
                double pathDistance, int x, int z, double y) {
            if ((start == null && progress < 0.7) || (end == null && progress > 0.3)) {
                return null;
            }
            MarkingBand band = progress < 0.5 ? start : end;
            double center = start == null || end == null
                    ? band.center() : interpolate(start.center(), end.center(), eased);
            double width = start == null || end == null
                    ? band.width() : interpolate(start.width(), end.width(), eased);
            double fraction = (lateral - center) / width + 0.5;
            return fraction >= 0.0 && fraction < 1.0
                    ? band.placement(fraction, pathDistance, x, z, y) : null;
        }
    }

    private record Column(int x, int z) {}

    private record SurfaceCell(PlannedBlock block, double distanceSquared) {}
}
