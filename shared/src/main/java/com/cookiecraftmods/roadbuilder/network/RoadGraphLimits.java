package com.cookiecraftmods.roadbuilder.network;

public record RoadGraphLimits(
        int maximumRoadCount,
        int maximumNodeCount,
        int maximumSegmentCount,
        int maximumLaneCount,
        int maximumConnectorCount
) {
    private static final int COLLECTION_CAPACITY = Integer.MAX_VALUE;

    public RoadGraphLimits {
        requirePositive(maximumRoadCount, "maximumRoadCount");
        requirePositive(maximumNodeCount, "maximumNodeCount");
        requirePositive(maximumSegmentCount, "maximumSegmentCount");
        requirePositive(maximumLaneCount, "maximumLaneCount");
        requirePositive(maximumConnectorCount, "maximumConnectorCount");
    }

    public static RoadGraphLimits defaults() {
        return new RoadGraphLimits(
                COLLECTION_CAPACITY,
                COLLECTION_CAPACITY,
                COLLECTION_CAPACITY,
                COLLECTION_CAPACITY,
                COLLECTION_CAPACITY
        );
    }

    private static void requirePositive(int value, String name) {
        if (value < 1) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }
}
