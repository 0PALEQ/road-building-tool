package com.cookiecraftmods.roadbuilder.client.tool;

import com.cookiecraftmods.roadbuilder.geometry.PathSample;
import com.cookiecraftmods.roadbuilder.geometry.RoadPoint;
import com.cookiecraftmods.roadbuilder.geometry.RoadVector;
import com.cookiecraftmods.roadbuilder.network.RoadSegment;
import com.cookiecraftmods.roadbuilder.network.RoadSegmentId;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

final class RoadSegmentHoverSelector {
    private static final double EXTRA_PICK_RADIUS = 0.75;
    private static final double PARALLEL_EPSILON = 1.0E-9;

    private static final int MAXIMUM_CACHED_SEGMENTS = 64;
    private static final Comparator<Candidate> PICK_ORDER = Comparator
            .comparingDouble(Candidate::distance)
            .thenComparingDouble(Candidate::rayDistance)
            .thenComparing(candidate -> candidate.segment().id());

    private final RoadSnapIndex index;
    private final Map<RoadSegmentId, RoadPoint[]> samples = new LinkedHashMap<>(16, 0.75f, true);
    private CursorRay lastRay;
    private Optional<Candidate> lastCandidate = Optional.empty();

    RoadSegmentHoverSelector(RoadSnapIndex index) {
        this.index = index;
    }

    Optional<RoadSegment> select(CursorRay ray) {
        return selectCandidate(ray).map(Candidate::segment);
    }

    Optional<Hit> selectHit(CursorRay ray) {
        return selectCandidate(ray).map(candidate -> new Hit(candidate.segment(),
                candidate.segment().referenceGeometry().sample(candidate.pathDistance())));
    }

    private Optional<Candidate> selectCandidate(CursorRay ray) {
        if (!ray.equals(lastRay)) {
            Candidate best = null;
            for (RoadSegment segment : index.segmentsAlong(ray)) {
                Candidate candidate = candidate(segment, ray);
                if (candidate != null && (best == null || PICK_ORDER.compare(candidate, best) < 0)) {
                    best = candidate;
                }
            }
            lastCandidate = Optional.ofNullable(best);
            lastRay = ray;
        }
        return lastCandidate;
    }

    private RoadPoint[] samples(RoadSegment segment) {
        RoadPoint[] cached = samples.get(segment.id());
        if (cached != null) {
            return cached;
        }
        var geometry = segment.referenceGeometry();
        double length = geometry.length();
        int count = Math.max(1, Math.min(2_048, (int) Math.ceil(length / 0.5)));
        RoadPoint[] points = new RoadPoint[count + 1];
        for (int i = 0; i <= count; i++) {
            double distance = i == count ? length : length * i / count;
            points[i] = geometry.sample(distance).position();
        }
        if (samples.size() == MAXIMUM_CACHED_SEGMENTS) {
            samples.remove(samples.keySet().iterator().next());
        }
        samples.put(segment.id(), points);
        return points;
    }

    private Candidate candidate(RoadSegment segment, CursorRay ray) {
        double length = segment.referenceGeometry().length();
        RoadPoint[] points = samples(segment);
        int sampleCount = points.length - 1;
        Candidate best = null;
        double previousDistance = 0;
        for (int index = 1; index <= sampleCount; index++) {
            double distance = index == sampleCount
                    ? length
                    : length * index / sampleCount;
            Candidate candidate = lineCandidate(
                    segment, ray, points[index - 1], points[index], previousDistance, distance);
            if (candidate != null && (best == null
                    || candidate.distance() < best.distance()
                    || candidate.distance() == best.distance()
                    && candidate.rayDistance() < best.rayDistance())) {
                best = candidate;
            }
            previousDistance = distance;
        }
        return best;
    }

    private static Candidate lineCandidate(
            RoadSegment segment,
            CursorRay ray,
            RoadPoint start,
            RoadPoint end,
            double from,
            double to
    ) {
        RoadVector segmentVector = start.vectorTo(end);
        RoadVector originToStart = ray.origin().vectorTo(start);
        RoadVector direction = ray.direction();

        double segmentLengthSquared = segmentVector.dot(segmentVector);
        if (segmentLengthSquared == 0.0) {
            return null;
        }
        double directionDotSegment = direction.dot(segmentVector);
        double directionDotOffset = direction.dot(originToStart);
        double segmentDotOffset = segmentVector.dot(originToStart);
        double denominator = segmentLengthSquared
                - directionDotSegment * directionDotSegment;

        double segmentParameter;
        if (denominator <= PARALLEL_EPSILON) {
            segmentParameter = clamp(
                    -segmentDotOffset / segmentLengthSquared,
                    0.0,
                    1.0
            );
        } else {
            segmentParameter = clamp(
                    (directionDotSegment * directionDotOffset - segmentDotOffset)
                            / denominator,
                    0.0,
                    1.0
            );
        }

        RoadPoint segmentPoint = start.add(segmentVector.scale(segmentParameter));
        double rayDistance = direction.dot(ray.origin().vectorTo(segmentPoint));
        rayDistance = clamp(rayDistance, 0.0, ray.maximumDistance());
        RoadPoint rayPoint = ray.origin().add(direction.scale(rayDistance));
        double distance = rayPoint.distanceTo(segmentPoint);
        double pickRadius = segment.presetSnapshot().surfaceBlockWidth() / 2.0
                + EXTRA_PICK_RADIUS;
        if (distance > pickRadius) {
            return null;
        }
        return new Candidate(segment, distance, rayDistance, from + (to - from) * segmentParameter);
    }

    private static double clamp(double value, double minimum, double maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    record Hit(RoadSegment segment, PathSample sample) {
    }

    private record Candidate(RoadSegment segment, double distance, double rayDistance, double pathDistance) {
    }
}
