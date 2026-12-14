package com.cookiecraftmods.roadbuilder.network;

import com.cookiecraftmods.roadbuilder.geometry.PathSample;
import com.cookiecraftmods.roadbuilder.geometry.ReferenceGeometry;
import com.cookiecraftmods.roadbuilder.geometry.RoadPoint;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class RoadPathCrossingAnalyzer {
    public static final double DEFAULT_MAXIMUM_VERTICAL_GAP = 4.0;
    public static final double DEFAULT_MAXIMUM_CHORD_LENGTH = 0.25;
    public static final int MAXIMUM_CHORDS_PER_PATH = 8_192;
    //public static final double ENDPOINT_ON_PATH_TOLERANCE = 0.05;
    public static final double ENDPOINT_SURFACE_MARGIN = 0.5;

    private static final double ENDPOINT_TOLERANCE = 1.0e-6;
    private static final double PARALLEL_TOLERANCE = 1.0e-12;
    private static final double DUPLICATE_FRACTION_TOLERANCE = 1.0e-5;
    private static final int CHORDS_PER_GROUP = 32;

    public List<RoadCrossingCandidate> analyze(
            ReferenceGeometry proposed,
            Collection<RoadSegment> existingSegments
    ) {
        return analyze(
                proposed,
                existingSegments,
                DEFAULT_MAXIMUM_VERTICAL_GAP,
                DEFAULT_MAXIMUM_CHORD_LENGTH
        );
    }

    public List<RoadCrossingCandidate> analyze(
            ReferenceGeometry proposed,
            Collection<RoadSegment> existingSegments,
            double maximumVerticalGap,
            double maximumChordLength
    ) {
        Objects.requireNonNull(proposed, "proposed");
        Objects.requireNonNull(existingSegments, "existingSegments");
        requirePositiveFinite(maximumChordLength, "maximumChordLength");
        if (!Double.isFinite(maximumVerticalGap) || maximumVerticalGap < 0.0) {
            throw new IllegalArgumentException(
                    "maximumVerticalGap must be finite and non-negative"
            );
        }

        List<Chord> proposedChords = flatten(proposed, maximumChordLength);
        List<RoadCrossingCandidate> result = new ArrayList<>();
        Set<CandidateKey> seen = new HashSet<>();
        for (RoadSegment segment : existingSegments) {
            RoadSegment existing = Objects.requireNonNull(
                    segment,
                    "existingSegments contains null"
            );
            List<Chord> existingChords = flatten(
                    existing.referenceGeometry(),
                    maximumChordLength
            );
            List<ChordGroup> existingGroups = groupChords(existingChords);
            for (Chord first : proposedChords) {
                for (ChordGroup group : existingGroups) {
                    if (!group.overlaps(first)) {
                        continue;
                    }
                    for (Chord second : group.chords()) {
                        addInteriorCrossing(proposed, existing, first, second, maximumVerticalGap, seen, result);
                    }
                }
            }
            addEndpointJunction(
                    proposed.start(),
                    0.0,
                    existing,
                    existingChords,
                    maximumVerticalGap,
                    seen,
                    result
            );
            addEndpointJunction(
                    proposed.end(),
                    1.0,
                    existing,
                    existingChords,
                    maximumVerticalGap,
                    seen,
                    result
            );
        }
        return normalizeCrossings(proposed, result);
    }

    private static void addInteriorCrossing(
            ReferenceGeometry proposed, RoadSegment existing, Chord first, Chord second,
            double maximumVerticalGap, Set<CandidateKey> seen, List<RoadCrossingCandidate> result
    ) {
        Intersection intersection = intersect(first, second);
        if (intersection == null
                || !strictInterior(intersection.firstFraction())
                || !strictInterior(intersection.secondFraction())) {
            return;
        }
        ReferenceGeometry crossed = existing.referenceGeometry();
        PathSample proposedSample = proposed.sample(intersection.firstFraction() * proposed.length());
        PathSample crossedSample = crossed.sample(intersection.secondFraction() * crossed.length());
        double verticalGap = Math.abs(proposedSample.position().y() - crossedSample.position().y());
        if (verticalGap > maximumVerticalGap) {
            return;
        }
        CandidateKey key = new CandidateKey(existing.id(), quantize(intersection.firstFraction()),
                quantize(intersection.secondFraction()));
        if (seen.add(key)) {
            result.add(new RoadCrossingCandidate(existing.id(), crossedSample.position(),
                    intersection.firstFraction(), intersection.secondFraction(), verticalGap));
        }
    }

    private static List<ChordGroup> groupChords(List<Chord> chords) {
        // Keep path order so crossings on chord boundaries are deduplicated as before.
        List<ChordGroup> groups = new ArrayList<>();
        for (int start = 0; start < chords.size(); start += CHORDS_PER_GROUP) {
            List<Chord> group = chords.subList(start, Math.min(start + CHORDS_PER_GROUP, chords.size()));
            Chord first = group.get(0);
            double minX = first.minX();
            double maxX = first.maxX();
            double minZ = first.minZ();
            double maxZ = first.maxZ();
            for (Chord chord : group) {
                minX = Math.min(minX, chord.minX());
                maxX = Math.max(maxX, chord.maxX());
                minZ = Math.min(minZ, chord.minZ());
                maxZ = Math.max(maxZ, chord.maxZ());
            }
            groups.add(new ChordGroup(group, minX, maxX, minZ, maxZ));
        }
        return groups;
    }

    private static List<RoadCrossingCandidate> normalizeCrossings(
            ReferenceGeometry proposed,
            Collection<RoadCrossingCandidate> crossings
    ) {
        List<RoadCrossingCandidate> prioritized = new ArrayList<>(crossings);
        prioritized.sort(Comparator
                .comparingDouble((RoadCrossingCandidate candidate) ->
                        contactDistance(proposed, candidate))
                .thenComparingDouble(RoadCrossingCandidate::verticalGap)
                .thenComparing(RoadCrossingCandidate::crossedSegmentId)
                .thenComparingDouble(
                        RoadCrossingCandidate::proposedPathFraction
                )
                .thenComparingDouble(
                        RoadCrossingCandidate::crossedPathFraction
                ));

        List<RoadCrossingCandidate> distinct = new ArrayList<>();
        for (RoadCrossingCandidate candidate : prioritized) {
            boolean duplicatesProposedSplit = distinct.stream().anyMatch(
                    accepted -> Math.abs(
                            accepted.proposedPathFraction()
                                    - candidate.proposedPathFraction()
                    ) <= DUPLICATE_FRACTION_TOLERANCE
            );
            boolean duplicatesExistingSplit = distinct.stream().anyMatch(
                    accepted -> accepted.crossedSegmentId().equals(
                            candidate.crossedSegmentId()
                    ) && Math.abs(
                            accepted.crossedPathFraction()
                                    - candidate.crossedPathFraction()
                    ) <= DUPLICATE_FRACTION_TOLERANCE
            );
            if (!duplicatesProposedSplit && !duplicatesExistingSplit) {
                distinct.add(candidate);
            }
        }

        distinct.sort(Comparator
                .comparingDouble(RoadCrossingCandidate::proposedPathFraction)
                .thenComparing(RoadCrossingCandidate::crossedSegmentId)
                .thenComparingDouble(RoadCrossingCandidate::crossedPathFraction));
        return List.copyOf(distinct);
    }

    private static double contactDistance(
            ReferenceGeometry proposed,
            RoadCrossingCandidate candidate
    ) {
        RoadPoint proposedPosition = proposed.sample(
                proposed.length() * candidate.proposedPathFraction()
        ).position();
        return Math.hypot(
                proposedPosition.x() - candidate.nodePosition().x(),
                proposedPosition.z() - candidate.nodePosition().z()
        );
    }

    private static void addEndpointJunction(
            RoadPoint endpoint,
            double proposedFraction,
            RoadSegment existing,
            List<Chord> chords,
            double maximumVerticalGap,
            Set<CandidateKey> seen,
            List<RoadCrossingCandidate> result
    ) {
        EndpointProjection best = null;
        for (Chord chord : chords) {
            double deltaX = chord.end().x() - chord.start().x();
            double deltaZ = chord.end().z() - chord.start().z();
            double lengthSquared = deltaX * deltaX + deltaZ * deltaZ;
            if (lengthSquared == 0.0) {
                continue;
            }
            double local = ((endpoint.x() - chord.start().x()) * deltaX
                    + (endpoint.z() - chord.start().z()) * deltaZ)
                    / lengthSquared;
            if (local < 0.0 || local > 1.0) {
                continue;
            }
            double fraction = interpolate(
                    chord.startFraction(),
                    chord.endFraction(),
                    local
            );
            if (!strictInterior(fraction)) {
                continue;
            }
            PathSample sample = existing.referenceGeometry().sample(
                    existing.referenceGeometry().length() * fraction
            );
            double horizontal = Math.hypot(
                    endpoint.x() - sample.position().x(),
                    endpoint.z() - sample.position().z()
            );
            double vertical = Math.abs(
                    endpoint.y() - sample.position().y()
            );
            double surfaceRadius = existing.presetSnapshot()
                    .surfaceBlockWidth() / 2.0
                    + ENDPOINT_SURFACE_MARGIN;
            if (horizontal > surfaceRadius
                    || vertical > maximumVerticalGap) {
                continue;
            }
            EndpointProjection candidate = new EndpointProjection(
                    fraction,
                    horizontal,
                    vertical,
                    sample.position()
            );
            if (best == null
                    || candidate.horizontalDistance()
                            < best.horizontalDistance()) {
                best = candidate;
            }
        }
        if (best == null) {
            return;
        }
        CandidateKey key = new CandidateKey(
                existing.id(),
                quantize(proposedFraction),
                quantize(best.fraction())
        );
        if (!seen.add(key)) {
            return;
        }
        result.add(new RoadCrossingCandidate(
                existing.id(),
                best.position(),
                proposedFraction,
                best.fraction(),
                best.verticalGap()
        ));
    }

    private static List<Chord> flatten(
            ReferenceGeometry geometry,
            double maximumChordLength
    ) {
        int chords = Math.max(
                1,
                (int) Math.ceil(geometry.length() / maximumChordLength)
        );
        if (chords > MAXIMUM_CHORDS_PER_PATH) {
            throw new IllegalArgumentException(
                    "path exceeds curve-intersection chord limit"
            );
        }
        List<Chord> result = new ArrayList<>(chords);
        PathSample previous = geometry.sample(0.0);
        for (int index = 1; index <= chords; index++) {
            double endFraction = (double) index / chords;
            PathSample next = geometry.sample(geometry.length() * endFraction);
            result.add(new Chord(
                    previous.position(),
                    next.position(),
                    (double) (index - 1) / chords,
                    endFraction
            ));
            previous = next;
        }
        return result;
    }

    private static Intersection intersect(Chord first, Chord second) {
        if (first.maxX() < second.minX() || second.maxX() < first.minX()
                || first.maxZ() < second.minZ() || second.maxZ() < first.minZ()) {
            return null;
        }
        double rx = first.end().x() - first.start().x();
        double rz = first.end().z() - first.start().z();
        double sx = second.end().x() - second.start().x();
        double sz = second.end().z() - second.start().z();
        double denominator = cross(rx, rz, sx, sz);
        double scale = Math.hypot(rx, rz) * Math.hypot(sx, sz);
        if (scale == 0.0
                || Math.abs(denominator) <= PARALLEL_TOLERANCE * scale) {
            return null;
        }
        double qpx = second.start().x() - first.start().x();
        double qpz = second.start().z() - first.start().z();
        double firstLocal = cross(qpx, qpz, sx, sz) / denominator;
        double secondLocal = cross(qpx, qpz, rx, rz) / denominator;
        if (firstLocal < 0.0 || firstLocal > 1.0
                || secondLocal < 0.0 || secondLocal > 1.0) {
            return null;
        }
        return new Intersection(
                interpolate(
                        first.startFraction(),
                        first.endFraction(),
                        firstLocal
                ),
                interpolate(
                        second.startFraction(),
                        second.endFraction(),
                        secondLocal
                )
        );
    }

    private static boolean strictInterior(double fraction) {
        return fraction > ENDPOINT_TOLERANCE
                && fraction < 1.0 - ENDPOINT_TOLERANCE;
    }

    private static long quantize(double fraction) {
        return Math.round(fraction / DUPLICATE_FRACTION_TOLERANCE);
    }

    private static double interpolate(double start, double end, double amount) {
        return start + (end - start) * amount;
    }

    private static double cross(double ax, double az, double bx, double bz) {
        return ax * bz - az * bx;
    }

    private static void requirePositiveFinite(double value, String name) {
        if (!Double.isFinite(value) || value <= 0.0) {
            throw new IllegalArgumentException(name + " must be finite and positive");
        }
    }

    private record Chord(
            RoadPoint start,
            RoadPoint end,
            double startFraction,
            double endFraction,
            double minX,
            double maxX,
            double minZ,
            double maxZ
    ) {
        private Chord(RoadPoint start, RoadPoint end, double startFraction, double endFraction) {
            this(start, end, startFraction, endFraction,
                    Math.min(start.x(), end.x()), Math.max(start.x(), end.x()),
                    Math.min(start.z(), end.z()), Math.max(start.z(), end.z()));
        }
    }

    private record ChordGroup(List<Chord> chords, double minX, double maxX, double minZ, double maxZ) {
        boolean overlaps(Chord chord) {
            return chord.maxX() >= minX && chord.minX() <= maxX
                    && chord.maxZ() >= minZ && chord.minZ() <= maxZ;
        }
    }

    private record Intersection(double firstFraction, double secondFraction) {
    }

    private record CandidateKey(
            RoadSegmentId segmentId,
            long proposedBucket,
            long crossedBucket
    ) {
    }

    private record EndpointProjection(
            double fraction,
            double horizontalDistance,
            double verticalGap,
            RoadPoint position
    ) {
    }
}
