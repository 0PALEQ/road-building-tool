package com.cookiecraftmods.roadbuilder.placement;

import com.cookiecraftmods.roadbuilder.geometry.PathSample;
import com.cookiecraftmods.roadbuilder.geometry.ReferenceGeometry;
import com.cookiecraftmods.roadbuilder.geometry.RoadPoint;
import com.cookiecraftmods.roadbuilder.network.RoadId;
import com.cookiecraftmods.roadbuilder.network.RoadNodeId;

import java.util.function.BiConsumer;

final class RoadDecorationStations {
    private static final double DISTANCE_TOLERANCE = 1e-7;

    private RoadDecorationStations() {}

    static Spacing visit(ReferenceGeometry geometry, double lateralOffset, double interval, Spacing spacing,
            BiConsumer<PathSample, Integer> visitor) {
        int steps = Math.max(1, (int) Math.ceil(geometry.length() / RoadPathPlanner.MAXIMUM_PATH_STEP));
        PathSample previous = geometry.sample(0.0, lateralOffset);
        double untilNext = spacing.untilNext();
        int station = spacing.station();
        for (int step = 1; step <= steps; step++) {
            double distance = step == steps ? geometry.length() : geometry.length() * step / steps;
            PathSample next = geometry.sample(distance, lateralOffset);
            double span = previous.position().distanceTo(next.position());
            while (span > 0.0 && untilNext <= span + DISTANCE_TOLERANCE) {
                double fraction = Math.min(1.0, untilNext / span);
                RoadPoint position = previous.position().add(previous.position().vectorTo(next.position()).scale(fraction));
                double referenceDistance = previous.distance() + (next.distance() - previous.distance()) * fraction;
                PathSample reference = geometry.sample(Math.min(geometry.length(), referenceDistance));
                visitor.accept(new PathSample(reference.distance(), position, reference.tangent()), station);
                untilNext += interval;
                station++;
            }
            untilNext -= span;
            previous = next;
        }
        return new Spacing(untilNext, station);
    }

    record Endpoint(RoadId road, RoadNodeId node, double lateralOffset) {}

    record Spacing(double untilNext, int station) {}
}
