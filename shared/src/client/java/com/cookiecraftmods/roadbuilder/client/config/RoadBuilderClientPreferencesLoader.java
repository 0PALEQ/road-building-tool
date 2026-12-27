package com.cookiecraftmods.roadbuilder.client.config;

import com.cookiecraftmods.roadbuilder.RoadBuilder;
import com.cookiecraftmods.roadbuilder.client.tool.RoadSnapPriority;
import com.cookiecraftmods.roadbuilder.config.JsonConfigIO;
import com.cookiecraftmods.roadbuilder.network.RoadDecorationSpacing;
import com.cookiecraftmods.roadbuilder.preset.RoadMaterialPalette;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static com.cookiecraftmods.roadbuilder.config.JsonConfigIO.bool;
import static com.cookiecraftmods.roadbuilder.config.JsonConfigIO.enumValue;
import static com.cookiecraftmods.roadbuilder.config.JsonConfigIO.integer;
import static com.cookiecraftmods.roadbuilder.config.JsonConfigIO.number;

public final class RoadBuilderClientPreferencesLoader {
    public static final String FILE_NAME = "roadbuilder-client.json";

    private static final Set<String> V2_KEYS = Set.of(
            "schema_version",
            "invert_horizontal_movement",
            "invert_horizontal_mouse_drag",
            "invert_vertical_mouse_drag",
            "snap_range",
            "snap_grid_spacing",
            "snap_priority",
            "snap_grid_enabled",
            "snap_tangent_enabled"
    );
    private static final Set<String> V3_KEYS = withKey(V2_KEYS, "guideline_range");
    private static final Set<String> V4_KEYS = withKey(V3_KEYS, "street_lamps");
    private static final Set<String> V5_KEYS = withKey(withKey(V4_KEYS, "lamp_spacing"), "tree_spacing");
    private static final Set<String> V6_KEYS = withKey(V5_KEYS, "lane_port_snap_range");
    private static final Set<String> V7_KEYS = withKey(withKey(V6_KEYS, "default_road_materials"), "force_default_materials");

    private static Set<String> withKey(Set<String> keys, String key) {
        var extended = new java.util.HashSet<>(keys);
        extended.add(key);
        return Set.copyOf(extended);
    }

    private RoadBuilderClientPreferencesLoader() {
    }

    public static RoadBuilderClientPreferences load() {
        return load(FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME));
    }

    public static void save(RoadBuilderClientPreferences preferences) throws IOException {
        save(FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME), preferences);
    }

    public static RoadBuilderClientPreferences load(Path path) {
        if (!Files.exists(path)) {
            RoadBuilderClientPreferences defaults = RoadBuilderClientPreferences.DEFAULTS;
            try {
                save(path, defaults);
            } catch (IOException exception) {
                RoadBuilder.LOGGER.warn(
                        "Could not write default Road Builder client preferences to {}",
                        path,
                        exception
                );
            }
            return defaults;
        }

        try {
            JsonObject root = JsonConfigIO.readObject(path);
            RoadBuilderClientPreferences preferences = decode(root);
            if (integer(root, "schema_version")
                    != RoadBuilderClientPreferences.CURRENT_SCHEMA_VERSION) {
                try {
                    save(path, preferences);
                } catch (IOException exception) {
                    RoadBuilder.LOGGER.warn(
                            "Could not upgrade Road Builder client preferences at {}",
                            path,
                            exception
                    );
                }
            }
            return preferences;
        } catch (IOException | RuntimeException exception) {
            RoadBuilder.LOGGER.warn(
                    "Invalid Road Builder client preferences at {}; using defaults: {}",
                    path,
                    exception.getMessage()
            );
            return RoadBuilderClientPreferences.DEFAULTS;
        }
    }

    static RoadBuilderClientPreferences decode(JsonObject root) {
        int schemaVersion = integer(root, "schema_version");
        JsonConfigIO.requireExactKeys(root, switch (schemaVersion) {
            case 2 -> V2_KEYS;
            case 3 -> V3_KEYS;
            case 4 -> V4_KEYS;
            case 5 -> V5_KEYS;
            case 6 -> V6_KEYS;
            case 7 -> V7_KEYS;
            default -> throw new IllegalArgumentException("Unsupported client preference schema version " + schemaVersion);
        });
        return new RoadBuilderClientPreferences(
                RoadBuilderClientPreferences.CURRENT_SCHEMA_VERSION,
                bool(root, "invert_horizontal_movement"),
                bool(root, "invert_horizontal_mouse_drag"),
                bool(root, "invert_vertical_mouse_drag"),
                number(root, "snap_range"),
                number(root, "snap_grid_spacing"),
                enumValue(root, "snap_priority", RoadSnapPriority.class),
                bool(root, "snap_grid_enabled"),
                bool(root, "snap_tangent_enabled"),
                schemaVersion == 2
                        ? RoadBuilderClientPreferences.DEFAULTS.guidelineRange()
                        : number(root, "guideline_range"),
                schemaVersion < 4 || bool(root, "street_lamps"),
                schemaVersion < 5 ? RoadDecorationSpacing.DEFAULTS
                        : new RoadDecorationSpacing(integer(root, "lamp_spacing"), integer(root, "tree_spacing")),
                number(root, schemaVersion < 6 ? "snap_range" : "lane_port_snap_range"),
                schemaVersion < 7 ? RoadBuilderClientPreferences.DEFAULTS.defaultRoadMaterials()
                        : RoadMaterialPalette.CODEC.parse(JsonOps.INSTANCE, root.get("default_road_materials"))
                                .result().orElseThrow(() -> new IllegalArgumentException("Invalid road materials")),
                schemaVersion >= 7 && bool(root, "force_default_materials")
        );
    }

    static void save(Path path, RoadBuilderClientPreferences preferences)
            throws IOException {
        JsonObject root = new JsonObject();
        root.addProperty("schema_version", preferences.schemaVersion());
        root.addProperty(
                "invert_horizontal_movement",
                preferences.invertHorizontalMovement()
        );
        root.addProperty(
                "invert_horizontal_mouse_drag",
                preferences.invertHorizontalMouseDrag()
        );
        root.addProperty(
                "invert_vertical_mouse_drag",
                preferences.invertVerticalMouseDrag()
        );
        root.addProperty("snap_range", preferences.snapRange());
        root.addProperty("lane_port_snap_range", preferences.lanePortSnapRange());
        root.addProperty(
                "snap_grid_spacing",
                preferences.snapGridSpacing()
        );
        root.addProperty("snap_priority", preferences.snapPriority().name());
        root.addProperty(
                "snap_grid_enabled",
                preferences.snapGridEnabled()
        );
        root.addProperty(
                "snap_tangent_enabled",
                preferences.snapTangentEnabled()
        );
        root.addProperty("guideline_range", preferences.guidelineRange());
        root.addProperty("street_lamps", preferences.streetLamps());
        root.addProperty("lamp_spacing", preferences.decorationSpacing().lamps());
        root.addProperty("tree_spacing", preferences.decorationSpacing().trees());
        root.add("default_road_materials", RoadMaterialPalette.CODEC
                .encodeStart(JsonOps.INSTANCE, preferences.defaultRoadMaterials())
                .result().orElseThrow(() -> new IOException("Cannot encode default road materials")));
        root.addProperty("force_default_materials", preferences.forceDefaultMaterials());

        JsonConfigIO.writeAtomic(path, FILE_NAME, root);
    }
}
