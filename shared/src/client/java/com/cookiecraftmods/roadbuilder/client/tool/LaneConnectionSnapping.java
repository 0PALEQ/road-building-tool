package com.cookiecraftmods.roadbuilder.client.tool;

import com.cookiecraftmods.roadbuilder.geometry.RoadPoint;
import com.cookiecraftmods.roadbuilder.geometry.RoadVector;
import com.cookiecraftmods.roadbuilder.network.RoadGraphSnapshot;
import com.cookiecraftmods.roadbuilder.network.AuxiliaryLanePorts;
import com.cookiecraftmods.roadbuilder.network.RoadNode;

import java.util.Collection;
import java.util.Comparator;
import java.util.Optional;

// Lane ports compete with enabled node snapping only during endpoint selection.
public final class LaneConnectionSnapping {
    private LaneConnectionSnapping() { }

    /** Continue an open road end, regardless of its reference-line orientation. */
    public static RoadVector openEndDirection(RoadGraphSnapshot graph, RoadPoint position, boolean atStart) {
        if (graph == null) return null;
        var node = graph.nodes().values().stream()
                .filter(candidate -> candidate.position().distanceTo(position) < 1.0e-6)
                .findFirst().orElse(null);
        if (node == null) return null;
        var incident = graph.segments().values().stream()
                .filter(segment -> segment.startNodeId().equals(node.id())
                        || segment.endNodeId().equals(node.id())).toList();
        // Junctions have several possible arms; keep the player's direction there.
        if (incident.size() != 1) return null;
        var segment = incident.get(0);
        var geometry = segment.referenceGeometry();
        boolean segmentStart = segment.startNodeId().equals(node.id());
        var tangent = geometry.sample(segmentStart ? 0 : geometry.length()).tangent();
        return tangent.scale(segmentStart == atStart ? -1 : 1);
    }

    public static boolean selectingEndpoint(RoadBuilderTool tool, boolean hasStart, int controls) {
        return switch (tool) {
            case STRAIGHT_ROAD -> true;
            case SIMPLE_CURVE -> !hasStart || controls >= 1;
            case COMPLEX_CURVE -> !hasStart || controls >= 2;
            case FREEHAND_DRAW -> !hasStart || controls == 1;
            default -> false;
        };
    }

    public static Optional<AuxiliaryLanePorts.Port> nearest(RoadPoint surface, RoadPoint elevated,
            CursorRay ray, Collection<AuxiliaryLanePorts.Port> ports, Collection<RoadNode> nodes,
            double portRange, double nodeRange) {
        double centerDistance = nodes.stream()
                .filter(node -> Math.abs(node.position().y() - elevated.y())
                        <= RoadSnapResolver.NODE_SNAP_MAXIMUM_VERTICAL_GAP)
                .filter(node -> horizontalDistance(node.position(), elevated) <= nodeRange)
                .mapToDouble(node -> aimDistance(elevated, ray, node.position()))
                .min().orElse(Double.POSITIVE_INFINITY);
        return ports.stream()
                .filter(port -> Math.min(Math.abs(port.position().y() - surface.y()),
                        Math.abs(port.position().y() - elevated.y())) <= 2)
                .map(port -> new PortCandidate(port, aimDistance(surface, ray, port.position())))
                .filter(candidate -> candidate.distance() <= portRange
                        && (candidate.distance() <= 0.65 || candidate.distance() < centerDistance))
                .min(Comparator.comparingDouble(PortCandidate::distance)
                        .thenComparingDouble(candidate -> Math.abs(candidate.port().position().y() - surface.y()))
                        .thenComparing(candidate -> candidate.port().segmentId())
                        .thenComparing(candidate -> candidate.port().laneId()))
                .map(PortCandidate::port);
    }

    private static double aimDistance(RoadPoint cursor, CursorRay ray, RoadPoint target) {
        if (ray != null && Math.abs(ray.direction().y()) > 1e-6) {
            // The marker is drawn just above the road block, on the same plane used for aiming.
            double distance = (target.y() + 1.05 - ray.origin().y()) / ray.direction().y();
            if (distance >= 0 && distance <= ray.maximumDistance()) {
                return horizontalDistance(ray.origin().add(ray.direction().scale(distance)), target);
            }
        }
        return horizontalDistance(cursor, target);
    }

    private static double horizontalDistance(RoadPoint first, RoadPoint second) {
        return Math.hypot(first.x() - second.x(), first.z() - second.z());
    }

    private record PortCandidate(AuxiliaryLanePorts.Port port, double distance) {}
}
