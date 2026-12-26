package com.cookiecraftmods.roadbuilder.placement;

import com.cookiecraftmods.roadbuilder.geometry.ReferenceGeometry;
import com.cookiecraftmods.roadbuilder.geometry.RoadPoint;
import com.cookiecraftmods.roadbuilder.network.RoadId;
import com.cookiecraftmods.roadbuilder.network.RoadStructureSettings;
import com.cookiecraftmods.roadbuilder.preset.LaneType;
import com.cookiecraftmods.roadbuilder.preset.RoadSurfaceRole;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;

/** Filters isolated terrain changes along the road, with separate tracks across its width. */
final class RoadStructureProfile {
    private static final double MINIMUM_RUN_LENGTH = 6.0;
    private static final double CHORD_LENGTH = 2.0;
    private static final double MAXIMUM_SAMPLE_GAP = 2.0;

    private final List<RoadStructurePlanner.StructureSpan> spans;
    private List<Alignment> alignments;

    RoadStructureProfile(List<RoadStructurePlanner.StructureSpan> spans) {
        this.spans = spans;
    }

    Location location(BlockPos cell) {
        if (alignments == null) {
            indexAlignments();
        }
        Projection projection = project(cell);
        if (projection != null) {
            return new Location(projection.span(), projection.lateral(), projection.leftX(), projection.leftZ());
        }
        return spans.size() == 1 ? new Location(spans.get(0), 0.0, 0.0, 0.0) : null;
    }

    boolean occupiesVehicleLane(BlockPos cell) {
        return occupiesVehicleLane(cell, 0);
    }

    boolean occupiesVehicleLane(BlockPos cell, int clearanceHeight) {
        if (alignments == null) {
            indexAlignments();
        }
        RoadPoint point = new RoadPoint(cell.getX() + 0.5, cell.getY(), cell.getZ() + 0.5);
        for (Alignment alignment : alignments) {
            if (alignment.span.lanes().isEmpty()) continue;
            Projection projection = alignment.project(point);
            if (projection == null || projection.verticalOffset() < -0.75
                    || projection.verticalOffset() > clearanceHeight + 0.75
                    || !alignment.isDrivableColumn(projection.lateral())) continue;
            // Lane offsets use the right-positive convention of RoadSegment.
            if (alignment.span.lanes().stream().anyMatch(lane -> lane.type() == LaneType.VEHICLE
                    && Math.abs(projection.lateral() + lane.lateralOffset()) < lane.width() / 2.0)) {
                return true;
            }
        }
        return false;
    }

    private void indexAlignments() {
        alignments = spans.stream().map(Alignment::new).toList();
        Map<EndpointKey, List<Endpoint>> byLocation = new HashMap<>();
        for (int index = 0; index < spans.size(); index++) {
            RoadStructurePlanner.StructureSpan span = spans.get(index);
            if (span.roadId() != null) {
                Alignment alignment = alignments.get(index);
                EndpointKey start = new EndpointKey(
                        span.roadId(), span.roadWidth(), span.structure(), span.geometry().start());
                EndpointKey end = new EndpointKey(
                        span.roadId(), span.roadWidth(), span.structure(), span.geometry().end());
                byLocation.computeIfAbsent(start, ignored -> new ArrayList<>()).add(new Endpoint(alignment, true));
                byLocation.computeIfAbsent(end, ignored -> new ArrayList<>()).add(new Endpoint(alignment, false));
            }
        }
        Map<Endpoint, Endpoint> links = new HashMap<>();
        for (List<Endpoint> endpoints : byLocation.values()) {
            if (endpoints.size() == 2 && endpoints.get(0).alignment() != endpoints.get(1).alignment()) {
                links.put(endpoints.get(0), endpoints.get(1));
                links.put(endpoints.get(1), endpoints.get(0));
            }
        }
        for (int index = 0; index < alignments.size(); index++) {
            Alignment alignment = alignments.get(index);
            Endpoint start = new Endpoint(alignment, true);
            Endpoint end = new Endpoint(alignment, false);
            if (alignment.chain < 0 && !links.containsKey(start)) {
                assignChain(index, start, links);
            } else if (alignment.chain < 0 && !links.containsKey(end)) {
                assignChain(index, end, links);
            }
        }
        for (int index = 0; index < alignments.size(); index++) {
            if (alignments.get(index).chain < 0) {
                assignChain(index, new Endpoint(alignments.get(index), true), links);
            }
        }
    }

