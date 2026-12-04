package com.cookiecraftmods.roadbuilder.network;

import com.cookiecraftmods.roadbuilder.geometry.ParallelRoadGeometry;
import com.cookiecraftmods.roadbuilder.geometry.ReferenceGeometry;

import java.util.Collection;

public final class RoadSegmentOffset {
    private RoadSegmentOffset() {
    }

    public static ReferenceGeometry geometry(RoadSegment segment, Collection<RoadSegment> network, int offset) {
        return ParallelRoadGeometry.create(segment.referenceGeometry(), offset,
                isShared(segment, segment.startNodeId(), network), isShared(segment, segment.endNodeId(), network));
    }

    private static boolean isShared(RoadSegment segment, RoadNodeId node, Collection<RoadSegment> network) {
        return network.stream().anyMatch(neighbor -> !neighbor.id().equals(segment.id())
                && (neighbor.startNodeId().equals(node) || neighbor.endNodeId().equals(node)));
    }
}
