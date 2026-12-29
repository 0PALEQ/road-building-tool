package com.cookiecraftmods.roadbuilder.client.tool;

import com.cookiecraftmods.roadbuilder.networking.PlacementResultCode;
import com.cookiecraftmods.roadbuilder.networking.RemovalResultCode;
import com.cookiecraftmods.roadbuilder.placement.BlockPlanFailureCode;
import com.cookiecraftmods.roadbuilder.test.MinecraftBootstrap;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StraightRoadToolContractTest {
    @BeforeAll
    static void bootstrapMinecraftRegistries() {
        MinecraftBootstrap.bootstrap();
    }

    @Test
    void doesNotBundleADefaultRoadPreset() {
        assertNull(StraightRoadToolContractTest.class.getClassLoader()
                .getResource("data/roadbuilder/road_presets/two_way.json"));
    }

    @Test
    void everyPlacementAndRemovalResultHasAnEnglishLabel() throws IOException {
        JsonObject language = resourceJson(
                "assets/roadbuilder/lang/en_us.json"
        );

        for (PlacementResultCode code : PlacementResultCode.values()) {
            assertTranslation(language, "result.roadbuilder.placement.", code.name());
        }
        for (BlockPlanFailureCode code : BlockPlanFailureCode.values()) {
            if (code != BlockPlanFailureCode.EXCAVATION_OBSTRUCTED) {
                assertTranslation(language, "result.roadbuilder.placement.", code.name());
            }
        }
        for (RemovalResultCode code : RemovalResultCode.values()) {
            assertTranslation(language, "result.roadbuilder.removal.", code.name());
        }
    }

    @ParameterizedTest(name = "{0} matches English keys and placeholders")
    @ValueSource(strings = {
            "pl_pl", "de_de", "es_es", "pt_br", "fr_fr", "ru_ru", "zh_cn", "uk_ua", "ja_jp"
    })
    void translationsMatchEnglishKeysAndPlaceholders(String locale) throws IOException {
        JsonObject english = resourceJson("assets/roadbuilder/lang/en_us.json");
        JsonObject localized = resourceJson("assets/roadbuilder/lang/" + locale + ".json");
        assertEquals(english.keySet(), localized.keySet());
        Pattern placeholder = Pattern.compile("%(?:[0-9]+\\$)?[a-zA-Z%]");
        for (String key : english.keySet()) {
            String original = english.get(key).getAsString();
            String translated = localized.get(key).getAsString();
            assertFalse(translated.isBlank(), key);
            assertEquals(
                    placeholder.matcher(original).results().map(MatchResult::group).toList(),
                    placeholder.matcher(translated).results().map(MatchResult::group).toList(),
                    key
            );
        }
    }

    @Test
    void controllerSourceHasNoRoadPlannersOrCrossingAnalyzer()
            throws IOException {
        String source = sourceFile(
                "client/java/com/cookiecraftmods/roadbuilder/client/tool/StraightRoadToolController.java"
        );
        assertTrue(
                source.contains("rawPreview"),
                "controller must build a raw preview"
        );
        assertFalse(
                source.contains("StraightRoadPlanner"),
                "controller must not reference StraightRoadPlanner"
        );
        assertFalse(
                source.contains("RoadPathPlanner"),
                "controller must not reference RoadPathPlanner"
        );
        assertFalse(
                source.contains("RoadPathCrossingAnalyzer"),
                "controller must not reference RoadPathCrossingAnalyzer"
        );
        assertFalse(
                source.contains("previewPlan"),
                "controller must not reference previewPlan"
        );
        assertFalse(
                source.contains("predictedJunctions"),
                "controller must not reference predictedJunctions"
        );
        assertFalse(
                source.contains("MAX_PREVIEW_BLOCKS"),
                "controller must not reference MAX_PREVIEW_BLOCKS"
        );
        assertFalse(
                source.contains("submittedPreviewBlockCount"),
                "controller must not reference submittedPreviewBlockCount"
        );
    }

    @Test
    void rendererSourceConsumesRawPreviewInsteadOfPlannedBlocks()
            throws IOException {
        String source = sourceFile(
                "client/java/com/cookiecraftmods/roadbuilder/client/render/StraightRoadPreviewRenderer.java"
        );
        assertTrue(
                source.contains("rawPreview"),
                "renderer must consume the raw preview"
        );
        assertFalse(
                source.contains("previewPlan"),
                "renderer must not consume a planned preview"
        );
        assertFalse(
                source.contains("PlannedBlock"),
                "renderer must not consume PlannedBlock"
        );
        assertFalse(
                source.contains("predictedJunctions"),
                "renderer must not render predicted junctions"
        );
    }

    private static String sourceFile(String relativePath) throws IOException {
        Path root = Path.of(System.getProperty("roadbuilder.sharedSources", "shared/src"));
        Path path = root.resolve(relativePath);
        if (!Files.isRegularFile(path)) {
            throw new IOException(
                    "Shared source file not found: " + path
            );
        }
        return Files.readString(path, StandardCharsets.UTF_8);
    }

    private static void assertTranslation(
            JsonObject language,
            String prefix,
            String enumName
    ) {
        String key = prefix + enumName.toLowerCase(Locale.ROOT);
        assertTrue(language.has(key), () -> "Missing translation " + key);
        assertFalse(language.get(key).getAsString().isBlank(), () -> "Blank translation " + key);
    }

    private static JsonObject resourceJson(String path) throws IOException {
        try (InputStream input = StraightRoadToolContractTest.class
                .getClassLoader()
                .getResourceAsStream(path)) {
            if (input == null) {
                throw new IOException("Resource was not found on the test classpath: " + path);
            }
            return JsonParser.parseReader(
                    new InputStreamReader(input, StandardCharsets.UTF_8)
            ).getAsJsonObject();
        }
    }
}