    private static void assignChain(int chain, Endpoint entry, Map<Endpoint, Endpoint> links) {
        double distance = 0.0;
        while (entry != null && entry.alignment().chain < 0) {
            Alignment alignment = entry.alignment();
            alignment.chain = chain;
            alignment.startDistance = distance;
            alignment.reversed = !entry.start();
            distance += alignment.length;
            entry = links.get(new Endpoint(alignment, !entry.start()));
        }
    }

    <T> void mergeShortRuns(Map<BlockPos, T> values, BiPredicate<BlockPos, T> canReplace) {
        if (spans.isEmpty() || values.size() < 3) {
            return;
        }
        T firstValue = values.values().iterator().next();
        if (values.values().stream().allMatch(firstValue::equals)) {
            return;
        }
        if (alignments == null) {
            indexAlignments();
        }
        Map<Track, List<Sample<T>>> tracks = new HashMap<>();
        for (var entry : values.entrySet()) {
            Projection projection = project(entry.getKey());
            if (projection != null) {
                tracks.computeIfAbsent(projection.track(), key -> new ArrayList<>()).add(
                        new Sample<>(entry.getKey(), projection.distance(), entry.getValue()));
            }
        }
        for (List<Sample<T>> track : tracks.values()) {
            track.sort(Comparator.comparingDouble(Sample<T>::distance)
                    .thenComparing(Sample::position));
            List<Run<T>> runs = new ArrayList<>();
            int first = 0;
            for (int index = 1; index <= track.size(); index++) {
                if (index == track.size()
                        || !track.get(index).value().equals(track.get(first).value())
                        || !contiguous(track.get(index - 1), track.get(index))) {
                    runs.add(new Run<>(first, index, track.get(first).value()));
                    first = index;
                }
            }
            mergeBetweenMatchingRuns(track, runs, values, canReplace);
        }
    }

    private static <T> void mergeBetweenMatchingRuns(
            List<Sample<T>> track, List<Run<T>> runs, Map<BlockPos, T> values,
            BiPredicate<BlockPos, T> canReplace
    ) {
        double[] priorities = new double[runs.size()];
        for (int index = 1; index + 1 < runs.size(); index++) {
            Run<T> before = runs.get(index - 1);
            Run<T> run = runs.get(index);
            Run<T> after = runs.get(index + 1);
            if (before.value().equals(after.value()) && !before.value().equals(run.value())
                    && contiguous(track.get(before.end() - 1), track.get(run.start()))
                    && contiguous(track.get(run.end() - 1), track.get(after.start()))
                    && boundary(track, run.end()) - boundary(track, run.start()) < MINIMUM_RUN_LENGTH
                    && track.subList(run.start(), run.end()).stream()
                            .allMatch(sample -> canReplace.test(sample.position(), before.value()))) {
                priorities[index] = track.get(before.end() - 1).distance() - track.get(before.start()).distance()
                        + track.get(after.end() - 1).distance() - track.get(after.start()).distance() + 1;
            }
        }
        for (int index = 1; index + 1 < runs.size(); index++) {
            // Adjacent candidates would swap types. Prefer the longer original context.
            if (priorities[index] > priorities[index - 1] && priorities[index] > priorities[index + 1]) {
                Run<T> run = runs.get(index);
                T replacement = runs.get(index - 1).value();
                track.subList(run.start(), run.end()).forEach(sample -> values.put(sample.position(), replacement));
            }
        }
    }

    private static double boundary(List<? extends Sample<?>> track, int index) {
        return (track.get(index - 1).distance() + track.get(index).distance()) / 2.0;
    }

    private static boolean contiguous(Sample<?> first, Sample<?> second) {
        return second.distance() - first.distance() <= MAXIMUM_SAMPLE_GAP;
    }

