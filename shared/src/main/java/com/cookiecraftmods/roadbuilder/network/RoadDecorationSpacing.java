package com.cookiecraftmods.roadbuilder.network;

public record RoadDecorationSpacing(int lamps, int trees) {
    public static final int MIN_LAMPS = 1;
    public static final int MIN_TREES = 10;
    public static final int MAX_SPACING = 4096;
    public static final RoadDecorationSpacing DEFAULTS = new RoadDecorationSpacing(15, 20);

    public RoadDecorationSpacing {
        if (lamps < MIN_LAMPS || lamps > MAX_SPACING || trees < MIN_TREES || trees > MAX_SPACING) {
            throw new IllegalArgumentException("Invalid road decoration spacing");
        }
    }
}
