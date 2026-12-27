package com.cookiecraftmods.roadbuilder.preset;

import com.cookiecraftmods.roadbuilder.compat.MinecraftIds;
import com.cookiecraftmods.roadbuilder.network.RoadPresetSnapshot;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class RoadMaterialPaletteTest {
    @Test
    void forcedMaterialsReplaceComponentUnderlayAndJunctionOverridesWithoutChangingLayout() {
        var old = MinecraftIds.id("minecraft", "bricks");
        var style = new RoadIntersectionStyle(old, Optional.of(old), Optional.of(old), Optional.of(old),
                false, IntersectionControl.STOP, Optional.of(true), Optional.of(true));
        var original = new RoadPreset(RoadPreset.CURRENT_SCHEMA_VERSION, 7, 10, old,
                List.of(new LaneComponent(LaneType.VEHICLE, 3, -3.5, LaneTravelDirection.FORWARD)),
                List.of(new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 3, old),
                        new RoadSurfaceBand(RoadSurfaceRole.MARKING, 1, old,
                                RoadMarkingPattern.DASHED, List.of(old), List.of(old)),
                        new RoadSurfaceBand(RoadSurfaceRole.SIDEWALK, 1, old),
                        new RoadSurfaceBand(RoadSurfaceRole.GRASS_MEDIAN, 3, old,
                                RoadMarkingPattern.CONTINUOUS, List.of(old), List.of(), MedianTrees.OAK),
                        new RoadSurfaceBand(RoadSurfaceRole.CONCRETE_MEDIAN, 1, old),
                        new RoadSurfaceBand(RoadSurfaceRole.RAILING, 1, old)),
                RoadPresetDisplay.DEFAULT, RoadClassification.DEFAULT, style, RoadMaterialPalette.DEFAULTS);
        var materials = RoadMaterialPalette.DEFAULTS.withBlockSet(RoadSurfaceRole.PAVEMENT,
                List.of(MinecraftIds.id("minecraft", "stone"), MinecraftIds.id("minecraft", "andesite")))
                .withBlock(RoadSurfaceRole.MARKING, MinecraftIds.id("minecraft", "yellow_concrete"));

        var forced = original.withForcedMaterials(materials);
        var snapshot = RoadPresetSnapshot.from(forced);
        assertEquals(7, forced.revision());
        assertEquals(original.lanes(), snapshot.lanes());
        assertEquals(original.classification(), snapshot.classification());
        assertEquals(original.display(), forced.display());
        assertEquals(materials.pavementBlocks(), snapshot.pavementBlocks());
        assertEquals(materials.pavementBlocks(), snapshot.surfaceColumns().get(3).underlayBlocks());
        for (int i = 0; i < original.surfaceBands().size(); i++) {
            var before = original.surfaceBands().get(i);
            var after = snapshot.surfaceBands().get(i);
            assertEquals(old, before.block());
            assertEquals(before.role(), after.role());
            assertEquals(before.width(), after.width());
            assertEquals(before.pattern(), after.pattern());
            assertEquals(before.medianTrees(), after.medianTrees());
            assertEquals(materials.blockSetFor(before.role()), after.blockSet());
        }
        var junction = snapshot.intersectionStyle();
        assertEquals(materials.pavementBlock(), junction.pavementBlock());
        assertFalse(junction.usesPavementOverride(snapshot.surfaceBlock()));
        assertEquals(Optional.of(materials.markingBlock()), junction.markingBlock());
        assertTrue(junction.crosswalkMaterialOverride().isEmpty());
        assertEquals(Optional.of(materials.markingBlock()), junction.stopLineBlock());
        assertFalse(junction.defaultCrosswalks());
        assertEquals(IntersectionControl.STOP, junction.defaultControl());
        assertEquals(style, original.intersectionStyle());
    }
}