    private Projection project(BlockPos cell) {
        RoadPoint point = new RoadPoint(cell.getX() + 0.5, cell.getY(), cell.getZ() + 0.5);
        Projection closest = null;
        for (Alignment alignment : alignments) {
            Projection candidate = alignment.project(point);
            if (candidate != null && (closest == null || candidate.error() < closest.error())) {
                closest = candidate;
            }
        }
        return closest;
    }

    private record Sample<T>(BlockPos position, double distance, T value) {}

    private record Run<T>(int start, int end, T value) {}

    private record EndpointKey(RoadId road, int width, RoadStructureSettings structure, RoadPoint position) {}

    private record Endpoint(Alignment alignment, boolean start) {}

    private record Track(int chain, int column) {}

    record Location(RoadStructurePlanner.StructureSpan span, double lateral, double leftX, double leftZ) {
        RoadStructureSettings settings() {
            return span.structure();
        }

        boolean quayAt(int offsetX, int offsetZ) {
            double side = lateral + offsetX * leftX + offsetZ * leftZ;
            return switch (settings().quaySide()) {
                case LEFT -> side > 0;
                case RIGHT -> side < 0;
                case BOTH -> true;
                case NONE -> false;
            };
        }
    }

    private record Projection(Track track, double distance, double error, double verticalOffset,
            RoadStructurePlanner.StructureSpan span, double lateral, double leftX, double leftZ) {}

    private static final class Alignment {
        private final int width;
        private final RoadStructurePlanner.StructureSpan span;
        private final double length;
        private final double step;
        private final List<RoadPoint> points;
        private final List<RoadSurfaceRole> columns;
        private final ChordIndex index;
        private int chain = -1;
        private double startDistance;
        private boolean reversed;

        private Alignment(RoadStructurePlanner.StructureSpan span) {
            this.span = span;
            ReferenceGeometry geometry = span.geometry();
            width = span.roadWidth();
            columns = span.surfaceBands().stream()
                    .flatMap(band -> java.util.Collections.nCopies(band.width(), band.role()).stream())
                    .toList();
            length = geometry.length();
            int chords = Math.max(1, (int) Math.ceil(length / CHORD_LENGTH));
            step = length / chords;
            points = new ArrayList<>(chords + 1);
            for (int chord = 0; chord <= chords; chord++) {
                points.add(geometry.sample(chord == chords ? geometry.length() : step * chord).position());
            }
            index = new ChordIndex(points, width / 2.0 + 1);
        }

        private boolean isDrivableColumn(double lateral) {
            int column = (int) Math.floor(width / 2.0 - lateral);
            if (column < 0 || column >= width) return false;
            if (columns.isEmpty()) return true;
            RoadSurfaceRole role = columns.get(column);
            return role == RoadSurfaceRole.PAVEMENT || role == RoadSurfaceRole.MARKING;
        }

        private Projection project(RoadPoint point) {
            Projection closest = null;
            double radius = width / 2.0 + 1;
            for (int chord : index.candidates(point)) {
                RoadPoint start = points.get(chord);
                RoadPoint end = points.get(chord + 1);
                double dx = end.x() - start.x();
                double dz = end.z() - start.z();
                double length = Math.hypot(dx, dz);
                if (length == 0) {
                    continue;
                }
                double x = point.x() - start.x();
                double z = point.z() - start.z();
                double fraction = Math.max(0, Math.min(1, (x * dx + z * dz) / (length * length)));
                double offset = Math.hypot(x - dx * fraction, z - dz * fraction);
                double y = point.y() - (start.y() + (end.y() - start.y()) * fraction);
                double error = offset * offset + y * y;
                if (offset > radius || (closest != null && error >= closest.error())) {
                    continue;
                }
                double lateral = (dz * x - dx * z) / length;
                int column = (int) Math.floor((reversed ? -lateral : lateral) + width / 2.0);
                double distance = (chord + fraction) * step;
                if (reversed) {
                    distance = this.length - distance;
                }
                closest = new Projection(new Track(chain, column), startDistance + distance, error, y,
                        span, lateral, dz / length, -dx / length);
            }
            return closest;
        }
    }
}
