package com.cookiecraftmods.roadbuilder.persistence;

import com.cookiecraftmods.roadbuilder.placement.PlannedBlock;
import com.cookiecraftmods.roadbuilder.preset.MedianTrees;
import net.minecraft.core.BlockPos;

import java.util.List;
import java.util.stream.IntStream;

public final class RoadTreeSchematics {
    private RoadTreeSchematics() {
    }

    public static List<List<PlannedBlock>> variants(MedianTrees species) {
        return switch (species) {
            case BIRCH -> Templates.BIRCH;
            case OAK -> Templates.OAK;
            default -> throw new IllegalArgumentException("expected a tree species");
        };
    }

    private static List<List<PlannedBlock>> loadVariants(String species) {
        return IntStream.rangeClosed(1, 4)
                .mapToObj(variant -> RoadSchematic.load(species + variant + ".schem"))
                .flatMap(java.util.Optional::stream)
                .map(schematic -> schematic.anchoredAt(
                        new BlockPos(schematic.width() / 2, 0, schematic.length() / 2)))
                .toList();
    }

    private static final class Templates {
        private static final List<List<PlannedBlock>> BIRCH = loadVariants("birch");
        private static final List<List<PlannedBlock>> OAK = loadVariants("oak");
    }
}
