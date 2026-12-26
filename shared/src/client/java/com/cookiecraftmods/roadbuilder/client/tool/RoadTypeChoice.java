package com.cookiecraftmods.roadbuilder.client.tool;

import com.cookiecraftmods.roadbuilder.network.RoadStructureSettings;
import com.cookiecraftmods.roadbuilder.network.RoadStructureSettings.QuaySide;
import com.cookiecraftmods.roadbuilder.network.RoadStructureSettings.Type;

import java.util.List;

public enum RoadTypeChoice {
    KEEP, AUTOMATIC, BASIC, TUNNEL, VIADUCT, QUAY;

    private static final List<RoadTypeChoice> REPLACEMENT = List.of(values());
    private static final List<RoadTypeChoice> CONSTRUCTION = REPLACEMENT.subList(1, REPLACEMENT.size());

    public static List<RoadTypeChoice> options(boolean replacing) {
        return replacing ? REPLACEMENT : CONSTRUCTION;
    }

    public RoadStructureSettings settings(QuaySide sides) {
        return switch (this) {
            case KEEP -> RoadStructureSettings.LEGACY;
            case AUTOMATIC -> RoadStructureSettings.AUTOMATIC;
            case BASIC -> RoadStructureSettings.BASIC.withSunkenRoad(true);
            case TUNNEL -> new RoadStructureSettings(Type.TUNNEL, false, QuaySide.NONE);
            case VIADUCT -> new RoadStructureSettings(Type.VIADUCT, false, QuaySide.NONE);
            case QUAY -> sides == QuaySide.NONE ? RoadStructureSettings.AUTOMATIC
                    : new RoadStructureSettings(Type.BASIC, true, sides);
        };
    }
}
