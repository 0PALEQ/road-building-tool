package com.cookiecraftmods.roadbuilder.client.ui;

import com.cookiecraftmods.roadbuilder.compat.MinecraftIds;

import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RoadPresetBlockSearchTest {
    private static final BlockOption POLISHED_STONE =
            new BlockOption("Polished Road Stone", MinecraftIds.id("examplemod", "polished_road_stone"));

    @Test
    void emptyQueryKeepsTheOriginalOrder() {
        var options = List.of(option("Cobblestone", "cobblestone"), option("Stone", "stone"));
        assertEquals(options, rank("  ", options));
    }

    @Test
    void matchesLocalizedNameRegistryIdAndUnderscoreSeparatedPath() {
        var translated = List.of(new BlockOption("Kamień drogowy", POLISHED_STONE.id()));
        assertEquals(translated, rank("kamień", translated));
        assertEquals(translated, rank("examplemod:polished", translated));
        assertEquals(translated, rank("road stone", translated));
        assertEquals(translated, rank("polished_road_stone", translated));
    }

    @Test
    void everySearchTokenMustMatch() {
        assertEquals(List.of(POLISHED_STONE), rank("examplemod stone", List.of(POLISHED_STONE)));
        assertEquals(List.of(), rank("examplemod concrete", List.of(POLISHED_STONE)));
    }

    @Test
    void exactNamesAndWholeWordsRankAheadOfPartialMatches() {
        var cobblestone = option("Cobblestone", "cobblestone");
        var smooth = option("Smooth Stone", "smooth_stone");
        var stone = option("Stone", "stone");
        var button = option("Stone Button", "stone_button");
        var cutter = option("Stonecutter", "stonecutter");
        assertEquals(List.of(stone, button, smooth, cutter, cobblestone),
                rank(" sToNe ", List.of(cobblestone, smooth, stone, button, cutter)));
    }

    @Test
    void exactRegistryIdsAndPhrasesRankAheadOfAlternatives() {
        var gray = option("Szary beton", "gray_concrete");
        var grayPowder = option("Szary cement", "gray_concrete_powder");
        var lightGray = option("Jasnoszary beton", "light_gray_concrete");
        var separated = option("Szara cegła betonowa", "gray_brick_concrete");
        var options = List.of(separated, lightGray, grayPowder, gray);

        assertEquals(List.of(gray, grayPowder), rank("minecraft:gray_concrete", options));
        assertEquals(List.of(gray, grayPowder, lightGray, separated), rank("gray   concrete", options));
    }

    @Test
    void searchingSelectsTheBestMatchEvenWhenTheCurrentBlockStillMatches() {
        List<ResourceLocation> options = List.of(
                MinecraftIds.id("minecraft", "stone"),
                MinecraftIds.id("minecraft", "smooth_stone")
        );
        assertEquals(0, RoadPresetBlockSearch.preferredIndex(options, options.get(1), true, true));
        assertEquals(1, RoadPresetBlockSearch.preferredIndex(options, options.get(1), true, false));
    }

    @Test
    void unavailableCurrentBlockIsNeverImplicitlyReplaced() {
        List<ResourceLocation> options = List.of(
                MinecraftIds.id("minecraft", "stone"),
                MinecraftIds.id("minecraft", "gray_concrete")
        );

        assertEquals(-1, RoadPresetBlockSearch.preferredIndex(
                options,
                MinecraftIds.id("removed_mod", "road_surface"),
                false,
                true
        ));
        assertEquals(1, RoadPresetBlockSearch.preferredIndex(
                options,
                options.get(1),
                true,
                false
        ));
        assertEquals(0, RoadPresetBlockSearch.preferredIndex(
                options,
                MinecraftIds.id("minecraft", "white_concrete"),
                true,
                false
        ));
    }

    private static BlockOption option(String displayName, String path) {
        return new BlockOption(displayName, MinecraftIds.id("minecraft", path));
    }

    private static List<BlockOption> rank(String query, List<BlockOption> options) {
        return RoadPresetBlockSearch.rank(options, query, BlockOption::displayName, BlockOption::id);
    }

    private record BlockOption(String displayName, ResourceLocation id) {
    }
}
