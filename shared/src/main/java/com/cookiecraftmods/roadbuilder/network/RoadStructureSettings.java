package com.cookiecraftmods.roadbuilder.network;

import java.util.Objects;

public record RoadStructureSettings(Type type, boolean sunkenRoad, QuaySide quaySide, boolean streetLamps,
        RoadDecorationSpacing decorationSpacing) {
    private static final int STREET_LAMPS_DISABLED = 0x40;
    public static final RoadStructureSettings LEGACY = legacy(false);
    public static final RoadStructureSettings BASIC = new RoadStructureSettings(Type.BASIC, false, QuaySide.NONE);
    public static final RoadStructureSettings AUTOMATIC = new RoadStructureSettings(Type.AUTOMATIC, false, QuaySide.NONE);

    public RoadStructureSettings(Type type, boolean sunkenRoad, QuaySide quaySide) {
        this(type, sunkenRoad, quaySide, true);
    }

    public RoadStructureSettings(Type type, boolean sunkenRoad, QuaySide quaySide, boolean streetLamps) {
        this(type, sunkenRoad, quaySide, streetLamps, RoadDecorationSpacing.DEFAULTS);
    }

    public RoadStructureSettings {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(quaySide, "quaySide");
        Objects.requireNonNull(decorationSpacing, "decorationSpacing");
        if (type != Type.BASIC && type != Type.AUTOMATIC && quaySide != QuaySide.NONE) {
            throw new IllegalArgumentException("a quay wall requires a basic road");
        }
        if (sunkenRoad && type != Type.LEGACY && type != Type.BASIC && type != Type.AUTOMATIC) {
            throw new IllegalArgumentException("an open cut requires a basic road");
        }
    }

    public static RoadStructureSettings legacy(boolean sunkenRoad) {
        return new RoadStructureSettings(Type.LEGACY, sunkenRoad, QuaySide.NONE);
    }

    public boolean allowsMedianTrees() {
        return type == Type.BASIC;
    }

    public boolean forcesTerrain() {
        return type == Type.BASIC && sunkenRoad;
    }

    public RoadStructureSettings withSunkenRoad(boolean enabled) {
        return new RoadStructureSettings(type, enabled, quaySide, streetLamps, decorationSpacing);
    }

    public RoadStructureSettings withStreetLamps(boolean enabled) {
        return withDecorations(enabled, decorationSpacing);
    }

    public RoadStructureSettings withDecorations(boolean lamps, RoadDecorationSpacing spacing) {
        return new RoadStructureSettings(type, sunkenRoad, quaySide, lamps, spacing);
    }

    public RoadStructureSettings reversed() {
        return switch (quaySide) {
            case NONE, BOTH -> this;
            case LEFT -> new RoadStructureSettings(type, sunkenRoad, QuaySide.RIGHT, streetLamps, decorationSpacing);
            case RIGHT -> new RoadStructureSettings(type, sunkenRoad, QuaySide.LEFT, streetLamps, decorationSpacing);
        };
    }

    public RoadStructureSettings resolve(Type selected) {
        if (type != Type.AUTOMATIC || selected == Type.AUTOMATIC || selected == Type.LEGACY) {
            throw new IllegalArgumentException("expected an automatic request and a concrete road type");
        }
        return selected == Type.BASIC
                ? new RoadStructureSettings(selected, sunkenRoad, quaySide, streetLamps, decorationSpacing)
                : new RoadStructureSettings(selected, false, QuaySide.NONE, streetLamps, decorationSpacing);
    }

    public int serializedId() {
        // Keep the two values used by the former Sunken Road boolean readable.
        int typeId = switch (type) {
            case LEGACY -> sunkenRoad ? 1 : 0;
            case BASIC -> (quaySide == QuaySide.BOTH ? 26 : 16 + quaySide.ordinal() * 2) + (sunkenRoad ? 1 : 0);
            case VIADUCT -> 22;
            case SOLID_BASE -> 23;
            case TUNNEL -> 24;
            case AUTOMATIC -> 32 + quaySide.ordinal() * 2 + (sunkenRoad ? 1 : 0);
        };
        return streetLamps ? typeId : typeId | STREET_LAMPS_DISABLED;
    }

    public static RoadStructureSettings fromSerializedId(int id) {
        int typeId = id & ~STREET_LAMPS_DISABLED;
        RoadStructureSettings settings = switch (typeId) {
            case 0, 1 -> legacy(typeId == 1);
            case 16, 17, 18, 19, 20, 21 ->
                    new RoadStructureSettings(Type.BASIC, (typeId & 1) == 1, QuaySide.values()[(typeId - 16) / 2]);
            case 22 -> new RoadStructureSettings(Type.VIADUCT, false, QuaySide.NONE);
            case 23 -> new RoadStructureSettings(Type.SOLID_BASE, false, QuaySide.NONE);
            case 24 -> new RoadStructureSettings(Type.TUNNEL, false, QuaySide.NONE);
            case 26, 27 -> new RoadStructureSettings(Type.BASIC, typeId == 27, QuaySide.BOTH);
            case 32, 33, 34, 35, 36, 37, 38, 39 ->
                    new RoadStructureSettings(Type.AUTOMATIC, (typeId & 1) == 1, QuaySide.values()[(typeId - 32) / 2]);
            default -> throw new IllegalArgumentException("invalid road structure settings " + id);
        };
        return typeId == id ? settings : settings.withStreetLamps(false);
    }

    public enum Type {
        LEGACY, BASIC, VIADUCT, SOLID_BASE, TUNNEL, AUTOMATIC
    }

    public enum QuaySide {
        NONE, LEFT, RIGHT, BOTH;

        public boolean left() { return this == LEFT || this == BOTH; }
        public boolean right() { return this == RIGHT || this == BOTH; }

        public static QuaySide of(boolean left, boolean right) {
            return left ? (right ? BOTH : LEFT) : (right ? RIGHT : NONE);
        }
    }
}
