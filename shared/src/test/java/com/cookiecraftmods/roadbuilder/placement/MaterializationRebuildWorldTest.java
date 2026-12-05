package com.cookiecraftmods.roadbuilder.placement;

import com.cookiecraftmods.roadbuilder.persistence.RoadTreeSchematics;
import com.cookiecraftmods.roadbuilder.preset.MedianTrees;
import com.cookiecraftmods.roadbuilder.test.MinecraftBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class MaterializationRebuildWorldTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        MinecraftBootstrap.bootstrap();
    }

    @Test
    void restoresTerrainWithoutChangingTheWorldOrLedger() {
        var pos = new BlockPos(1, 64, 2);
        var road = PlacementOperationId.create();
        var ground = Blocks.STONE.defaultBlockState();
        var surface = Blocks.GRAY_CONCRETE.defaultBlockState();
        var ledger = PlacementOwnershipLedger.restore(Level.OVERWORLD, Map.of(pos,
                PositionChangeStack.of(new BlockChangeLayer(road, ground, surface))), () -> {});
        var world = world(surface);
        var view = new MaterializationRebuildWorld(world, ledger, List.of(road));
        assertEquals(ground, view.blockState(pos));
        assertFalse(view.isMaterializedRoadPosition(pos));
        assertEquals(surface, world.blockState(pos));
        assertTrue(ledger.operation(road).isPresent());
        assertThrows(UnsupportedOperationException.class, () -> view.setBlockState(pos, ground));
    }

    @Test
    void retainsOtherRoadLayersAndPlayerEdits() {
        var pos = new BlockPos(1, 64, 2);
        var road = PlacementOperationId.create();
        var neighbor = PlacementOperationId.create();
        var ground = Blocks.STONE.defaultBlockState();
        var surface = Blocks.GRAY_CONCRETE.defaultBlockState();
        var neighborSurface = Blocks.WHITE_CONCRETE.defaultBlockState();
        var ledger = PlacementOwnershipLedger.restore(Level.OVERWORLD, Map.of(pos,
                PositionChangeStack.of(new BlockChangeLayer(road, ground, surface))
                        .push(new BlockChangeLayer(neighbor, surface, neighborSurface))), () -> {});
        var view = new MaterializationRebuildWorld(world(neighborSurface), ledger, List.of(road));
        assertEquals(neighborSurface, view.blockState(pos));
        assertTrue(view.isMaterializedRoadPosition(pos));
        var both = new MaterializationRebuildWorld(world(neighborSurface), ledger, List.of(road, neighbor));
        assertEquals(ground, both.blockState(pos));
        assertFalse(both.isMaterializedRoadPosition(pos));
        var edited = new MaterializationRebuildWorld(world(Blocks.GOLD_BLOCK.defaultBlockState()),
                ledger, List.of(road, neighbor));
        assertEquals(Blocks.GOLD_BLOCK.defaultBlockState(), edited.blockState(pos));
    }

    @Test
    void nestedRebuildsRestoreTerrainWithoutProtectingItAsAnOlderRoadLayer() {
        var position = new BlockPos(887, 84, 1305);
        var oldRoad = PlacementOperationId.create();
        var clearing = PlacementOperationId.create();
        var air = Blocks.AIR.defaultBlockState();
        var slab = Blocks.SMOOTH_STONE_SLAB.defaultBlockState();
        var foliage = Blocks.SPRUCE_LEAVES.defaultBlockState();
        var ledger = PlacementOwnershipLedger.restore(Level.OVERWORLD, Map.of(position,
                PositionChangeStack.of(new BlockChangeLayer(oldRoad, air, slab))
                        .push(new BlockChangeLayer(clearing, foliage, air))), () -> {});
        var base = new MaterializationRebuildWorld(world(air), ledger, List.of(clearing));
        var nested = new MaterializationRebuildWorld(base, ledger, List.of(oldRoad));

        assertEquals(foliage, base.blockState(position));
        assertFalse(base.isMaterializedRoadPosition(position));
        assertEquals(foliage, nested.blockState(position));
        assertFalse(nested.isMaterializedRoadPosition(position));
        assertEquals(2, ledger.stack(position).orElseThrow().layers().size());
    }

    @Test
    void excavationHistoryDoesNotProtectTerrainAsARoad() {
        var pos = new BlockPos(9099, 86, 9229);
        var operation = PlacementOperationId.create();
        var grass = Blocks.GRASS_BLOCK.defaultBlockState();
        var ledger = PlacementOwnershipLedger.restore(Level.OVERWORLD, Map.of(pos,
                PositionChangeStack.of(new BlockChangeLayer(operation, grass,
                        Blocks.AIR.defaultBlockState()))), () -> {});
        var terrain = new PlacementBlockWorld() {
            public ResourceKey<Level> dimension() { return Level.OVERWORLD; }
            public int maximumBuildHeight() { return 100; }
            public BlockState blockState(BlockPos p) {
                return p.equals(pos) ? grass : Blocks.AIR.defaultBlockState();
            }
            public boolean hasBlockEntity(BlockPos p) { return false; }
            public boolean setBlockState(BlockPos p, BlockState state) { throw new AssertionError(); }
        };
        var view = new MaterializationRebuildWorld(terrain, ledger, List.of());
        var floor = pos.below(2);
        var surface = BlockPlacementPlan.create(Level.OVERWORLD, List.of(
                new PlannedBlock(floor, Blocks.GRAY_CONCRETE.defaultBlockState())));
        assertFalse(ledger.isMaterializedRoadPosition(pos));
        assertFalse(view.isMaterializedRoadPosition(pos));
        assertInstanceOf(BlockPlanResult.Success.class, new SunkenRoadPlanner().excavate(
                surface, java.util.Set.of(floor), view, view::isMaterializedRoadPosition, 1000));
        assertTrue(ledger.stack(pos).isPresent(), "Undo history must remain intact");
    }

    @Test
    void excavationUsesVisibleSoilWhenRoadHistoryStillRecordsPavement() {
        var soilPosition = new BlockPos(8802, 58, 9215);
        var floor = soilPosition.below();
        var dirt = Blocks.DIRT.defaultBlockState();
        var pavement = Blocks.GRAY_CONCRETE.defaultBlockState();
        var operation = PlacementOperationId.create();
        var ledger = PlacementOwnershipLedger.restore(Level.OVERWORLD, Map.of(soilPosition,
                PositionChangeStack.of(new BlockChangeLayer(operation, dirt, pavement))), () -> {});
        var terrain = new PlacementBlockWorld() {
            public ResourceKey<Level> dimension() { return Level.OVERWORLD; }
            public int highestBlockY(int x, int z) {
                return x == soilPosition.getX() && z == soilPosition.getZ() ? soilPosition.getY() : -65;
            }
            public BlockState blockState(BlockPos pos) {
                return pos.equals(soilPosition) ? dirt : Blocks.AIR.defaultBlockState();
            }
            public boolean hasBlockEntity(BlockPos pos) { return false; }
            public boolean setBlockState(BlockPos pos, BlockState state) { throw new AssertionError(); }
        };
        var rebuilding = new MaterializationRebuildWorld(terrain, ledger, List.of());
        var surface = BlockPlacementPlan.create(Level.OVERWORLD, List.of(new PlannedBlock(floor, pavement)));

        assertTrue(ledger.isMaterializedRoadPosition(soilPosition));
        assertFalse(ledger.isMaterializedRoadPosition(soilPosition, terrain));
        assertFalse(rebuilding.isMaterializedRoadPosition(soilPosition));
        var result = assertInstanceOf(BlockPlanResult.Success.class, new SunkenRoadPlanner().excavate(
                surface, java.util.Set.of(floor), rebuilding, rebuilding::isMaterializedRoadPosition, 1000));
        assertTrue(result.plan().blocks().contains(new PlannedBlock(soilPosition, Blocks.AIR.defaultBlockState())));
        assertEquals(pavement, ledger.expectedVisibleState(soilPosition).orElseThrow());
    }

    @Test
    void protectsTheTopRemainingSolidLayerOnly() {
        var pos = new BlockPos(1, 64, 2);
        var road = PlacementOperationId.create();
        var clearing = PlacementOperationId.create();
        var surface = Blocks.GRAY_CONCRETE.defaultBlockState();
        var ledger = PlacementOwnershipLedger.restore(Level.OVERWORLD, Map.of(pos,
                PositionChangeStack.of(new BlockChangeLayer(road, Blocks.STONE.defaultBlockState(), surface))
                        .push(new BlockChangeLayer(clearing, surface, Blocks.AIR.defaultBlockState()))), () -> {});
        assertFalse(ledger.isMaterializedRoadPosition(pos));
        assertFalse(new MaterializationRebuildWorld(world(Blocks.AIR.defaultBlockState()), ledger,
                List.of(road)).isMaterializedRoadPosition(pos));
        assertTrue(new MaterializationRebuildWorld(world(Blocks.AIR.defaultBlockState()), ledger,
                List.of(clearing)).isMaterializedRoadPosition(pos));
    }

    @Test
    void rebuildingExcavatesRoadDecorationsPreviouslyPartlyCoveredByOtherRoads() {
        var lamp = StreetLampPlanner.lampTemplates().get(0);
        var tree = RoadTreeSchematics.variants(MedianTrees.OAK).get(3);
        assertExcavatesPartlyCoveredDecoration(lamp, Blocks.LIGHT.defaultBlockState());
        assertExcavatesPartlyCoveredDecoration(tree, Blocks.OAK_LEAVES.defaultBlockState());
    }

    private static void assertExcavatesPartlyCoveredDecoration(List<PlannedBlock> template, BlockState obstructionState) {
        var base = new BlockPos(10, 64, 20);
        var footprint = template.stream()
                .map(block -> new PlannedBlock(base.offset(block.position()), block.targetState())).toList();
        var obstruction = footprint.stream()
                .filter(block -> block.targetState().is(obstructionState.getBlock()))
                .max(java.util.Comparator.comparingInt(block -> block.position().distManhattan(base)))
                .orElseThrow();
        var edited = footprint.stream().map(PlannedBlock::position)
                .filter(pos -> !pos.equals(base) && !pos.equals(obstruction.position())).findFirst().orElseThrow();
        var decorated = PlacementOperationId.create();
        var earlierRoad = PlacementOperationId.create();
        var junction = PlacementOperationId.create();
        var air = Blocks.AIR.defaultBlockState();
        var pavement = Blocks.GRAY_CONCRETE.defaultBlockState();
        Map<BlockPos, PositionChangeStack> stacks = new HashMap<>();
        Map<BlockPos, BlockState> visible = new HashMap<>();
        for (PlannedBlock block : footprint) {
            stacks.put(block.position(), PositionChangeStack.of(new BlockChangeLayer(decorated, air, block.targetState())));
            visible.put(block.position(), block.targetState());
        }
        stacks.compute(base, (pos, stack) -> stack.push(
                new BlockChangeLayer(earlierRoad, visible.get(pos), pavement)));
        visible.put(base, pavement);
        var obstaclePosition = obstruction.position();
        stacks.compute(obstaclePosition, (pos, stack) -> stack.push(
                new BlockChangeLayer(junction, obstruction.targetState(), air)));
        visible.put(obstaclePosition, air);
        visible.put(edited, Blocks.GOLD_BLOCK.defaultBlockState());

        var ledger = PlacementOwnershipLedger.restore(Level.OVERWORLD, stacks, () -> {});
        var world = new PlacementBlockWorld() {
            public ResourceKey<Level> dimension() { return Level.OVERWORLD; }
            public int highestBlockY(int x, int z) { return base.getY() + 20; }
            public BlockState blockState(BlockPos pos) { return visible.getOrDefault(pos, air); }
            public boolean hasBlockEntity(BlockPos pos) { return false; }
            public boolean setBlockState(BlockPos pos, BlockState state) { throw new AssertionError(); }
        };
        var rebuilding = MaterializationRebuildWorld.forRoadConstruction(world, ledger, List.of(junction));
        assertTrue(rebuilding.isMaterializedRoadPosition(base), "the newer road over the base stays protected");
        assertEquals(obstruction.targetState(), rebuilding.blockState(obstaclePosition));

        var floor = new BlockPos(obstaclePosition.getX(), base.getY() - 1, obstaclePosition.getZ());
        var surface = BlockPlacementPlan.create(Level.OVERWORLD, List.of(new PlannedBlock(floor, pavement)));
        var excavation = assertInstanceOf(BlockPlanResult.Success.class, new SunkenRoadPlanner().excavate(
                surface, Set.of(floor), rebuilding, rebuilding::isMaterializedRoadPosition, 1000));
        assertTrue(excavation.plan().blocks().contains(new PlannedBlock(obstaclePosition, air)));
        var removal = new HashSet<BlockPos>();
        rebuilding.collectRoadDecorationRemoval(obstaclePosition, removal);
        assertTrue(removal.contains(obstaclePosition));
        assertTrue(removal.size() > 1);
        assertFalse(removal.contains(base));
        assertFalse(removal.contains(edited));
    }

    private static PlacementBlockWorld world(BlockState state) {
        return new PlacementBlockWorld() {
            public ResourceKey<Level> dimension() { return Level.OVERWORLD; }
            public BlockState blockState(BlockPos pos) { return state; }
            public boolean hasBlockEntity(BlockPos pos) { return false; }
            public boolean setBlockState(BlockPos pos, BlockState target) {
                throw new AssertionError("Planning must never write to the live world");
            }
        };
    }
}
