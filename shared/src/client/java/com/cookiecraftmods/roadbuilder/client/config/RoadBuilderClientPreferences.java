package com.cookiecraftmods.roadbuilder.client.config;

import com.cookiecraftmods.roadbuilder.client.tool.RoadSnapPriority;
import com.cookiecraftmods.roadbuilder.client.tool.RoadSnapSettings;
import com.cookiecraftmods.roadbuilder.network.RoadDecorationSpacing;
import com.cookiecraftmods.roadbuilder.preset.RoadMaterialPalette;
import com.cookiecraftmods.roadbuilder.preset.RoadPreset;

import java.util.Objects;

public record RoadBuilderClientPreferences(
        int schemaVersion,
        boolean invertHorizontalMovement,
        boolean invertHorizontalMouseDrag,
        boolean invertVerticalMouseDrag,
        double snapRange,
        double snapGridSpacing,
        RoadSnapPriority snapPriority,
        boolean snapGridEnabled,
        boolean snapTangentEnabled,
        double guidelineRange,
        boolean streetLamps,
        RoadDecorationSpacing decorationSpacing,
        double lanePortSnapRange,
        RoadMaterialPalette defaultRoadMaterials,
        boolean forceDefaultMaterials
) {
    public static final int CURRENT_SCHEMA_VERSION = 7;
    public static final RoadBuilderClientPreferences DEFAULTS =
            new RoadBuilderClientPreferences(
                    CURRENT_SCHEMA_VERSION,
                    true,
                    true,
                    true,
                    RoadSnapSettings.DEFAULTS.range(),
                    RoadSnapSettings.DEFAULTS.gridSpacing(),
                    RoadSnapSettings.DEFAULTS.priority(),
                    RoadSnapSettings.DEFAULTS.gridEnabled(),
                    RoadSnapSettings.DEFAULTS.tangentEnabled(),
                    RoadSnapSettings.DEFAULTS.guidelineRange(),
                    true,
                    RoadDecorationSpacing.DEFAULTS
            );

    public RoadBuilderClientPreferences(int schemaVersion, boolean invertHorizontalMovement,
            boolean invertHorizontalMouseDrag, boolean invertVerticalMouseDrag, double snapRange,
            double snapGridSpacing, RoadSnapPriority snapPriority, boolean snapGridEnabled,
            boolean snapTangentEnabled, double guidelineRange) {
        this(schemaVersion, invertHorizontalMovement, invertHorizontalMouseDrag, invertVerticalMouseDrag,
                snapRange, snapGridSpacing, snapPriority, snapGridEnabled, snapTangentEnabled, guidelineRange, true);
    }

    public RoadBuilderClientPreferences(int schemaVersion, boolean invertHorizontalMovement,
            boolean invertHorizontalMouseDrag, boolean invertVerticalMouseDrag, double snapRange,
            double snapGridSpacing, RoadSnapPriority snapPriority, boolean snapGridEnabled,
            boolean snapTangentEnabled, double guidelineRange, boolean streetLamps) {
        this(schemaVersion, invertHorizontalMovement, invertHorizontalMouseDrag, invertVerticalMouseDrag,
                snapRange, snapGridSpacing, snapPriority, snapGridEnabled, snapTangentEnabled, guidelineRange, streetLamps,
                RoadDecorationSpacing.DEFAULTS);
    }

    public RoadBuilderClientPreferences(int schemaVersion, boolean invertHorizontalMovement,
            boolean invertHorizontalMouseDrag, boolean invertVerticalMouseDrag, double snapRange,
            double snapGridSpacing, RoadSnapPriority snapPriority, boolean snapGridEnabled,
            boolean snapTangentEnabled, double guidelineRange, boolean streetLamps, RoadDecorationSpacing decorationSpacing) {
        this(schemaVersion, invertHorizontalMovement, invertHorizontalMouseDrag, invertVerticalMouseDrag,
                snapRange, snapGridSpacing, snapPriority, snapGridEnabled, snapTangentEnabled, guidelineRange,
                streetLamps, decorationSpacing, snapRange);
    }

    public RoadBuilderClientPreferences(int schemaVersion, boolean invertHorizontalMovement,
            boolean invertHorizontalMouseDrag, boolean invertVerticalMouseDrag, double snapRange,
            double snapGridSpacing, RoadSnapPriority snapPriority, boolean snapGridEnabled,
            boolean snapTangentEnabled, double guidelineRange, boolean streetLamps,
            RoadDecorationSpacing decorationSpacing, double lanePortSnapRange) {
        this(schemaVersion, invertHorizontalMovement, invertHorizontalMouseDrag, invertVerticalMouseDrag,
                snapRange, snapGridSpacing, snapPriority, snapGridEnabled, snapTangentEnabled, guidelineRange,
                streetLamps, decorationSpacing, lanePortSnapRange, RoadMaterialPalette.DEFAULTS, false);
    }

    public RoadBuilderClientPreferences {
        if (schemaVersion != CURRENT_SCHEMA_VERSION) {
            throw new IllegalArgumentException(
                    "Unsupported client preference schema version " + schemaVersion
            );
        }
        Objects.requireNonNull(decorationSpacing, "decorationSpacing");
        Objects.requireNonNull(defaultRoadMaterials, "defaultRoadMaterials");
        new RoadSnapSettings(
                snapRange,
                snapGridSpacing,
                snapPriority,
                snapGridEnabled,
                snapTangentEnabled,
                guidelineRange,
                lanePortSnapRange
        );
    }

    public RoadPreset constructionPreset(RoadPreset preset) {
        return forceDefaultMaterials ? preset.withForcedMaterials(defaultRoadMaterials) : preset;
    }

    public RoadSnapSettings snapSettings() {
        return new RoadSnapSettings(
                snapRange,
                snapGridSpacing,
                snapPriority,
                snapGridEnabled,
                snapTangentEnabled,
                guidelineRange,
                lanePortSnapRange
        );
    }
}
