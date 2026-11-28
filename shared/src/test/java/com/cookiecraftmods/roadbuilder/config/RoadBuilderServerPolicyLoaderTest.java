package com.cookiecraftmods.roadbuilder.config;

import com.cookiecraftmods.roadbuilder.placement.ConstructionLimits;
import com.cookiecraftmods.roadbuilder.preset.TrafficHandedness;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoadBuilderServerPolicyLoaderTest {
    @TempDir
    Path directory;

    @Test
    void createsValidatedDefaultsAndLoadsExplicitPolicy() throws Exception {
        Path path = directory.resolve("nested").resolve("server.json");
        assertEquals(
                RoadBuilderServerPolicy.DEFAULTS,
                RoadBuilderServerPolicyLoader.load(path)
        );
        Files.writeString(path, """
                {
                  "schema_version": 1,
                  "maximum_distance": 256.0,
                  "maximum_affected_blocks": 65536,
                  "maximum_touched_chunks": 128,
                  "maximum_planning_candidates": 500000,
                  "maximum_grade": 0.75,
                  "transitions_per_tick": 512,
                  "force_restore_permission_level": 3,
                  "traffic_handedness": "LHT",
                  "durable_journal_required": true
                }
                """);

        RoadBuilderServerPolicy loaded =
                RoadBuilderServerPolicyLoader.load(path);
        assertEquals(256.0, loaded.constructionLimits().maximumDistance());
        assertEquals(15, loaded.constructionLimits().minimumRoadTypeLength());
        assertEquals(512, loaded.transitionsPerTick());
        assertEquals(3, loaded.forceRestorePermissionLevel());
    }

    @Test
    void invalidPolicyIsPreservedAndFallsBackSafely() throws Exception {
        Path path = directory.resolve("server.json");
        String invalid = "{\"schema_version\":99}";
        Files.writeString(path, invalid);

        assertEquals(
                RoadBuilderServerPolicy.DEFAULTS,
                RoadBuilderServerPolicyLoader.load(path)
        );
        assertEquals(invalid, Files.readString(path));
        assertThrows(IllegalArgumentException.class, () -> RoadBuilderServerPolicyLoader.updateConfigured(
                path, RoadBuilderServerPolicy.DEFAULTS, RoadBuilderServerPolicy.DEFAULTS));
        assertEquals(invalid, Files.readString(path));
    }

    @Test
    void editorUpdatesActiveValuesAndRejectsAStaleDraft() throws Exception {
        Path path = directory.resolve("server.json");
        RoadBuilderServerPolicy initial = RoadBuilderServerPolicyLoader.load(path);
        ConstructionLimits limits = new ConstructionLimits(768.5, 90_000, 128, 300_000, 0.75, 24);
        RoadBuilderServerPolicy draft = new RoadBuilderServerPolicy(
                initial.schemaVersion(), limits, 512, 4, TrafficHandedness.LHT, false);

        RoadBuilderServerPolicy saved = RoadBuilderServerPolicyLoader.updateConfigured(path, initial, draft)
                .orElseThrow();
        assertEquals(new RoadBuilderServerPolicy(initial.schemaVersion(), limits, 512,
                initial.forceRestorePermissionLevel(), TrafficHandedness.LHT, initial.durableJournalRequired()), saved);
        assertEquals(saved, RoadBuilderServerPolicyLoader.readConfigured(path));
        assertEquals(saved, RoadBuilderServerPolicyLoader.load(path));

        assertTrue(RoadBuilderServerPolicyLoader.updateConfigured(path, initial, initial).isEmpty());
        assertEquals(saved, RoadBuilderServerPolicyLoader.readConfigured(path));
    }
}
