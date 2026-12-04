package com.cookiecraftmods.roadbuilder.geometry;

import java.util.ArrayList;
import java.util.List;

/** A lateral offset measured along the path's local horizontal normal. */
public final class ParallelRoadGeometry {
    public static final double MAXIMUM_OFFSET = 256;
    private static final int MAX_POINTS = 64;
    private static final double CHORD_TOLERANCE = 0.025;
    private ParallelRoadGeometry() { }

    public static ReferenceGeometry create(ReferenceGeometry source, double offset) {
        return create(source, offset, false, false);
    }

    public static ReferenceGeometry create(ReferenceGeometry source, double offset, boolean pinStart, boolean pinEnd) {
        if (!Double.isFinite(offset) || Math.abs(offset) > MAXIMUM_OFFSET || Math.abs(offset) < 1) {
            throw new IllegalArgumentException("parallel offset must be between 1 and 256 blocks on either side");
        }
        if (!pinStart && !pinEnd && source instanceof StraightGeometry straight) {
            RoadVector shift = source.sample(0).tangent().horizontalLeftUnit().scale(offset);
            return new StraightGeometry(straight.start().add(shift), straight.end().add(shift));
        }
        if (source instanceof RoundaboutGeometry ring) {
            if (pinStart || pinEnd || ring.radius() + offset < RoundaboutGeometry.MINIMUM_RADIUS) {
                throw new IllegalArgumentException("parallel ring is too small");
            }
            return new RoundaboutGeometry(ring.center(), source.sample(0).offsetLaterally(offset).position());
        }
        var path = new OffsetPath(source, offset, pinStart, pinEnd);
        List<RoadPoint> points = new ArrayList<>();
        points.add(path.point(0));
        // Short endpoint intervals align the spline's endpoint tangents with
        // the offset path instead of the chord of the entire first/last bend.
        double tip = Math.min(0.001, source.length() / 1000);
        append(path, 0, tip, points, 0);
        for (int i = 0; i < 8; i++) {
            append(path, tip + (source.length() - 2 * tip) * i / 8,
                    tip + (source.length() - 2 * tip) * (i + 1) / 8, points, 0);
        }
        append(path, source.length() - tip, source.length(), points, 0);
        return new MultiCurveGeometry(points);
    }

    private static void append(OffsetPath path, double from, double to, List<RoadPoint> points, int depth) {
        RoadPoint first = path.point(from);
        RoadPoint last = path.point(to);
        RoadVector chord = first.vectorTo(last);
        boolean subdivide = false;
        for (int i = 1; i <= 3; i++) {
            double fraction = i / 4.0;
            double distance = from + (to - from) * fraction;
            PathSample sample = path.source().sample(distance);
            // A regular parallel curve must keep travelling forward. An inside
            // offset beyond the local bend radius develops a cusp or reverses.
            if (chord.x() * sample.tangent().x() + chord.z() * sample.tangent().z() <= 1e-10) {
                throw new IllegalArgumentException("parallel offset folds inside this bend");
            }
            if (first.add(chord.scale(fraction)).distanceTo(path.point(distance)) > CHORD_TOLERANCE) {
                subdivide = true;
            }
        }
        if (subdivide) {
            if (depth >= 16 || points.size() >= MAX_POINTS - 1) {
                throw new IllegalArgumentException("parallel curve exceeds the geometry detail limit");
            }
            double middle = (from + to) / 2;
            append(path, from, middle, points, depth + 1);
            append(path, middle, to, points, depth + 1);
        } else {
            if (points.size() >= MAX_POINTS) {
                throw new IllegalArgumentException("parallel curve exceeds the geometry detail limit");
            }
            points.add(last);
        }
    }

    private record OffsetPath(ReferenceGeometry source, double offset, boolean pinStart, boolean pinEnd) {
        RoadPoint point(double distance) {
            if ((pinStart && distance == 0) || (pinEnd && distance == source.length())) {
                return distance == 0 ? source.start() : source.end();
            }
            double ramp = Math.min(source.length() / (pinStart && pinEnd ? 2 : 1), Math.max(8, Math.abs(offset) * 2));
            double start = pinStart ? smoothStep(distance / ramp) : 1;
            double end = pinEnd ? smoothStep((source.length() - distance) / ramp) : 1;
            return source.sample(distance).offsetLaterally(offset * start * end).position();
        }

        private static double smoothStep(double value) {
            double t = Math.min(1, value);
            return t * t * (3 - 2 * t);
        }
    }
}
