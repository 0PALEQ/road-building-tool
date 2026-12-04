package com.cookiecraftmods.roadbuilder.network;

import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

public record PreparedSegmentReplacement(
        long expectedRevision,
        RoadSegment original,
        List<RoadSegment> replacements,
        List<RoadNode> addedNodes,
        List<RoadNode> movedNodes,
        List<LaneConnectorId> removedConnectorIds,
        List<LaneConnector> addedConnectors
) {
    public PreparedSegmentReplacement {
        if (expectedRevision < 0) {
            throw new IllegalArgumentException("expectedRevision must be non-negative");
        }
        Objects.requireNonNull(original, "original");
        replacements = List.copyOf(replacements);
        addedNodes = List.copyOf(addedNodes);
        movedNodes = List.copyOf(movedNodes);
        removedConnectorIds = List.copyOf(Objects.requireNonNull(
                removedConnectorIds, "removedConnectorIds"
        ));
        addedConnectors = List.copyOf(Objects.requireNonNull(
                addedConnectors, "addedConnectors"
        ));
        if (replacements.isEmpty() || replacements.size() != addedNodes.size() + 1
                || !original.id().equals(replacements.get(0).id())
                || !original.startNodeId().equals(replacements.get(0).startNodeId())
                || !original.endNodeId().equals(replacements.get(replacements.size() - 1).endNodeId())
                || replacements.stream().anyMatch(segment -> !original.roadId().equals(segment.roadId()))
                || movedNodes.stream().anyMatch(node -> !node.id().equals(original.startNodeId())
                        && !node.id().equals(original.endNodeId()))) {
            throw new IllegalArgumentException(
                    "replacement must preserve segment and boundary node identities"
            );
        }
        for (int index = 0; index < addedNodes.size(); index++) {
            RoadNodeId boundary = addedNodes.get(index).id();
            if (!boundary.equals(replacements.get(index).endNodeId())
                    || !boundary.equals(replacements.get(index + 1).startNodeId())) {
                throw new IllegalArgumentException("replacement segments must share their interior boundary");
            }
        }
    }

    public PreparedSegmentReplacement(long expectedRevision, RoadSegment original, RoadSegment replacement,
            List<LaneConnectorId> removedConnectorIds, List<LaneConnector> addedConnectors) {
        this(expectedRevision, original, List.of(replacement), List.of(), List.of(), removedConnectorIds, addedConnectors);
    }

    public PreparedSegmentReplacement(long expectedRevision, RoadSegment original, List<RoadSegment> replacements,
            List<RoadNode> addedNodes, List<LaneConnectorId> removedConnectorIds, List<LaneConnector> addedConnectors) {
        this(expectedRevision, original, replacements, addedNodes, List.of(), removedConnectorIds, addedConnectors);
    }

    public RoadSegment replacement() {
        return replacements.get(0);
    }

    public List<RoadNodeId> affectedNodes() {
        return Stream.concat(Stream.of(original.startNodeId(), original.endNodeId()),
                addedNodes.stream().map(RoadNode::id)).toList();
    }
}
