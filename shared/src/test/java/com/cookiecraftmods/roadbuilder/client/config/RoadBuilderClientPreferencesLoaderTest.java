package com.cookiecraftmods.roadbuilder.client.config;

import com.cookiecraftmods.roadbuilder.client.tool.RoadSnapPriority;
import com.cookiecraftmods.roadbuilder.network.RoadDecorationSpacing;
import com.cookiecraftmods.roadbuilder.compat.MinecraftIds;
import com.cookiecraftmods.roadbuilder.preset.RoadPresetTemplates;
import com.cookiecraftmods.roadbuilder.preset.RoadSurfaceRole;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoadBuilderClientPreferencesLoaderTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void savedPreferencesReplaceExistingFileAndRoundTrip() throws Exception {
        Path path = temporaryDirectory.resolve("client.json");
        RoadBuilderClientPreferencesLoader.load(path);
        var materials = RoadBuilderClientPreferences.DEFAULTS.defaultRoadMaterials()
                .withBlockSet(RoadSurfaceRole.RAILING, List.of(MinecraftIds.id("minecraft", "stone"),
                        MinecraftIds.id("minecraft", "andesite")));
        var edited = new RoadBuilderClientPreferences(
                RoadBuilderClientPreferences.CURRENT_SCHEMA_VERSION,
                false, true, false, 4.5, 2.0,
                RoadSnapPriority.GRID_TANGENT_ANGLE, false, false, 320.0, false,
                new RoadDecorationSpacing(11, 24), 1.25, materials, true);

        RoadBuilderClientPreferencesLoader.save(path, edited);

        assertEquals(edited, RoadBuilderClientPreferencesLoader.load(path));
        assertEquals(materials, edited.constructionPreset(RoadPresetTemplates.blank()).materialPalette());
    }

    @Test
    void versionSixRetainsIndependentLaneSnappingAndLeavesOverridesOff() throws Exception {
        Path path = temporaryDirectory.resolve("client.json");
        RoadBuilderClientPreferencesLoader.load(path);
        var json = com.cookiecraftmods.roadbuilder.config.JsonConfigIO.readObject(path);
        json.addProperty("schema_version", 6);
        json.addProperty("lane_port_snap_range", 1.25);
        json.remove("default_road_materials");
        json.remove("force_default_materials");
        Files.writeString(path, json.toString());

        var migrated = RoadBuilderClientPreferencesLoader.load(path);
        assertEquals(1.25, migrated.lanePortSnapRange());
        assertFalse(migrated.forceDefaultMaterials());
        var original = RoadPresetTemplates.blank();
        assertEquals(original, migrated.constructionPreset(original));
        assertEquals(migrated, RoadBuilderClientPreferencesLoader.load(path));
    }

    @Test
    void missingFileCreatesAndReturnsRequestedInvertedDefaults() throws Exception {
        Path path = temporaryDirectory.resolve("nested").resolve("client.json");

        RoadBuilderClientPreferences preferences =
                RoadBuilderClientPreferencesLoader.load(path);

        assertEquals(RoadBuilderClientPreferences.DEFAULTS, preferences);
        assertTrue(preferences.invertHorizontalMovement());
        assertTrue(preferences.invertHorizontalMouseDrag());
        assertTrue(preferences.invertVerticalMouseDrag());
        assertEquals(150.0, preferences.guidelineRange());
        assertTrue(preferences.streetLamps());
        assertTrue(Files.isRegularFile(path));
    }

    @Test
    void validFileCanRestoreConventionalDirections() throws Exception {
        Path path = temporaryDirectory.resolve("client.json");
        Files.writeString(path, """
                {
                  "schema_version": 2,
                  "invert_horizontal_movement": false,
                  "invert_horizontal_mouse_drag": false,
                  "invert_vertical_mouse_drag": false,
                  "snap_range": 4.0,
                  "snap_grid_spacing": 2.0,
                  "snap_priority": "GRID_TANGENT_ANGLE",
                  "snap_grid_enabled": true,
                  "snap_tangent_enabled": false
                }
                """);

        RoadBuilderClientPreferences preferences =
                RoadBuilderClientPreferencesLoader.load(path);

        assertFalse(preferences.invertHorizontalMovement());
        assertFalse(preferences.invertHorizontalMouseDrag());
        assertFalse(preferences.invertVerticalMouseDrag());
        assertEquals(4.0, preferences.snapRange());
        assertEquals(4.0, preferences.lanePortSnapRange());
        assertEquals(2.0, preferences.snapGridSpacing());
        assertFalse(preferences.snapTangentEnabled());
        assertEquals(150.0, preferences.guidelineRange());
        String upgraded = Files.readString(path);
        assertTrue(upgraded.contains("\"schema_version\": 7"));
        assertFalse(preferences.forceDefaultMaterials());
        assertEquals(RoadPresetTemplates.blank().materialPalette(), preferences.defaultRoadMaterials());
        assertTrue(upgraded.contains("\"guideline_range\": 150.0"));
        assertTrue(preferences.streetLamps());
        assertEquals(RoadDecorationSpacing.DEFAULTS, preferences.decorationSpacing());
    }

    @Test
    void configuredGuidelineRangeIsLoaded() throws Exception {
        Path path = temporaryDirectory.resolve("client.json");
        Files.writeString(path, """
                {
                  "schema_version": 3,
                  "invert_horizontal_movement": true,
                  "invert_horizontal_mouse_drag": true,
                  "invert_vertical_mouse_drag": true,
                  "snap_range": 2.5,
                  "snap_grid_spacing": 1.0,
                  "snap_priority": "TANGENT_ANGLE_GRID",
                  "snap_grid_enabled": true,
                  "snap_tangent_enabled": true,
                  "guideline_range": 320.0
                }
                """);

        RoadBuilderClientPreferences preferences =
                RoadBuilderClientPreferencesLoader.load(path);

        assertEquals(320.0, preferences.guidelineRange());
        assertEquals(320.0, preferences.snapSettings().guidelineRange());
    }

    @Test
    void malformedOrUnknownSchemaFallsBackWithoutOverwritingTheFile() throws Exception {
        Path path = temporaryDirectory.resolve("client.json");
        String invalid = """
                {
                  "schema_version": 3,
                  "invert_horizontal_movement": true,
                  "invert_horizontal_mouse_drag": true,
                  "invert_vertical_mouse_drag": true
                }
                """;
        Files.writeString(path, invalid);

        assertEquals(
                RoadBuilderClientPreferences.DEFAULTS,
                RoadBuilderClientPreferencesLoader.load(path)
        );
        assertEquals(invalid, Files.readString(path));
    }
}
