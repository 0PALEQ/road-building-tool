package com.cookiecraftmods.roadbuilder.placement;

import com.cookiecraftmods.roadbuilder.compat.MinecraftIds;

import com.cookiecraftmods.roadbuilder.geometry.ReferenceGeometry;
import com.cookiecraftmods.roadbuilder.geometry.RoadPoint;
import com.cookiecraftmods.roadbuilder.geometry.StraightGeometry;
import com.cookiecraftmods.roadbuilder.network.RoadDecorationSpacing;
import com.cookiecraftmods.roadbuilder.network.RoadGraphSnapshot;
import com.cookiecraftmods.roadbuilder.network.RoadId;
import com.cookiecraftmods.roadbuilder.network.RoadLaneId;
import com.cookiecraftmods.roadbuilder.network.RoadNodeId;
import com.cookiecraftmods.roadbuilder.network.RoadPresetSnapshot;
import com.cookiecraftmods.roadbuilder.network.RoadSegment;
import com.cookiecraftmods.roadbuilder.network.RoadSegmentId;
import com.cookiecraftmods.roadbuilder.network.RoadStructureSettings;
import com.cookiecraftmods.roadbuilder.preset.LaneComponent;
import com.cookiecraftmods.roadbuilder.preset.LaneTravelDirection;
import com.cookiecraftmods.roadbuilder.persistence.RoadTreeSchematics;
import com.cookiecraftmods.roadbuilder.preset.LaneType;
import com.cookiecraftmods.roadbuilder.preset.MedianTrees;
import com.cookiecraftmods.roadbuilder.preset.RoadMarkingPattern;
import com.cookiecraftmods.roadbuilder.preset.RoadMaterialNoise;
import com.cookiecraftmods.roadbuilder.preset.RoadSurfaceBand;
import com.cookiecraftmods.roadbuilder.preset.RoadSurfaceRole;
import com.cookiecraftmods.roadbuilder.preset.TrafficHandedness;
import com.cookiecraftmods.roadbuilder.test.MinecraftBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.block.CrossCollisionBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoadStructurePlannerTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        MinecraftBootstrap.bootstrap();
    }

    @Test
    void automaticPlanKeepsAnExistingNodeAtANearbyTypeChange() {
        MapWorld world = new MapWorld(66);
        for (int x = 21; x < 42; x++) {
            for (int z = 0; z < 3; z++) {
                for (int y = 64; y <= 66; y++) {
                    world.states.put(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState());
                }
            }
        }
        for (int x = 8; x <= 9; x++) {
            for (int z = 0; z < 3; z++) {
                for (int y = 61; y <= 66; y++) {
                    world.states.put(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState());
                }
            }
        }
        var start = new RoadPoint(0.5, 70, 1.5);
        var boundary = new RoadPoint(19.5, 70, 1.5);
        var end = new RoadPoint(40.5, 70, 1.5);
        var plans = new RoadConstructionTypePlanner().planConnected(List.of(
                new StraightGeometry(start, boundary), new StraightGeometry(boundary, end)),
                3, RoadStructureSettings.AUTOMATIC, world, position -> false);
        assertTrue(plans.get(0).cuts().isEmpty() && plans.get(1).cuts().isEmpty());
        assertTrue(plans.get(0).types().equals(List.of(RoadStructureSettings.Type.BASIC)));
        assertTrue(plans.get(1).types().equals(List.of(RoadStructureSettings.Type.SOLID_BASE)));
    }

    @Test
    void automaticPlanRecognizesASustainedTunnelAndKeepsTheApproachesOpen() {
        MapWorld world = new MapWorld(63);
        int roadY = 64;
        for (int x = 21; x <= 37; x++) {
            for (int z = 0; z < 3; z++) {
                for (int y = roadY; y <= roadY + RoadTunnelPlanner.FREE_HEIGHT; y++) {
                    world.states.put(new BlockPos(x, y, z), Blocks.STONE.defaultBlockState());
                }
            }
        }
        var geometry = new StraightGeometry(new RoadPoint(0.5, roadY, 1.5), new RoadPoint(60.5, roadY, 1.5));
        var planner = new RoadConstructionTypePlanner();
        var automatic = planner.plan(geometry, 3, RoadStructureSettings.AUTOMATIC, world, position -> false);
        assertTrue(automatic.types().equals(List.of(RoadStructureSettings.Type.BASIC,
                RoadStructureSettings.Type.TUNNEL, RoadStructureSettings.Type.BASIC)));
        assertTrue(automatic.cuts().size() == 2);
        var higherMinimum = new RoadConstructionTypePlanner(20)
                .plan(geometry, 3, RoadStructureSettings.AUTOMATIC, world, position -> false);
        assertTrue(higherMinimum.cuts().isEmpty());
        var open = planner.plan(geometry, 3, RoadStructureSettings.AUTOMATIC.withSunkenRoad(true),
                world, position -> false);
        assertTrue(open.cuts().isEmpty() && open.types().equals(List.of(RoadStructureSettings.Type.BASIC)));

        world.states.keySet().removeIf(position -> position.getX() > 32);
        assertTrue(planner.plan(geometry, 3, RoadStructureSettings.AUTOMATIC, world, position -> false)
                .cuts().isEmpty());
        assertTrue(new RoadConstructionTypePlanner(10)
                .plan(geometry, 3, RoadStructureSettings.AUTOMATIC, world, position -> false)
                .types().equals(automatic.types()));
    }

    @Test
    void explicitViaductSolidBaseAndBasicQuayUseDistinctStructuresOnTheSameTerrain() {
        int roadY = 12;
        var geometry = new StraightGeometry(new RoadPoint(0.5, roadY, 1.5),
                new RoadPoint(20.5, roadY, 1.5));
        var bands = List.of(new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 3,
                MinecraftIds.id("minecraft", "bricks")));
        var surface = surface(roadY, 3, 21);
        var world = new MapWorld(5);
        var planner = new RoadStructurePlanner();
        var viaduct = new RoadStructureSettings(RoadStructureSettings.Type.VIADUCT, false,
                RoadStructureSettings.QuaySide.NONE);
        var solidBase = new RoadStructureSettings(RoadStructureSettings.Type.SOLID_BASE, false,
                RoadStructureSettings.QuaySide.NONE);
        var quay = new RoadStructureSettings(RoadStructureSettings.Type.BASIC, false,
                RoadStructureSettings.QuaySide.LEFT);

        var deckPlan = success(planner.addStructures(surface, world,
                List.of(new RoadStructurePlanner.StructureSpan(geometry, 3, bands, viaduct, null)),
                pos -> false, 20_000));
        assertBlock(deckPlan, new BlockPos(10, roadY - 1, 1), Blocks.COBBLESTONE);
        assertBlock(deckPlan, new BlockPos(10, roadY - 2, 1), Blocks.SMOOTH_STONE);
        assertTrue(deckPlan.blocks().stream().anyMatch(block -> block.targetState().is(Blocks.STONE_BRICKS)));
        assertBlock(deckPlan, new BlockPos(10, roadY + 1, -1), Blocks.IRON_BARS);

        var solidPlan = success(planner.addStructures(surface, world,
                List.of(new RoadStructurePlanner.StructureSpan(geometry, 3, bands, solidBase, null)),
                pos -> false, 20_000));
        for (int z = 0; z < 3; z++) {
            assertBlock(solidPlan, new BlockPos(10, 6, z), Blocks.BRICKS);
        }
        assertBlock(solidPlan, new BlockPos(10, roadY + 1, -1), Blocks.IRON_BARS);

        var quayPlan = success(planner.addStructures(surface, world,
                List.of(new RoadStructurePlanner.StructureSpan(geometry, 3, bands, quay, null)),
                pos -> false, 20_000));
        assertBlock(quayPlan, new BlockPos(10, 6, 0), Blocks.POLISHED_ANDESITE);
        assertBlock(quayPlan, new BlockPos(10, 6, 2), Blocks.DIRT);
        assertBlock(quayPlan, new BlockPos(10, roadY + 1, -1), Blocks.IRON_BARS);
        assertFalse(quayPlan.positions().contains(new BlockPos(10, roadY + 1, 3)));

        for (int x = 0; x < 21; x++) {
            for (int z = 0; z < 3; z++) {
                world.states.put(new BlockPos(x, roadY - 1, z), Blocks.STONE.defaultBlockState());
            }
        }
        var atGradeQuay = success(planner.addStructures(surface, world,
                List.of(new RoadStructurePlanner.StructureSpan(geometry, 3, bands, quay, null)),
                pos -> false, 20_000));
        assertBlock(atGradeQuay, new BlockPos(10, 6, -1), Blocks.POLISHED_ANDESITE);
        assertFalse(atGradeQuay.positions().contains(new BlockPos(10, 6, 3)));
    }

    @Test
    void automaticAndLegacyFillStayLocalAtTheEdgeOfARaisedShelf() {
        var geometry = new StraightGeometry(new RoadPoint(0.5, 70, 1.5), new RoadPoint(20.5, 70, 1.5));
        var world = new MapWorld(0);
        for (int x = -5; x <= 25; x++) {
            for (int z = -4; z <= 6; z++) {
                int groundY = x >= 9 && x <= 11 ? 60 : 66;
                world.states.put(new BlockPos(x, groundY, z), Blocks.STONE.defaultBlockState());
            }
        }
        var planner = new RoadStructurePlanner();
        var surface = surface(70, 3, 21);
        for (var settings : List.of(RoadStructureSettings.AUTOMATIC.resolve(RoadStructureSettings.Type.BASIC),
                RoadStructureSettings.LEGACY)) {
            var span = new RoadStructurePlanner.StructureSpan(geometry, 3, List.of(), settings, null);
            var plan = success(planner.addStructures(surface, world, List.of(span), pos -> false, 5_000));
            assertBlock(plan, new BlockPos(5, 67, -3), Blocks.GRASS_BLOCK);
            assertTrue(plan.positions().stream().noneMatch(pos -> pos.getY() <= 60));
        }
    }

    @Test
    void forcedBasicFollowsFallingGroundBeyondTheOriginalDrop() {
        var geometry = new StraightGeometry(new RoadPoint(0.5, 74, 1.5), new RoadPoint(20.5, 74, 1.5));
        var span = new RoadStructurePlanner.StructureSpan(geometry, 3, List.of(),
                RoadStructureSettings.BASIC.withSunkenRoad(true), null);
        var world = new MapWorld(60);
        for (int x = 0; x <= 20; x++) {
            for (int z = -4; z <= 2; z++) {
                world.states.put(new BlockPos(x, 64, z), Blocks.STONE.defaultBlockState());
            }
        }
        var planner = new RoadStructurePlanner();
        var surface = surface(74, 3, 21);
        var plan = success(planner.addStructures(surface, world, List.of(span), pos -> false, 20_000));
        assertBlock(plan, new BlockPos(10, 65, 1), Blocks.DIRT);
        for (int distance = 1; distance <= 13; distance++) {
            assertBlock(plan, new BlockPos(10, 74 - distance, -distance), Blocks.GRASS_BLOCK);
            assertBlock(plan, new BlockPos(10, 74 - distance, 2 + distance), Blocks.GRASS_BLOCK);
        }
        assertBlock(plan, new BlockPos(10, 61, -5), Blocks.DIRT);
        assertFalse(plan.positions().contains(new BlockPos(10, 60, -14)));
        assertEquals(new BlockPlanResult.Failure(BlockPlanFailureCode.BLOCK_LIMIT_EXCEEDED),
                planner.addStructures(surface, world, List.of(span), pos -> false, 1_000));
    }

    @Test
    void forcedFillFindsTheBottomBeyondTheBridgeScanAndProtectsOccupiedColumns() {
        var geometry = new StraightGeometry(new RoadPoint(0.5, 150, 0.5), new RoadPoint(6.5, 150, 0.5));
        var span = new RoadStructurePlanner.StructureSpan(geometry, 1, List.of(),
                RoadStructureSettings.BASIC.withSunkenRoad(true), null);
        var world = new MapWorld(149);
        for (int y = 21; y < 150; y++) {
            world.states.put(new BlockPos(3, y, 0), Blocks.AIR.defaultBlockState());
            world.states.put(new BlockPos(3, y, 1), Blocks.WATER.defaultBlockState());
            world.states.put(new BlockPos(3, y, -1), Blocks.AIR.defaultBlockState());
        }
        world.blockEntities.add(new BlockPos(3, 25, -1));
        var plan = success(new RoadStructurePlanner().addStructures(surface(150, 1, 7), world,
                List.of(span), pos -> false, 1_000));
        assertBlock(plan, new BlockPos(3, 21, 0), Blocks.DIRT);
        assertBlock(plan, new BlockPos(3, 21, 1), Blocks.DIRT);
        assertBlock(plan, new BlockPos(3, 149, 1), Blocks.GRASS_BLOCK);
        assertFalse(plan.positions().contains(new BlockPos(3, 25, -1)));
    }

    @Test
    void quaySidesIndependentlyReplaceTheSlopeAndTogetherFillTheWholeWidth() {
        var geometry = new StraightGeometry(new RoadPoint(0.5, 74, 1.5), new RoadPoint(20.5, 74, 1.5));
        for (var side : RoadStructureSettings.QuaySide.values()) {
            if (side == RoadStructureSettings.QuaySide.NONE) continue;
            var settings = new RoadStructureSettings(RoadStructureSettings.Type.BASIC, true, side);
            var span = new RoadStructurePlanner.StructureSpan(geometry, 3, List.of(), settings, null);
            var plan = success(new RoadStructurePlanner().addStructures(surface(74, 3, 21),
                    new MapWorld(64), List.of(span), pos -> false, 20_000));
            for (int y = 65; y < 74; y++) {
                assertBlock(plan, new BlockPos(10, y, 0), side.left() ? Blocks.POLISHED_ANDESITE : Blocks.DIRT);
                assertBlock(plan, new BlockPos(10, y, 1),
                        side.left() && side.right() ? Blocks.POLISHED_ANDESITE : Blocks.DIRT);
                assertBlock(plan, new BlockPos(10, y, 2), side.right() ? Blocks.POLISHED_ANDESITE : Blocks.DIRT);
            }
            assertEquals(side.left(), plan.positions().contains(new BlockPos(10, 75, -1)));
            assertEquals(side.right(), plan.positions().contains(new BlockPos(10, 75, 3)));
            assertEquals(!side.left(), plan.positions().contains(new BlockPos(10, 65, -9)));
            assertEquals(!side.right(), plan.positions().contains(new BlockPos(10, 65, 11)));
        }
    }

    @Test
    void forcedBasicCutUsesASlopeWhereAutomaticBasicBuildsARetainingWall() {
        int roadY = 64;
        var geometry = new StraightGeometry(new RoadPoint(0.5, roadY, 1.5),
                new RoadPoint(20.5, roadY, 1.5));
        var world = new MapWorld(roadY - 1);
        for (int x = -1; x <= 21; x++) {
            for (int z = -4; z <= 6; z++) {
                for (int y = roadY; y <= roadY + 6; y++) {
                    world.states.put(new BlockPos(x, y, z), Blocks.STONE.defaultBlockState());
                }
            }
        }
        var planner = new RoadStructurePlanner();
        var surface = surface(roadY, 3, 21);
        var automatic = success(planner.addStructures(surface, world, List.of(
                new RoadStructurePlanner.StructureSpan(geometry, 3, List.of(), RoadStructureSettings.BASIC, null)),
                pos -> false, 20_000));
        var forced = success(planner.addStructures(surface, world, List.of(
                new RoadStructurePlanner.StructureSpan(geometry, 3, List.of(),
                        RoadStructureSettings.BASIC.withSunkenRoad(true), null)), pos -> false, 20_000));
        BlockPos side = new BlockPos(10, roadY + 4, -1);
        assertBlock(automatic, side, Blocks.POLISHED_ANDESITE);
        assertBlock(forced, side, Blocks.AIR);
    }

    @Test
    void curvedBridgeMediansSurviveSurfaceLayerMergingAsStone() {
        var gray = MinecraftIds.id("minecraft", "gray_concrete");
        var grass = MinecraftIds.id("minecraft", "grass_block");
        var lane = new com.cookiecraftmods.roadbuilder.preset.LaneComponent(
                com.cookiecraftmods.roadbuilder.preset.LaneType.VEHICLE, 3, 0,
                com.cookiecraftmods.roadbuilder.preset.LaneTravelDirection.FORWARD);
        var bands = List.of(
                new com.cookiecraftmods.roadbuilder.preset.RoadSurfaceBand(
                        com.cookiecraftmods.roadbuilder.preset.RoadSurfaceRole.PAVEMENT, 3, gray),
                new com.cookiecraftmods.roadbuilder.preset.RoadSurfaceBand(
                        com.cookiecraftmods.roadbuilder.preset.RoadSurfaceRole.GRASS_MEDIAN, 3, grass),
                new com.cookiecraftmods.roadbuilder.preset.RoadSurfaceBand(
                        com.cookiecraftmods.roadbuilder.preset.RoadSurfaceRole.PAVEMENT, 3, gray));
        var geometry = new com.cookiecraftmods.roadbuilder.geometry.QuadraticBezierGeometry(
                new RoadPoint(0.5, 12, 0.5), new RoadPoint(20.5, 12, -10.5),
                new RoadPoint(40.5, 12, 30.5));
        var segment = com.cookiecraftmods.roadbuilder.network.RoadSegment.path(
                new com.cookiecraftmods.roadbuilder.network.RoadSegmentId(java.util.UUID.randomUUID()),
                new com.cookiecraftmods.roadbuilder.network.RoadId(java.util.UUID.randomUUID()),
                new com.cookiecraftmods.roadbuilder.network.RoadNodeId(java.util.UUID.randomUUID()),
                new com.cookiecraftmods.roadbuilder.network.RoadNodeId(java.util.UUID.randomUUID()),
                geometry, gray, 1,
                new com.cookiecraftmods.roadbuilder.network.RoadPresetSnapshot(9, gray, List.of(lane), bands),
                com.cookiecraftmods.roadbuilder.preset.TrafficHandedness.RHT,
                List.of(new com.cookiecraftmods.roadbuilder.network.RoadLaneId(java.util.UUID.randomUUID())));
        var limits = new ConstructionLimits(512, 131072);
        var surface = success(new StraightRoadSegmentMaterializer().plan(Level.OVERWORLD, segment, limits));
        var grassPositions = surface.blocks().stream().filter(block -> block.targetState().is(Blocks.GRASS_BLOCK))
                .map(PlannedBlock::position).toList();
        assertFalse(grassPositions.isEmpty());
        var built = success(new RoadMaterializationPlanner().plan(Level.OVERWORLD, List.of(segment),
                new MapWorld(0), pos -> false, limits));
        for (BlockPos position : grassPositions) {
            assertBlock(built, position, Blocks.SMOOTH_STONE);
        }
    }

    @Test
    void medianTreesUseBundledVariantsAndKeepSpacingAcrossRoadFragments() {
        assertEquals(4, RoadTreeSchematics.variants(MedianTrees.BIRCH).size());
        assertEquals(4, RoadTreeSchematics.variants(MedianTrees.OAK).size());
        var limits = new ConstructionLimits(512, 131072);
        var planner = new RoadMaterializationPlanner();
        MapWorld world = new MapWorld(64);
        var road = RoadId.create();
        var start = RoadNodeId.create();
        var middle = RoadNodeId.create();
        var end = RoadNodeId.create();
        List<RoadSegment> segments = List.of(
                segmentWithMedian(road, start, middle, 0.5, 31.5, 3, MedianTrees.MIXED),
                segmentWithMedian(road, middle, end, 31.5, 63.5, 3, MedianTrees.MIXED));
        var build = planner.planRoadsForJunctions(Level.OVERWORLD, segments, world, position -> false, limits);
        var placed = success(build.withDecorations(List.of(), limits));
        assertEquals(Set.of(new BlockPos(20, 65, 2), new BlockPos(40, 65, 2), new BlockPos(60, 65, 2)),
                medianTrunks(placed));
        assertBlock(placed, new BlockPos(20, 65, 2), Blocks.BIRCH_WOOD);
        assertBlock(placed, new BlockPos(40, 65, 2), Blocks.OAK_WOOD);

        var junction = BlockPlacementPlan.create(Level.OVERWORLD,
                List.of(new PlannedBlock(new BlockPos(40, 64, 2), Blocks.GRAY_CONCRETE.defaultBlockState())));
        var withJunction = success(build.withDecorations(List.of(junction), limits));
        assertEquals(Set.of(new BlockPos(20, 65, 2), new BlockPos(60, 65, 2)), medianTrunks(withJunction));

        for (RoadSegment segment : List.of(
                segmentWithMedian(road, start, end, 0.5, 63.5, 2, MedianTrees.OAK),
                segmentWithMedian(road, start, end, 0.5, 63.5, 3, MedianTrees.OFF))) {
            assertTrue(medianTrunks(success(planner.plan(
                    Level.OVERWORLD, List.of(segment), world, position -> false, limits))).isEmpty());
        }
    }

    @Test
    void doubleLampsFollowTheCenterMedianAndAlternateWithTrees() {
        var asphalt = MinecraftIds.id("minecraft", "gray_concrete");
        var grass = MinecraftIds.id("minecraft", "grass_block");
        var pavement = new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 3, asphalt);
        var geometry = new StraightGeometry(new RoadPoint(0.5, 64, 10.5), new RoadPoint(63.5, 64, 10.5));
        for (MedianTrees trees : List.of(MedianTrees.OFF, MedianTrees.OAK)) {
            var median = new RoadSurfaceBand(RoadSurfaceRole.GRASS_MEDIAN, 3,
                    grass, RoadMarkingPattern.CONTINUOUS, List.of(grass), List.of(), trees);
            var structure = trees == MedianTrees.OFF ? RoadStructureSettings.BASIC
                    : RoadStructureSettings.BASIC.withDecorations(true, new RoadDecorationSpacing(20, 20));
            BlockPlacementPlan plan = lampRoad(List.of(pavement, median, pavement), geometry, structure, 64);
            var distances = trees == MedianTrees.OFF ? List.of(15, 30, 45, 60) : List.of(10, 30, 50);
            assertEquals(distances.stream().map(x -> new BlockPos(x, 65, 10))
                    .collect(java.util.stream.Collectors.toSet()), lampBases(plan));
            for (int x : distances) {
                assertBlock(plan, new BlockPos(x, 70, 6), Blocks.LIGHT);
                assertBlock(plan, new BlockPos(x, 70, 14), Blocks.LIGHT);
            }
            if (trees == MedianTrees.OAK) {
                assertEquals(Set.of(new BlockPos(20, 65, 10), new BlockPos(40, 65, 10), new BlockPos(60, 65, 10)),
                        medianTrunks(plan));
                assertTreeRotation(plan);
            }
        }
        var treedMedian = new RoadSurfaceBand(RoadSurfaceRole.GRASS_MEDIAN, 3,
                grass, RoadMarkingPattern.CONTINUOUS, List.of(grass), List.of(), MedianTrees.OAK);
        var noLamps = lampRoad(List.of(pavement, treedMedian, pavement), geometry,
                RoadStructureSettings.BASIC.withStreetLamps(false), 64);
        assertTrue(lampBases(noLamps).isEmpty());
        assertEquals(Set.of(new BlockPos(20, 65, 10), new BlockPos(40, 65, 10), new BlockPos(60, 65, 10)),
                medianTrunks(noLamps));

        var viaduct = new RoadStructureSettings(RoadStructureSettings.Type.VIADUCT, false,
                RoadStructureSettings.QuaySide.NONE);
        var elevated = lampRoad(List.of(pavement, treedMedian, pavement), geometry, viaduct, 50);
        assertEquals(Set.of(new BlockPos(15, 65, 10), new BlockPos(30, 65, 10),
                new BlockPos(45, 65, 10), new BlockPos(60, 65, 10)), lampBases(elevated));
        assertTrue(medianTrunks(elevated).isEmpty());
    }

    @Test
    void nonBasicRoadsSkipTreesEvenWhenTheMedianMatchesTheDeckMaterial() {
        var grass = MinecraftIds.id("minecraft", "grass_block");
        var stone = MinecraftIds.id("minecraft", "smooth_stone");
        var pavement = new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 3, MinecraftIds.id("minecraft", "gray_concrete"));
        var median = new RoadSurfaceBand(RoadSurfaceRole.GRASS_MEDIAN, 3,
                grass, RoadMarkingPattern.CONTINUOUS, List.of(grass, stone), List.of(), MedianTrees.MIXED);
        var geometry = new StraightGeometry(new RoadPoint(0.5, 64, 10.5), new RoadPoint(63.5, 64, 10.5));
        for (var type : List.of(RoadStructureSettings.Type.VIADUCT, RoadStructureSettings.Type.SOLID_BASE,
                RoadStructureSettings.Type.LEGACY, RoadStructureSettings.Type.TUNNEL)) {
            var structure = new RoadStructureSettings(type, false, RoadStructureSettings.QuaySide.NONE);
            boolean tunnel = type == RoadStructureSettings.Type.TUNNEL;
            var plan = lampRoad(List.of(pavement, median, pavement), geometry, structure, tunnel ? 76 : 50);
            assertTrue(medianTrunks(plan).isEmpty(), type.name());
            if (tunnel) {
                assertTrue(lampBases(plan).isEmpty());
            } else {
                assertEquals(Set.of(new BlockPos(15, 65, 10), new BlockPos(30, 65, 10),
                        new BlockPos(45, 65, 10), new BlockPos(60, 65, 10)), lampBases(plan), type.name());
            }
        }
    }

    @Test
    void treesResumeAtTheNextIntervalWhenAutomaticRoadsReturnToBasic() {
        var road = RoadId.create();
        var first = RoadNodeId.create();
        var second = RoadNodeId.create();
        var automatic = RoadStructureSettings.AUTOMATIC.withStreetLamps(false);
        var basic = automatic.resolve(RoadStructureSettings.Type.BASIC);
        var solid = automatic.resolve(RoadStructureSettings.Type.SOLID_BASE);
        var segments = List.of(
                segmentWithMedian(road, RoadNodeId.create(), first, 0.5, 31.5, 3, MedianTrees.MIXED, basic),
                segmentWithMedian(road, first, second, 31.5, 47.5, 3, MedianTrees.MIXED, solid),
                segmentWithMedian(road, second, RoadNodeId.create(), 47.5, 63.5, 3, MedianTrees.MIXED, basic));
        var plan = success(new RoadMaterializationPlanner().plan(Level.OVERWORLD, segments,
                new MapWorld(64), position -> false, new ConstructionLimits(512, 131072)));
        assertEquals(Set.of(new BlockPos(20, 65, 2), new BlockPos(60, 65, 2)), medianTrunks(plan));
    }

    @Test
    void customLampAndTreeIntervalsSkipCollidingLamps() {
        var asphalt = MinecraftIds.id("minecraft", "gray_concrete");
        var grass = MinecraftIds.id("minecraft", "grass_block");
        var pavement = new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 3, asphalt);
        var median = new RoadSurfaceBand(RoadSurfaceRole.GRASS_MEDIAN, 3,
                grass, RoadMarkingPattern.CONTINUOUS, List.of(grass), List.of(), MedianTrees.OAK);
        var geometry = new StraightGeometry(new RoadPoint(0.5, 64, 10.5), new RoadPoint(63.5, 64, 10.5));
        var structure = RoadStructureSettings.BASIC.withDecorations(true, new RoadDecorationSpacing(12, 24));

        var plan = lampRoad(List.of(pavement, median, pavement), geometry, structure, 64);

        assertEquals(Set.of(new BlockPos(24, 65, 10), new BlockPos(48, 65, 10)), medianTrunks(plan));
        assertEquals(Set.of(new BlockPos(12, 65, 10), new BlockPos(36, 65, 10), new BlockPos(60, 65, 10)),
                lampBases(plan));
    }

    @Test
    void nearbyTreesKeepTenBlocksOfClearanceAcrossRoadsAndConstructionJobs() {
        var asphalt = MinecraftIds.id("minecraft", "gray_concrete");
        var grass = MinecraftIds.id("minecraft", "grass_block");
        var pavement = new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 2, asphalt);
        var median = new RoadSurfaceBand(RoadSurfaceRole.GRASS_MEDIAN, 3,
                grass, RoadMarkingPattern.CONTINUOUS, List.of(grass), List.of(), MedianTrees.BIRCH);
        var bands = List.of(pavement, median, pavement);
        var structure = RoadStructureSettings.BASIC.withDecorations(false, new RoadDecorationSpacing(15, 10));
        var first = lampSegment(bands, new StraightGeometry(
                new RoadPoint(0.5, 64, 10.5), new RoadPoint(31.5, 64, 10.5)), structure);
        var next = lampSegment(bands, new StraightGeometry(
                new RoadPoint(0.5, 64, 19.5), new RoadPoint(31.5, 64, 19.5)), structure);
        var limits = new ConstructionLimits(512, 131072);
        var planner = new RoadMaterializationPlanner();
        var world = new MapWorld(64);
        var ledger = new PlacementOwnershipLedger(Level.OVERWORLD);
        var firstPlan = success(planner.plan(Level.OVERWORLD, List.of(first), world, ledger, limits));
        var firstTrunks = medianTrunks(firstPlan);
        assertTrue(firstTrunks.size() >= 2);

        var together = success(planner.plan(Level.OVERWORLD, List.of(first, next), world, ledger, limits));
        assertEquals(firstTrunks, medianTrunks(together));

        assertInstanceOf(PlacementCommitResult.Success.class, new BlockPlanCommitter().commitOwned(
                RoadMaterializationOwner.segment(first.id()), firstPlan, world, ledger));
        var separately = success(planner.plan(Level.OVERWORLD, List.of(next), world, ledger, limits));
        assertTrue(medianTrunks(separately).isEmpty());
    }

    private static void assertTreeRotation(BlockPlacementPlan plan) {
        List<List<PlannedBlock>> variants = RoadTreeSchematics.variants(MedianTrees.OAK);
        Set<Rotation> seen = new HashSet<>();
        Set<PlannedBlock> actual = new HashSet<>(plan.blocks());
        for (BlockPos trunk : medianTrunks(plan)) {
            int variant = RoadMaterialNoise.sampleIndex(trunk.getX(), trunk.getY(), trunk.getZ(), variants.size());
            Rotation[] rotations = Rotation.values();
            Rotation rotation = rotations[RoadMaterialNoise.sampleIndex(
                    trunk.getX(), trunk.getY() + 1, trunk.getZ(), rotations.length)];
            seen.add(rotation);
            for (PlannedBlock block : variants.get(variant)) {
                BlockPos rotated = trunk.offset(block.position().rotate(rotation));
                assertTrue(actual.contains(new PlannedBlock(rotated, block.targetState().rotate(rotation))));
            }
        }
        assertTrue(seen.size() > 1);
    }

    @Test
    void roadsideLampsFaceInwardAndSideMedianLampsUseTheOuterBlockAndBothArms() {
        var asphalt = MinecraftIds.id("minecraft", "gray_concrete");
        var sidewalk = new RoadSurfaceBand(RoadSurfaceRole.SIDEWALK, 2, MinecraftIds.id("minecraft", "stone"));
        var pavement = new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 3, asphalt);
        var geometry = new StraightGeometry(new RoadPoint(0.5, 64, 10.5), new RoadPoint(40.5, 64, 10.5));
        var plain = lampRoad(List.of(sidewalk, pavement, sidewalk), geometry, RoadStructureSettings.BASIC, 64);
        assertEquals(Set.of(new BlockPos(15, 65, 6), new BlockPos(30, 65, 6),
                new BlockPos(8, 65, 14), new BlockPos(23, 65, 14), new BlockPos(38, 65, 14)), lampBases(plain));
        assertBlock(plain, new BlockPos(15, 70, 9), Blocks.LIGHT);
        assertBlock(plain, new BlockPos(23, 70, 11), Blocks.LIGHT);

        var verge = new RoadSurfaceBand(RoadSurfaceRole.GRASS_MEDIAN, 3, MinecraftIds.id("minecraft", "grass_block"));
        var withVerges = lampRoad(List.of(sidewalk, verge, pavement, verge, sidewalk), geometry,
                RoadStructureSettings.BASIC, 64);
        assertEquals(Set.of(new BlockPos(15, 65, 6), new BlockPos(30, 65, 6),
                new BlockPos(8, 65, 14), new BlockPos(23, 65, 14), new BlockPos(38, 65, 14)), lampBases(withVerges));
        assertBlock(withVerges, new BlockPos(15, 70, 2), Blocks.LIGHT);
        assertBlock(withVerges, new BlockPos(15, 70, 10), Blocks.LIGHT);
        assertBlock(withVerges, new BlockPos(23, 70, 10), Blocks.LIGHT);
        assertBlock(withVerges, new BlockPos(23, 70, 18), Blocks.LIGHT);
    }

    @Test
    void grassWinsOverConcreteWithinTheSameMedian() {
        var pavement = new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 3, MinecraftIds.id("minecraft", "gray_concrete"));
        var grass = new RoadSurfaceBand(RoadSurfaceRole.GRASS_MEDIAN, 3, MinecraftIds.id("minecraft", "grass_block"));
        var concrete = new RoadSurfaceBand(RoadSurfaceRole.CONCRETE_MEDIAN, 2, MinecraftIds.id("minecraft", "smooth_stone"));
        var geometry = new StraightGeometry(new RoadPoint(0.5, 64, 10.5), new RoadPoint(35.5, 64, 10.5));
        var centered = lampRoad(List.of(pavement, concrete, grass, concrete, pavement), geometry,
                RoadStructureSettings.BASIC, 64);
        assertEquals(Set.of(new BlockPos(15, 65, 10), new BlockPos(30, 65, 10)), lampBases(centered));
        assertBlock(centered, new BlockPos(15, 70, 6), Blocks.LIGHT);
        assertBlock(centered, new BlockPos(15, 70, 14), Blocks.LIGHT);

        var outside = lampRoad(List.of(grass, concrete, pavement, concrete, grass), geometry,
                RoadStructureSettings.BASIC, 64);
        assertEquals(Set.of(new BlockPos(15, 65, 4), new BlockPos(30, 65, 4),
                new BlockPos(15, 65, 16), new BlockPos(30, 65, 16)), lampBases(outside));
    }

    @Test
    void lampsMountOnWideConcreteMediansAndSkipOneBlockDividers() {
        var pavement = new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 3, MinecraftIds.id("minecraft", "gray_concrete"));
        var sidewalk = new RoadSurfaceBand(RoadSurfaceRole.SIDEWALK, 2, MinecraftIds.id("minecraft", "stone"));
        var concrete = MinecraftIds.id("minecraft", "smooth_stone");
        var wide = new RoadSurfaceBand(RoadSurfaceRole.CONCRETE_MEDIAN, 2, concrete);
        var narrow = new RoadSurfaceBand(RoadSurfaceRole.CONCRETE_MEDIAN, 1, concrete);
        var geometry = new StraightGeometry(new RoadPoint(0.5, 64, 10.5), new RoadPoint(35.5, 64, 10.5));
        var outside = lampRoad(List.of(sidewalk, wide, pavement, narrow, sidewalk), geometry,
                RoadStructureSettings.BASIC, 64);
        assertEquals(Set.of(new BlockPos(15, 65, 8), new BlockPos(30, 65, 8),
                new BlockPos(8, 65, 16), new BlockPos(23, 65, 16)), lampBases(outside));
        assertBlock(outside, new BlockPos(15, 70, 4), Blocks.LIGHT);
        assertBlock(outside, new BlockPos(15, 70, 12), Blocks.LIGHT);
        assertBlock(outside, new BlockPos(8, 70, 12), Blocks.LIGHT);

        var centered = lampRoad(List.of(pavement, narrow, pavement), geometry,
                RoadStructureSettings.BASIC, 64);
        assertEquals(Set.of(new BlockPos(15, 65, 6), new BlockPos(30, 65, 6),
                new BlockPos(8, 65, 14), new BlockPos(23, 65, 14)), lampBases(centered));
    }

    @Test
    void diagonalLampsRotateTheSuppliedSchematicsTowardTheRoad() {
        var asphalt = MinecraftIds.id("minecraft", "gray_concrete");
        var grass = MinecraftIds.id("minecraft", "grass_block");
        var pavement = new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 6, asphalt);
        var geometry = new StraightGeometry(new RoadPoint(0.5, 64, 0.5), new RoadPoint(24.5, 64, 24.5));
        var single = lampRoad(List.of(pavement, pavement), geometry, RoadStructureSettings.BASIC, 64);
        assertEquals(4, lampBases(single).size());
        for (BlockPos base : lampBases(single)) {
            int inward = base.getX() > base.getZ() ? 1 : -1;
            assertBlock(single, base.offset(-4 * inward, 5, 4 * inward), Blocks.LIGHT);
        }

        var median = new RoadSurfaceBand(RoadSurfaceRole.GRASS_MEDIAN, 3, grass);
        var doubled = lampRoad(List.of(pavement, median, pavement), geometry, RoadStructureSettings.BASIC, 64);
        assertEquals(2, lampBases(doubled).size());
        for (BlockPos base : lampBases(doubled)) {
            assertBlock(doubled, base.offset(4, 5, -4), Blocks.LIGHT);
            assertBlock(doubled, base.offset(-4, 5, 4), Blocks.LIGHT);
        }
    }

    @Test
    void lampsMountOnBothStructuralRailings() {
        var asphalt = MinecraftIds.id("minecraft", "gray_concrete");
        var pavement = new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 11, asphalt);
        var geometry = new StraightGeometry(new RoadPoint(0.5, 64, 10.5), new RoadPoint(35.5, 64, 10.5));
        for (var type : List.of(RoadStructureSettings.Type.SOLID_BASE, RoadStructureSettings.Type.VIADUCT)) {
            var structure = new RoadStructureSettings(type, false, RoadStructureSettings.QuaySide.NONE);
            BlockPlacementPlan plan = lampRoad(List.of(pavement), geometry, structure, 50);
            assertEquals(Set.of(new BlockPos(15, 65, 4), new BlockPos(30, 65, 4),
                    new BlockPos(15, 65, 16), new BlockPos(30, 65, 16)), lampBases(plan));
            assertBlock(plan, new BlockPos(14, 65, 4), Blocks.IRON_BARS);
            assertBlock(plan, new BlockPos(16, 65, 16), Blocks.IRON_BARS);
        }
    }

    @Test
    void lampsUseInsetPresetRailingsOnElevatedRoads() {
        var asphalt = MinecraftIds.id("minecraft", "gray_concrete");
        var shoulder = new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 1, asphalt);
        var railing = new RoadSurfaceBand(RoadSurfaceRole.RAILING, 1, MinecraftIds.id("minecraft", "smooth_stone"));
        var lanes = new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 15, asphalt);
        var geometry = new StraightGeometry(new RoadPoint(0.5, 64, 10.5), new RoadPoint(35.5, 64, 10.5));
        var structure = new RoadStructureSettings(RoadStructureSettings.Type.SOLID_BASE, false,
                RoadStructureSettings.QuaySide.NONE);

        var plan = lampRoad(List.of(shoulder, railing, lanes, railing, shoulder), geometry, structure, 50);

        assertEquals(Set.of(new BlockPos(15, 65, 2), new BlockPos(30, 65, 2),
                new BlockPos(15, 65, 18), new BlockPos(30, 65, 18)), lampBases(plan));
        assertBlock(plan, new BlockPos(14, 65, 2), Blocks.IRON_BARS);
        assertBlock(plan, new BlockPos(16, 65, 18), Blocks.IRON_BARS);
    }

    @Test
    void lampsUseTheRoadEdgeWhenTheRoadFillsTheShelf() {
        var asphalt = MinecraftIds.id("minecraft", "gray_concrete");
        var pavement = new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 11, asphalt);
        var geometry = new StraightGeometry(new RoadPoint(0.5, 64, 10.5), new RoadPoint(35.5, 64, 10.5));
        var world = new MapWorld(50);
        for (int x = 0; x <= 35; x++) {
            for (int z = 5; z <= 15; z++) {
                world.states.put(new BlockPos(x, 63, z), Blocks.STONE.defaultBlockState());
            }
        }

        var plan = success(new RoadMaterializationPlanner().plan(Level.OVERWORLD,
                List.of(lampSegment(List.of(pavement), geometry, RoadStructureSettings.BASIC)),
                world, position -> false, new ConstructionLimits(512, 131072)));

        assertEquals(Set.of(new BlockPos(15, 65, 5), new BlockPos(30, 65, 5),
                new BlockPos(15, 65, 15), new BlockPos(30, 65, 15)), lampBases(plan));
    }

    @Test
    void lampsStandOnBothSlopesOfEmbankmentsAndOpenCuts() {
        var asphalt = MinecraftIds.id("minecraft", "gray_concrete");
        var pavement = new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 11, asphalt);
        var geometry = new StraightGeometry(new RoadPoint(0.5, 64, 10.5), new RoadPoint(35.5, 64, 10.5));
        for (var plan : List.of(
                lampRoad(List.of(pavement), geometry, RoadStructureSettings.BASIC, 61),
                lampRoad(List.of(pavement), geometry, RoadStructureSettings.BASIC.withSunkenRoad(true), 68))) {
            Set<BlockPos> poles = plan.blocks().stream()
                    .filter(block -> block.targetState().is(Blocks.NETHER_BRICK_FENCE))
                    .map(block -> new BlockPos(block.position().getX(), 0, block.position().getZ()))
                    .collect(java.util.stream.Collectors.toSet());
            assertEquals(Set.of(new BlockPos(15, 0, 4), new BlockPos(30, 0, 4),
                    new BlockPos(15, 0, 16), new BlockPos(30, 0, 16)), poles);
        }
    }

    @Test
    void existingRoadLampsYieldToConnectionsAndMinimumClearanceOverpasses() {
        var asphalt = MinecraftIds.id("minecraft", "gray_concrete");
        var pavement = new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 11, asphalt);
        var narrow = new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 3, asphalt);
        var limits = new ConstructionLimits(512, 131072);
        var planner = new RoadMaterializationPlanner();
        var committer = new BlockPlanCommitter();
        var removal = new PlacementRemovalService();
        var oldRoad = lampRoad(List.of(pavement),
                new StraightGeometry(new RoadPoint(0.5, 64, 10.5), new RoadPoint(47.5, 64, 10.5)),
                RoadStructureSettings.BASIC, 64);
        var affectedLamp = oldRoad.blocks().stream().filter(block ->
                block.position().getX() == 15 && block.position().getY() > 64 && block.position().getZ() < 10).toList();
        assertFalse(affectedLamp.isEmpty());

        for (int height : List.of(64, 64 + RoadOverpassPlanner.MINIMUM_FREE_HEIGHT + 1, 80)) {
            var world = new MapWorld(64);
            var ledger = new PlacementOwnershipLedger(Level.OVERWORLD);
            assertInstanceOf(PlacementCommitResult.Success.class, committer.commitOwned(
                    RoadMaterializationOwner.segment(RoadSegmentId.create()), oldRoad, world, ledger));

            var structure = height == 64 ? RoadStructureSettings.BASIC.withSunkenRoad(true)
                    : new RoadStructureSettings(RoadStructureSettings.Type.VIADUCT, false, RoadStructureSettings.QuaySide.NONE);
            var connection = lampSegment(List.of(narrow),
                    new StraightGeometry(new RoadPoint(15.5, height, -4.5), new RoadPoint(15.5, height, 10.5)),
                    structure.withStreetLamps(false));
            var plan = success(planner.plan(Level.OVERWORLD, List.of(connection), world, ledger, limits));
            PlacementOperationId id = PlacementOperationId.create();
            assertInstanceOf(PlacementCommitResult.Success.class, committer.commit(id, plan, world, ledger));

            for (PlannedBlock old : affectedLamp) {
                assertEquals(height == 80, world.blockState(old.position()).is(old.targetState().getBlock()),
                        "lamp at " + old.position() + " under road at height " + height);
            }
            assertTrue(world.blockState(new BlockPos(30, 65, 4)).is(Blocks.POLISHED_BLACKSTONE));
            assertTrue(world.blockState(new BlockPos(30, 65, 16)).is(Blocks.POLISHED_BLACKSTONE));
            assertTrue(world.blockState(new BlockPos(15, 64, 10)).is(Blocks.GRAY_CONCRETE));

            assertInstanceOf(PlacementRemovalResult.Success.class, removal.remove(id, RemovalMode.SAFE, world, ledger));
            for (PlannedBlock old : affectedLamp) {
                assertEquals(old.targetState(), world.blockState(old.position()));
            }
        }
    }

    @Test
    void overpassesRemoveWholeMedianTreesOnlyWhenTheTreesInterfere() {
        var asphalt = MinecraftIds.id("minecraft", "gray_concrete");
        var pavement = new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 3, asphalt);
        var grass = new RoadSurfaceBand(RoadSurfaceRole.GRASS_MEDIAN, 3, MinecraftIds.id("minecraft", "grass_block"));
        var lowerRoad = lampRoad(List.of(pavement, grass, pavement),
                new StraightGeometry(new RoadPoint(0.5, 64, 10.5), new RoadPoint(47.5, 64, 10.5)),
                RoadStructureSettings.BASIC.withStreetLamps(false), 64);
        var limits = new ConstructionLimits(512, 131072);
        var planner = new RoadMaterializationPlanner();
        var committer = new BlockPlanCommitter();
        int minimumHeight = 64 + RoadOverpassPlanner.MINIMUM_FREE_HEIGHT + 1;
        for (MedianTrees species : List.of(MedianTrees.BIRCH, MedianTrees.OAK)) {
            List<PlannedBlock> template = RoadTreeSchematics.variants(species).stream()
                    .max(java.util.Comparator.comparingInt(List::size)).orElseThrow();
            var affectedTree = rotatedTree(template, new BlockPos(20, 65, 10));
            var neighboringTree = rotatedTree(template, new BlockPos(40, 65, 10));
            int canopyX = affectedTree.stream().mapToInt(block -> block.position().getX()).max().orElseThrow();
            assertTrue(canopyX > 22, "the viaduct should clip the canopy without crossing the trunk");
            var originalBlocks = new ArrayList<>(lowerRoad.blocks());
            originalBlocks.addAll(affectedTree);
            originalBlocks.addAll(neighboringTree);
            var plantedRoad = BlockPlacementPlan.create(Level.OVERWORLD, originalBlocks);

            for (int height : List.of(minimumHeight, 92)) {
                var world = new MapWorld(64);
                var ledger = new PlacementOwnershipLedger(Level.OVERWORLD);
                assertInstanceOf(PlacementCommitResult.Success.class, committer.commitOwned(
                        RoadMaterializationOwner.segment(RoadSegmentId.create()), plantedRoad, world, ledger));
                var viaduct = new RoadStructureSettings(RoadStructureSettings.Type.VIADUCT, false,
                        RoadStructureSettings.QuaySide.NONE).withStreetLamps(false);
                var crossing = lampSegment(List.of(pavement),
                        new StraightGeometry(new RoadPoint(canopyX + 0.5, height, -4.5),
                                new RoadPoint(canopyX + 0.5, height, 26.5)),
                        viaduct);
                var plan = success(planner.plan(Level.OVERWORLD, List.of(crossing), world, ledger, limits));
                PlacementOperationId id = PlacementOperationId.create();
                assertInstanceOf(PlacementCommitResult.Success.class, committer.commit(id, plan, world, ledger));

                for (PlannedBlock block : affectedTree) {
                    assertEquals(height > minimumHeight, world.blockState(block.position()).is(block.targetState().getBlock()),
                            species + " tree at " + block.position() + " under road at height " + height);
                }
                for (PlannedBlock block : neighboringTree) {
                    assertEquals(block.targetState(), world.blockState(block.position()));
                }
                assertTrue(world.blockState(new BlockPos(20, 64, 10)).is(Blocks.GRASS_BLOCK));

                assertInstanceOf(PlacementRemovalResult.Success.class,
                        new PlacementRemovalService().remove(id, RemovalMode.SAFE, world, ledger));
                for (PlannedBlock block : affectedTree) {
                    assertEquals(block.targetState(), world.blockState(block.position()));
                }
            }
        }
    }

    private static List<PlannedBlock> rotatedTree(List<PlannedBlock> template, BlockPos trunk) {
        Rotation rotation = Rotation.CLOCKWISE_90;
        return template.stream().map(block -> new PlannedBlock(
                trunk.offset(block.position().rotate(rotation)), block.targetState().rotate(rotation))).toList();
    }

    @Test
    void touchingOneLampBlockInAJunctionRemovesTheWholeLampAndKeepsPlayerEdits() {
        var asphalt = MinecraftIds.id("minecraft", "gray_concrete");
        var pavement = new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 11, asphalt);
        var world = new MapWorld(64);
        var ledger = new PlacementOwnershipLedger(Level.OVERWORLD);
        var oldRoad = lampRoad(List.of(pavement),
                new StraightGeometry(new RoadPoint(0.5, 64, 10.5), new RoadPoint(35.5, 64, 10.5)),
                RoadStructureSettings.BASIC, 64);
        assertInstanceOf(PlacementCommitResult.Success.class, new BlockPlanCommitter().commitOwned(
                RoadMaterializationOwner.segment(RoadSegmentId.create()), oldRoad, world, ledger));

        var lampBase = new BlockPos(15, 65, 4);
        var editedPart = lampBase.above(2);
        var touchingLight = new BlockPos(15, 70, 8);
        assertTrue(world.blockState(touchingLight).is(Blocks.LIGHT));
        world.setBlockState(editedPart, Blocks.DIAMOND_BLOCK.defaultBlockState());

        var worldView = MaterializationRebuildWorld.forRoadConstruction(world, ledger, List.of());
        var limits = new ConstructionLimits(512, 131072);
        var approach = lampSegment(List.of(pavement),
                new StraightGeometry(new RoadPoint(0.5, 64, -20.5), new RoadPoint(6.5, 64, -20.5)),
                RoadStructureSettings.BASIC.withStreetLamps(false));
        var roads = new RoadMaterializationPlanner().planRoadsForJunctions(
                Level.OVERWORLD, List.of(approach), worldView, worldView::isMaterializedRoadPosition, limits);
        var junction = BlockPlacementPlan.create(Level.OVERWORLD, List.of(
                new PlannedBlock(touchingLight, Blocks.AIR.defaultBlockState())));
        BlockPlacementPlan approachPlan = success(roads.withDecorations(List.of(junction), limits));
        for (PlannedBlock old : oldRoad.blocks()) {
            BlockPos position = old.position();
            if (position.getX() == 15 && position.getY() > 64 && position.getZ() < 10
                    && !position.equals(touchingLight) && !position.equals(editedPart)) {
                assertBlock(approachPlan, position, Blocks.AIR);
            }
        }
        assertFalse(approachPlan.positions().contains(editedPart));
        assertFalse(approachPlan.positions().contains(new BlockPos(30, 65, 4)));
    }

    @Test
    void junctionPavementDisplacesApproachRailingsAndReservesHeadroom() {
        var junctionFloor = new BlockPos(10, 64, 10);
        var outerFloor = junctionFloor.east(3);
        var asphalt = Blocks.GRAY_CONCRETE.defaultBlockState();
        var bars = Blocks.IRON_BARS.defaultBlockState();
        var cap = Blocks.IRON_TRAPDOOR.defaultBlockState();
        var surfaces = BlockPlacementPlan.create(Level.OVERWORLD, List.of(new PlannedBlock(junctionFloor, asphalt)));
        var approach = BlockPlacementPlan.create(Level.OVERWORLD, List.of(
                new PlannedBlock(junctionFloor, asphalt), new PlannedBlock(outerFloor, asphalt),
                new PlannedBlock(junctionFloor.above(), bars), new PlannedBlock(junctionFloor.above(2), cap),
                new PlannedBlock(outerFloor.above(), bars), new PlannedBlock(outerFloor.above(2), cap)));
        var overhangingBranch = new RoadDecoration(outerFloor.north(), List.of(
                new PlannedBlock(junctionFloor.above(4), Blocks.OAK_LEAVES.defaultBlockState())));
        var planned = new RoadMaterializationPlanner.PlannedRoads(new BlockPlanResult.Success(approach),
                Set.of(), List.of(overhangingBranch), null);
        var combined = success(planned.withDecorations(List.of(surfaces), ConstructionLimits.defaults()));
        assertFalse(combined.positions().contains(junctionFloor.above()));
        assertFalse(combined.positions().contains(junctionFloor.above(2)));
        assertFalse(combined.positions().contains(junctionFloor.above(4)));
        assertBlock(combined, outerFloor.above(), Blocks.IRON_BARS);
        assertBlock(combined, outerFloor.above(2), Blocks.IRON_TRAPDOOR);

        var world = new MapWorld(64);
        world.states.put(junctionFloor.above(), bars);
        world.states.put(junctionFloor.above(2), cap);
        var rebuilt = success(new RoadStructurePlanner().addJunctionStructures(
                surfaces, world, List.of(), world.states::containsKey, 1000));
        assertBlock(rebuilt, junctionFloor.above(), Blocks.AIR);
        assertBlock(rebuilt, junctionFloor.above(2), Blocks.AIR);
    }

    @Test
    void decorationCannotStandOnOrHangLowOverAVehicleLane() {
        var asphalt = MinecraftIds.id("minecraft", "gray_concrete");
        var pavement = new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 7, asphalt);
        var geometry = new StraightGeometry(new RoadPoint(0.5, 64, 10.5), new RoadPoint(30.5, 64, 10.5));
        var segment = lampSegment(List.of(pavement), geometry, RoadStructureSettings.BASIC);
        var centre = new BlockPos(15, 64, 10);
        var edge = centre.south(2);
        var surface = BlockPlacementPlan.create(Level.OVERWORLD, List.of(
                new PlannedBlock(centre, Blocks.GRAY_CONCRETE.defaultBlockState()),
                new PlannedBlock(edge, Blocks.GRAY_CONCRETE.defaultBlockState())));
        var placement = new RoadDecorationPlacement(surface, surface, new MapWorld(64), ignored -> false,
                List.of(RoadStructurePlanner.StructureSpan.forSegment(segment)));
        var post = new PlannedBlock(BlockPos.ZERO, Blocks.NETHER_BRICK_FENCE.defaultBlockState());
        var branch = new PlannedBlock(new BlockPos(0, 1, -2), Blocks.OAK_LEAVES.defaultBlockState());
        assertTrue(placement.place(centre, List.of(post), Rotation.NONE, Set.of()) == null);
        assertTrue(placement.place(edge, List.of(post, branch), Rotation.NONE, Set.of()) == null);
        assertTrue(placement.place(edge, List.of(post), Rotation.NONE, Set.of()) != null);
    }

    private static BlockPlacementPlan lampRoad(List<RoadSurfaceBand> bands,
            ReferenceGeometry geometry, RoadStructureSettings structure, int groundY) {
        return success(new RoadMaterializationPlanner().plan(
                Level.OVERWORLD, List.of(lampSegment(bands, geometry, structure)),
                new MapWorld(groundY), position -> false, new ConstructionLimits(512, 131072)));
    }

    private static RoadSegment lampSegment(List<RoadSurfaceBand> bands,
            ReferenceGeometry geometry, RoadStructureSettings structure) {
        int width = bands.stream().mapToInt(RoadSurfaceBand::width).sum();
        var lane = new LaneComponent(LaneType.VEHICLE, 1, 0, LaneTravelDirection.FORWARD);
        var asphalt = MinecraftIds.id("minecraft", "gray_concrete");
        var snapshot = new RoadPresetSnapshot(width, asphalt, List.of(lane), bands).withStructure(structure);
        return RoadSegment.path(RoadSegmentId.create(), RoadId.create(), RoadNodeId.create(),
                RoadNodeId.create(), geometry, asphalt, 1, snapshot, TrafficHandedness.RHT, List.of(RoadLaneId.create()));
    }

    private static Set<BlockPos> lampBases(BlockPlacementPlan plan) {
        return plan.blocks().stream()
                .filter(block -> block.position().getY() == 65 && block.targetState().is(Blocks.POLISHED_BLACKSTONE))
                .map(PlannedBlock::position)
                .collect(java.util.stream.Collectors.toSet());
    }

    private static Set<BlockPos> medianTrunks(BlockPlacementPlan plan) {
        return plan.blocks().stream()
                .filter(block -> block.position().getY() == 65
                        && (block.targetState().is(Blocks.OAK_WOOD) || block.targetState().is(Blocks.BIRCH_WOOD)))
                .map(PlannedBlock::position)
                .collect(java.util.stream.Collectors.toSet());
    }

    private static RoadSegment segmentWithMedian(RoadId road, RoadNodeId start, RoadNodeId end,
            double startX, double endX, int width, MedianTrees trees) {
        return segmentWithMedian(road, start, end, startX, endX, width, trees, RoadStructureSettings.BASIC);
    }

    private static RoadSegment segmentWithMedian(RoadId road, RoadNodeId start, RoadNodeId end,
            double startX, double endX, int width, MedianTrees trees, RoadStructureSettings structure) {
        var asphalt = MinecraftIds.id("minecraft", "gray_concrete");
        var grass = MinecraftIds.id("minecraft", "grass_block");
        var bands = List.of(new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 3, asphalt),
                new RoadSurfaceBand(RoadSurfaceRole.GRASS_MEDIAN, width,
                        grass, RoadMarkingPattern.CONTINUOUS, List.of(grass), List.of(), trees));
        var lane = new LaneComponent(LaneType.VEHICLE, 3, -width / 2.0, LaneTravelDirection.FORWARD);
        var preset = new RoadPresetSnapshot(3 + width, asphalt, List.of(lane), bands)
                .withStructure(structure);
        var geometry = new StraightGeometry(new RoadPoint(startX, 64, 1), new RoadPoint(endX, 64, 1));
        return RoadSegment.straight(RoadSegmentId.create(), road, start, end, geometry,
                MinecraftIds.id("roadbuilder", "median_trees"), 1, preset,
                TrafficHandedness.RHT, List.of(RoadLaneId.create()));
    }

    @Test
    void grassMediansBecomeStoneOnlyOnBridgeSpans() {
        var grass = MinecraftIds.id("minecraft", "grass_block");
        var asphalt = MinecraftIds.id("minecraft", "gray_concrete");
        var bands = List.of(
                new com.cookiecraftmods.roadbuilder.preset.RoadSurfaceBand(
                        com.cookiecraftmods.roadbuilder.preset.RoadSurfaceRole.PAVEMENT, 2, asphalt),
                new com.cookiecraftmods.roadbuilder.preset.RoadSurfaceBand(
                        com.cookiecraftmods.roadbuilder.preset.RoadSurfaceRole.GRASS_MEDIAN, 1, grass),
                new com.cookiecraftmods.roadbuilder.preset.RoadSurfaceBand(
                        com.cookiecraftmods.roadbuilder.preset.RoadSurfaceRole.PAVEMENT, 2, asphalt));
        for (int height : new int[]{1, 12}) {
            var geometry = new StraightGeometry(new RoadPoint(0.5, height, 2.5),
                    new RoadPoint(30.5, height, 2.5));
            var blocks = new java.util.ArrayList<PlannedBlock>();
            for (int x = 0; x <= 30; x++) {
                for (int z = 0; z <= 4; z++) {
                    blocks.add(new PlannedBlock(new BlockPos(x, height, z),
                            (z == 2 ? Blocks.GRASS_BLOCK : Blocks.GRAY_CONCRETE).defaultBlockState()));
                }
            }
            var surface = BlockPlacementPlan.create(Level.OVERWORLD, blocks);
            var spans = List.of(new RoadStructurePlanner.StructureSpan(geometry, 5, bands));
            var planner = new RoadStructurePlanner();
            var prepared = planner.prepareStructureSurface(surface, spans, new MapWorld(0), pos -> false);
            var built = success(planner.addStructures(surface, new MapWorld(0), spans, pos -> false, 20000));
            for (int x = 0; x <= 30; x++) {
                assertBlock(prepared, new BlockPos(x, height, 2),
                        height == 1 ? Blocks.GRASS_BLOCK : Blocks.SMOOTH_STONE);
                assertBlock(built, new BlockPos(x, height, 2),
                        height == 1 ? Blocks.GRASS_BLOCK : Blocks.SMOOTH_STONE);
                assertBlock(built, new BlockPos(x, height, 1), Blocks.GRAY_CONCRETE);
            }
            org.junit.jupiter.api.Assertions.assertEquals(prepared.blocks(),
                    planner.prepareStructureSurface(prepared, spans, new MapWorld(0), pos -> false).blocks());
        }
    }

    @Test
    void presetRailingsKeepTheirBarsAndClearTheWholeColumnThroughRock() {
        var railing = new RoadSurfaceBand(RoadSurfaceRole.RAILING, 1, MinecraftIds.id("minecraft", "smooth_stone"));
        var pavement = new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 3, MinecraftIds.id("minecraft", "gray_concrete"));
        var geometry = new StraightGeometry(new RoadPoint(0.5, 64, 2.5), new RoadPoint(20.5, 64, 2.5));
        var tunnel = new RoadStructureSettings(RoadStructureSettings.Type.TUNNEL, false,
                RoadStructureSettings.QuaySide.NONE, false);
        for (var settings : List.of(tunnel, RoadStructureSettings.LEGACY.withStreetLamps(false))) {
            boolean covered = settings == tunnel;
            var plan = lampRoad(List.of(railing, pavement, railing), geometry, settings, covered ? 76 : 70);
            for (int z : new int[]{0, 4}) {
                var base = new BlockPos(4, 64, z);
                assertBlock(plan, base.above(), Blocks.IRON_BARS);
                assertBlock(plan, base.above(2), Blocks.IRON_TRAPDOOR);
                int height = covered ? RoadTunnelPlanner.FREE_HEIGHT : 6;
                for (int offset = 3; offset <= height; offset++) {
                    assertState(plan, base.above(offset), Blocks.AIR.defaultBlockState());
                }
                if (covered) {
                    assertBlock(plan, base.above(height + 1), Blocks.POLISHED_ANDESITE);
                    assertFalse(plan.positions().contains(base.above(height + 2)));
                }
            }
        }
    }

    @Test
    void presetRailingsWorkAtGroundLevelAndReplaceAutomaticBridgeEdges() {
        var stone = MinecraftIds.id("minecraft", "smooth_stone");
        var pavement = MinecraftIds.id("minecraft", "gray_concrete");
        var bands = List.of(
                new com.cookiecraftmods.roadbuilder.preset.RoadSurfaceBand(
                        com.cookiecraftmods.roadbuilder.preset.RoadSurfaceRole.RAILING, 1, stone),
                new com.cookiecraftmods.roadbuilder.preset.RoadSurfaceBand(
                        com.cookiecraftmods.roadbuilder.preset.RoadSurfaceRole.PAVEMENT, 3, pavement),
                new com.cookiecraftmods.roadbuilder.preset.RoadSurfaceBand(
                        com.cookiecraftmods.roadbuilder.preset.RoadSurfaceRole.RAILING, 1, stone));
        for (int height : new int[]{1, 9}) {
            var geometry = new StraightGeometry(new RoadPoint(0.5, height, 2.5),
                    new RoadPoint(8.5, height, 2.5));
            var spans = List.of(new RoadStructurePlanner.StructureSpan(geometry, 5, bands));
            BlockPlacementPlan result = success(new RoadStructurePlanner().addStructures(
                    railingSurface(height, false), new MapWorld(0), spans,
                    position -> false, 20_000));
            for (int x = 0; x < 9; x++) {
                for (int z : new int[]{0, 4}) {
                    assertBlock(result, new BlockPos(x, height + 1, z), Blocks.IRON_BARS);
                    assertBlock(result, new BlockPos(x, height + 2, z), Blocks.IRON_TRAPDOOR);
                }
                assertFalse(result.positions().contains(new BlockPos(x, height + 1, -1)));
                assertFalse(result.positions().contains(new BlockPos(x, height + 1, 5)));
                assertFalse(result.positions().contains(new BlockPos(x, height + 1, 2)));
            }
            assertState(result, new BlockPos(4, height + 1, 0),
                    Blocks.IRON_BARS.defaultBlockState()
                            .setValue(CrossCollisionBlock.EAST, true)
                            .setValue(CrossCollisionBlock.WEST, true));
            BlockPlacementPlan crossing = success(new RoadStructurePlanner().addStructures(
                    railingSurface(height, false), new MapWorld(0), spans,
                    position -> position.equals(new BlockPos(4, height, -1)), 20_000));
            assertFalse(crossing.blocks().stream().anyMatch(block ->
                    block.position().equals(new BlockPos(4, height + 1, 0))
                            && block.targetState().is(Blocks.IRON_BARS)));
            assertInstanceOf(BlockPlanResult.Failure.class,
                    new RoadStructurePlanner().addStructures(railingSurface(height, false),
                            new MapWorld(0), spans, position -> false,
                            result.affectedBlockCount() - 1));
        }
    }

    @Test
    void presetRailingWithinTwoBlocksReplacesTheAutomaticRailingOnThatSide() {
        int width = 9;
        int height = 9;
        var geometry = new StraightGeometry(new RoadPoint(0.5, height, 4.5),
                new RoadPoint(8.5, height, 4.5));
        var stone = MinecraftIds.id("minecraft", "smooth_stone");
        var pavement = MinecraftIds.id("minecraft", "gray_concrete");
        var railing = new RoadSurfaceBand(RoadSurfaceRole.RAILING, 1, stone);
        var planner = new RoadStructurePlanner();

        for (var type : List.of(RoadStructureSettings.Type.VIADUCT, RoadStructureSettings.Type.BASIC,
                RoadStructureSettings.Type.SOLID_BASE, RoadStructureSettings.Type.LEGACY)) {
            boolean quay = type == RoadStructureSettings.Type.BASIC;
            for (var side : List.of(RoadStructureSettings.QuaySide.LEFT, RoadStructureSettings.QuaySide.RIGHT)) {
                boolean left = side == RoadStructureSettings.QuaySide.LEFT;
                var settings = new RoadStructureSettings(type, false,
                        quay ? side : RoadStructureSettings.QuaySide.NONE);
                for (int distance = 0; distance <= 3; distance++) {
                    List<RoadSurfaceBand> bands = new ArrayList<>();
                    if (distance > 0) {
                        bands.add(new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, distance, pavement));
                    }
                    bands.add(railing);
                    bands.add(new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, width - distance - 1, pavement));
                    if (!left) {
                        Collections.reverse(bands);
                    }
                    int railingZ = left ? distance : width - distance - 1;
                    var roadSurface = BlockPlacementPlan.create(Level.OVERWORLD,
                            surface(height, width, 9).blocks().stream()
                                    .map(block -> block.position().getZ() == railingZ
                                            ? new PlannedBlock(block.position(), Blocks.SMOOTH_STONE.defaultBlockState())
                                            : block).toList());
                    var span = new RoadStructurePlanner.StructureSpan(
                            geometry, width, bands, settings, null);
                    var result = success(planner.addStructures(roadSurface, new MapWorld(3),
                            List.of(span), position -> false, 20_000));

                    assertBlock(result, new BlockPos(4, height + 1, railingZ), Blocks.IRON_BARS);
                    var outer = new BlockPos(4, height + 1, left ? -1 : width);
                    if (distance <= 2) {
                        assertFalse(result.positions().contains(outer), type + " " + side + " at " + distance);
                    } else {
                        assertBlock(result, outer, Blocks.IRON_BARS);
                    }
                    var opposite = new BlockPos(4, height + 1, left ? width : -1);
                    if (quay) {
                        assertFalse(result.positions().contains(opposite));
                        assertBlock(result, outer.below(3), Blocks.POLISHED_ANDESITE);
                    } else {
                        assertBlock(result, opposite, Blocks.IRON_BARS);
                    }
                }
            }
        }
    }

    @Test
    void explicitRailingSlabsSupportBarsAndBuriedFoundationsBecomePavement() {
        var stone = MinecraftIds.id("minecraft", "smooth_stone");
        var asphalt = MinecraftIds.id("minecraft", "gray_concrete");
        var bands = List.of(
                new com.cookiecraftmods.roadbuilder.preset.RoadSurfaceBand(
                        com.cookiecraftmods.roadbuilder.preset.RoadSurfaceRole.RAILING, 1, stone),
                new com.cookiecraftmods.roadbuilder.preset.RoadSurfaceBand(
                        com.cookiecraftmods.roadbuilder.preset.RoadSurfaceRole.PAVEMENT, 3, asphalt),
                new com.cookiecraftmods.roadbuilder.preset.RoadSurfaceBand(
                        com.cookiecraftmods.roadbuilder.preset.RoadSurfaceRole.RAILING, 1, stone));
        var geometry = new StraightGeometry(new RoadPoint(0.5, 1.5, 2.5),
                new RoadPoint(8.5, 1.5, 2.5));
        var spans = List.of(new RoadStructurePlanner.StructureSpan(geometry, 5, bands));
        MapWorld world = new MapWorld(0);
        BlockPos mergingLane = new BlockPos(4, 2, 0);
        world.states.put(mergingLane, Blocks.GRAY_CONCRETE.defaultBlockState());
        world.states.put(mergingLane.above(), Blocks.IRON_BARS.defaultBlockState());
        world.states.put(mergingLane.above(2), Blocks.IRON_TRAPDOOR.defaultBlockState());
        var result = success(new RoadStructurePlanner().addStructures(
                railingSurface(2, true), world, spans, world.states::containsKey, 20_000));
        assertState(result, new BlockPos(3, 2, 0), Blocks.SMOOTH_STONE_SLAB.defaultBlockState()
                .setValue(net.minecraft.world.level.block.SlabBlock.TYPE,
                        net.minecraft.world.level.block.state.properties.SlabType.DOUBLE));
        assertBlock(result, new BlockPos(3, 3, 0), Blocks.IRON_BARS);
        assertBlock(result, mergingLane, Blocks.GRAY_CONCRETE);
        assertBlock(result, mergingLane.above(), Blocks.AIR);
        assertBlock(result, mergingLane.above(2), Blocks.AIR);

        var opened = success(new RoadStructurePlanner().addStructures(
                railingSurface(2, false), new MapWorld(0), spans,
                pos -> pos.equals(new BlockPos(4, 2, -1)), 20_000));
        assertBlock(opened, mergingLane, Blocks.GRAY_CONCRETE);
        assertFalse(opened.blocks().stream().anyMatch(block ->
                block.position().equals(mergingLane.above()) && block.targetState().is(Blocks.IRON_BARS)));
    }

    private static BlockPlacementPlan railingSurface(int y, boolean slabs) {
        return BlockPlacementPlan.create(Level.OVERWORLD, surface(y, 5, 9).blocks().stream()
                .map(block -> block.position().getZ() == 0 || block.position().getZ() == 4
                        ? new PlannedBlock(block.position(), slabs
                                ? Blocks.SMOOTH_STONE_SLAB.defaultBlockState()
                                : Blocks.SMOOTH_STONE.defaultBlockState()) : block).toList());
    }

    @Test
    void selectsEmbankmentSolidBaseAndDeckAtHeightBoundaries() {
        MapWorld world = new MapWorld(59);
        RoadStructurePlanner planner = new RoadStructurePlanner();

        BlockPlacementPlan fill = success(planner.addStructures(
                surface(64, 3, 3), world, 10_000));
        assertBlock(fill, new BlockPos(1, 63, 1), Blocks.DIRT);
        assertBlock(fill, new BlockPos(0, 63, 0), Blocks.DIRT);
        assertBlock(fill, new BlockPos(-1, 63, 1), Blocks.GRASS_BLOCK);
        assertBlock(fill, new BlockPos(-4, 60, 1), Blocks.GRASS_BLOCK);
        assertFalse(fill.positions().contains(new BlockPos(-5, 60, 1)));

        BlockPlacementPlan solid = success(planner.addStructures(
                surface(67, 3, 3),
                world,
                10_000
        ));
        assertState(solid, new BlockPos(1, 66, 1),
                Blocks.GRAY_CONCRETE.defaultBlockState());
        assertState(solid, new BlockPos(0, 66, 0),
                Blocks.POLISHED_ANDESITE.defaultBlockState());

        BlockPlacementPlan deck = success(planner.addStructures(
                surface(68, 3, 3),
                world,
                10_000
        ));
        assertState(deck, new BlockPos(1, 67, 1),
                Blocks.COBBLESTONE.defaultBlockState());
        assertState(deck, new BlockPos(1, 66, 1),
                Blocks.SMOOTH_STONE.defaultBlockState());
    }

    @Test
    void cutWallsReplaceOnlySolidEdgeTerrainAndClearVegetation() {
        MapWorld world = new MapWorld(63);
        BlockPos edgeTerrain = new BlockPos(1, 64, 0);
        BlockPos exposed = edgeTerrain.above();
        BlockPos exposedTwo = edgeTerrain.above(2);
        BlockPos tallGrass = edgeTerrain.above(3);
        BlockPos leaves = edgeTerrain.above(4);
        BlockPos water = new BlockPos(-1, 64, 0);
        BlockPos beyondEdge = new BlockPos(2, 64, 0);
        world.states.put(edgeTerrain, Blocks.STONE.defaultBlockState());
        world.states.put(exposed, Blocks.STONE.defaultBlockState());
        world.states.put(exposedTwo, Blocks.STONE.defaultBlockState());
        world.states.put(tallGrass, Blocks.TALL_GRASS.defaultBlockState());
        world.states.put(leaves, Blocks.OAK_LEAVES.defaultBlockState());
        world.states.put(water, Blocks.WATER.defaultBlockState());
        world.states.put(beyondEdge, Blocks.STONE.defaultBlockState());

        BlockPlacementPlan result = success(new RoadStructurePlanner()
                .addStructures(surface(64, 1, 1), world, 1_000));

        assertState(result, edgeTerrain,
                Blocks.POLISHED_ANDESITE.defaultBlockState());
        assertState(result, exposed,
                Blocks.POLISHED_ANDESITE.defaultBlockState());
        assertState(result, exposedTwo,
                Blocks.POLISHED_ANDESITE.defaultBlockState());
        assertState(result, tallGrass, Blocks.AIR.defaultBlockState());
        assertState(result, leaves, Blocks.AIR.defaultBlockState());
        assertFalse(result.positions().contains(water));
        assertFalse(result.positions().contains(beyondEdge));
    }

    @Test
    void flatGroundDoesNotProduceCutWalls() {
        MapWorld world = new MapWorld(64);
        BlockPlacementPlan result = success(new RoadStructurePlanner()
                .addStructures(surface(64, 1, 1), world, 1_000));

        assertFalse(result.positions().contains(new BlockPos(1, 64, 0)));
        assertFalse(result.positions().contains(new BlockPos(-1, 64, 0)));
        assertFalse(result.positions().contains(new BlockPos(0, 64, 1)));
        assertFalse(result.positions().contains(new BlockPos(0, 64, -1)));
    }

    @Test
    void singleExposedBlockDoesNotProduceCutWalls() {
        MapWorld world = new MapWorld(64);
        world.states.put(
                new BlockPos(1, 65, 0),
                Blocks.STONE.defaultBlockState()
        );
        BlockPlacementPlan result = success(new RoadStructurePlanner()
                .addStructures(surface(64, 1, 1), world, 1_000));

        assertFalse(result.positions().contains(new BlockPos(1, 64, 0)));
        assertFalse(result.positions().contains(new BlockPos(1, 65, 0)));
    }

    @Test
    void twoExposedBlocksProduceFullWallIncludingBase() {
        MapWorld world = new MapWorld(64);
        world.states.put(
                new BlockPos(1, 65, 0),
                Blocks.STONE.defaultBlockState()
        );
        world.states.put(
                new BlockPos(1, 66, 0),
                Blocks.STONE.defaultBlockState()
        );
        BlockPlacementPlan result = success(new RoadStructurePlanner()
                .addStructures(surface(64, 1, 1), world, 1_000));

        assertState(result, new BlockPos(1, 64, 0),
                Blocks.POLISHED_ANDESITE.defaultBlockState());
        assertState(result, new BlockPos(1, 65, 0),
                Blocks.POLISHED_ANDESITE.defaultBlockState());
        assertState(result, new BlockPos(1, 66, 0),
                Blocks.POLISHED_ANDESITE.defaultBlockState());
    }

    @Test
    void wallGateDoesNotCountExistingRoadBlockEntityOrFluidAsSolid() {
        MapWorld roadWorld = new MapWorld(64);
        roadWorld.states.put(
                new BlockPos(1, 65, 0),
                Blocks.STONE.defaultBlockState()
        );
        roadWorld.states.put(
                new BlockPos(1, 66, 0),
                Blocks.STONE.defaultBlockState()
        );
        BlockPlacementPlan roadResult = success(new RoadStructurePlanner()
                .addStructures(
                        surface(64, 1, 1),
                        roadWorld,
                        List.of(),
                        position -> position.equals(new BlockPos(1, 65, 0)),
                        1_000
                ));
        assertFalse(roadResult.positions().contains(new BlockPos(1, 64, 0)));

        MapWorld entityWorld = new MapWorld(64);
        entityWorld.states.put(
                new BlockPos(1, 65, 0),
                Blocks.STONE.defaultBlockState()
        );
        entityWorld.states.put(
                new BlockPos(1, 66, 0),
                Blocks.STONE.defaultBlockState()
        );
        entityWorld.blockEntities.add(new BlockPos(1, 66, 0));
        BlockPlacementPlan entityResult = success(new RoadStructurePlanner()
                .addStructures(surface(64, 1, 1), entityWorld, 1_000));
        assertFalse(entityResult.positions().contains(new BlockPos(1, 64, 0)));

        MapWorld fluidWorld = new MapWorld(64);
        fluidWorld.states.put(
                new BlockPos(1, 65, 0),
                Blocks.WATER.defaultBlockState()
        );
        fluidWorld.states.put(
                new BlockPos(1, 66, 0),
                Blocks.STONE.defaultBlockState()
        );
        BlockPlacementPlan fluidResult = success(new RoadStructurePlanner()
                .addStructures(surface(64, 1, 1), fluidWorld, 1_000));
        assertFalse(fluidResult.positions().contains(new BlockPos(1, 64, 0)));
    }

    @Test
    void wallDoesNotReplaceProtectedOrNonTerrainBase() {
        MapWorld protectedWorld = new MapWorld(64);
        protectedWorld.states.put(
                new BlockPos(1, 65, 0),
                Blocks.STONE.defaultBlockState()
        );
        protectedWorld.states.put(
                new BlockPos(1, 66, 0),
                Blocks.STONE.defaultBlockState()
        );
        BlockPlacementPlan protectedResult = success(new RoadStructurePlanner()
                .addStructures(
                        surface(64, 1, 1),
                        protectedWorld,
                        List.of(),
                        position -> position.equals(new BlockPos(1, 64, 0)),
                        1_000
                ));
        assertFalse(protectedResult.positions().contains(new BlockPos(1, 64, 0)));

        MapWorld nonTerrainWorld = new MapWorld(64);
        nonTerrainWorld.states.put(
                new BlockPos(1, 64, 0),
                Blocks.WHITE_CARPET.defaultBlockState()
        );
        nonTerrainWorld.states.put(
                new BlockPos(1, 65, 0),
                Blocks.STONE.defaultBlockState()
        );
        nonTerrainWorld.states.put(
                new BlockPos(1, 66, 0),
                Blocks.STONE.defaultBlockState()
        );
        BlockPlacementPlan nonTerrainResult = success(new RoadStructurePlanner()
                .addStructures(surface(64, 1, 1), nonTerrainWorld, 1_000));
        assertFalse(nonTerrainResult.positions().contains(new BlockPos(1, 64, 0)));
    }

    @Test
    void wallDoesNotReplaceFloatingTerrainAboveGap() {
        MapWorld airWorld = new MapWorld(64);
        airWorld.states.put(
                new BlockPos(1, 65, 0),
                Blocks.STONE.defaultBlockState()
        );
        airWorld.states.put(
                new BlockPos(1, 66, 0),
                Blocks.STONE.defaultBlockState()
        );
        airWorld.states.put(
                new BlockPos(1, 68, 0),
                Blocks.STONE.defaultBlockState()
        );
        BlockPlacementPlan airResult = success(new RoadStructurePlanner()
                .addStructures(surface(64, 1, 1), airWorld, 1_000));
        assertState(airResult, new BlockPos(1, 64, 0),
                Blocks.POLISHED_ANDESITE.defaultBlockState());
        assertState(airResult, new BlockPos(1, 65, 0),
                Blocks.POLISHED_ANDESITE.defaultBlockState());
        assertState(airResult, new BlockPos(1, 66, 0),
                Blocks.POLISHED_ANDESITE.defaultBlockState());
        assertFalse(airResult.positions().contains(new BlockPos(1, 68, 0)));

        MapWorld vegetationWorld = new MapWorld(64);
        vegetationWorld.states.put(
                new BlockPos(1, 65, 0),
                Blocks.STONE.defaultBlockState()
        );
        vegetationWorld.states.put(
                new BlockPos(1, 66, 0),
                Blocks.STONE.defaultBlockState()
        );
        vegetationWorld.states.put(
                new BlockPos(1, 67, 0),
                Blocks.TALL_GRASS.defaultBlockState()
        );
        vegetationWorld.states.put(
                new BlockPos(1, 68, 0),
                Blocks.STONE.defaultBlockState()
        );
        BlockPlacementPlan vegetationResult = success(new RoadStructurePlanner()
                .addStructures(surface(64, 1, 1), vegetationWorld, 1_000));
        assertState(vegetationResult, new BlockPos(1, 64, 0),
                Blocks.POLISHED_ANDESITE.defaultBlockState());
        assertState(vegetationResult, new BlockPos(1, 65, 0),
                Blocks.POLISHED_ANDESITE.defaultBlockState());
        assertState(vegetationResult, new BlockPos(1, 66, 0),
                Blocks.POLISHED_ANDESITE.defaultBlockState());
        assertState(vegetationResult, new BlockPos(1, 67, 0),
                Blocks.AIR.defaultBlockState());
        assertFalse(vegetationResult.positions().contains(new BlockPos(1, 68, 0)));
    }

    @Test
    void roadOnALedgeDoesNotSpillADeepEmbankmentOutsideItsFootprint() {
        MapWorld world = new MapWorld(59);
        world.states.put(
                new BlockPos(0, 63, 0),
                Blocks.GRASS_BLOCK.defaultBlockState()
        );

        BlockPlacementPlan result = success(new RoadStructurePlanner()
                .addStructures(surface(64, 1, 1), world, 2_000));

        assertFalse(result.blocks().stream().anyMatch(block ->
                !block.targetState().isAir() && (block.position().getX() != 0 || block.position().getZ() != 0)));
    }

    @Test
    void embankmentMeetsTheGroundWhereTheTerrainDropsBesideTheRoad() {
        var world = new MapWorld(50);
        for (int x = 0; x < 12; x++) {
            for (int z = 0; z < 3; z++) {
                world.states.put(new BlockPos(x, 62, z), Blocks.STONE.defaultBlockState());
            }
        }
        var plan = success(new RoadStructurePlanner().addStructures(surface(64, 3, 12), world, 20_000));

        assertBlock(plan, new BlockPos(5, 63, -1), Blocks.GRASS_BLOCK);
        for (int y = 51; y <= 62; y++) {
            assertBlock(plan, new BlockPos(5, y, -1), Blocks.DIRT);
        }
        assertFalse(plan.positions().contains(new BlockPos(5, 50, -1)));
    }

    @Test
    void sunkenConnectionCanOpenARailingOneBlockAboveItsFloor() {
        var floor = new BlockPos(1116, 82, 858);
        var world = new MapWorld(81);
        world.states.put(floor.above(), Blocks.SMOOTH_STONE_SLAB.defaultBlockState()
                .setValue(SlabBlock.TYPE, SlabType.DOUBLE));
        world.states.put(floor.above(2), Blocks.IRON_BARS.defaultBlockState());
        world.states.put(floor.above(3), Blocks.IRON_TRAPDOOR.defaultBlockState());
        var geometry = new StraightGeometry(new RoadPoint(1110.5, 82, 858.5), new RoadPoint(1122.5, 82, 858.5));
        var span = new RoadStructurePlanner.StructureSpan(geometry, 1, List.of(),
                RoadStructureSettings.BASIC.withSunkenRoad(true), null);
        var surface = BlockPlacementPlan.create(Level.OVERWORLD,
                List.of(new PlannedBlock(floor, Blocks.GRAY_CONCRETE.defaultBlockState())));
        var planner = new RoadStructurePlanner();

        var plan = success(planner.addStructures(surface, world, List.of(span), world.states::containsKey, 2000));
        for (int height = 1; height <= 3; height++) {
            assertBlock(plan, floor.above(height), Blocks.AIR);
        }

        world.states.remove(floor.above(2));
        world.states.remove(floor.above(3));
        assertEquals(new BlockPlanResult.Failure(BlockPlanFailureCode.EXCAVATION_OBSTRUCTED),
                planner.addStructures(surface, world, List.of(span), world.states::containsKey, 2000));
    }

    @Test
    void waterForcesADeckAndPillarsReachIntoTheSeabed() {
        MapWorld world = new MapWorld(55);
        for (int x = -2; x <= 26; x++) {
            for (int z = -2; z <= 4; z++) {
                for (int y = 56; y <= 64; y++) {
                    world.states.put(
                            new BlockPos(x, y, z),
                            Blocks.WATER.defaultBlockState()
                    );
                }
            }
        }

        BlockPlacementPlan result = success(new RoadStructurePlanner()
                .addStructures(
                        surface(66, 3, 25),
                        world,
                        new StraightGeometry(
                                new RoadPoint(0.5, 66.0, 1.5),
                                new RoadPoint(24.5, 66.0, 1.5)
                        ),
                        3,
                        position -> false,
                        20_000
                ));

        assertState(result, new BlockPos(0, 65, 0),
                Blocks.SMOOTH_STONE.defaultBlockState());
        assertState(result, new BlockPos(0, 65, 1),
                Blocks.COBBLESTONE.defaultBlockState());
        assertState(result, new BlockPos(0, 64, 1),
                Blocks.SMOOTH_STONE.defaultBlockState());
        assertFalse(result.positions().contains(new BlockPos(0, 64, 0)));
        assertState(result, new BlockPos(2, 60, 1),
                Blocks.STONE_BRICKS.defaultBlockState());
        assertState(result, new BlockPos(2, 55, 1),
                Blocks.STONE_BRICKS.defaultBlockState());
        assertFalse(result.blocks().stream().anyMatch(block ->
                block.targetState().is(Blocks.POLISHED_ANDESITE)));
    }

    @Test
    void referenceStyleViaductUsesFlaredPierAndConnectedBarriers() {
        MapWorld world = new MapWorld(0);
        BlockPlacementPlan result = success(new RoadStructurePlanner()
                .addStructures(
                        surface(9, 19, 25),
                        world,
                        new StraightGeometry(
                                new RoadPoint(0.5, 9.0, 9.5),
                                new RoadPoint(24.5, 9.0, 9.5)
                        ),
                        19,
                        position -> false,
                        20_000
                ));

        assertState(result, new BlockPos(12, 8, 0),
                Blocks.SMOOTH_STONE.defaultBlockState());
        assertState(result, new BlockPos(12, 8, 1),
                Blocks.COBBLESTONE.defaultBlockState());
        assertFalse(result.positions().contains(new BlockPos(12, 7, 0)));
        assertState(result, new BlockPos(12, 7, 1),
                Blocks.SMOOTH_STONE.defaultBlockState());
        assertState(result, new BlockPos(12, 10, -1),
                Blocks.IRON_BARS.defaultBlockState()
                        .setValue(CrossCollisionBlock.EAST, true)
                        .setValue(CrossCollisionBlock.WEST, true));
        assertState(result, new BlockPos(12, 11, -1),
                Blocks.IRON_TRAPDOOR.defaultBlockState());

        assertState(result, new BlockPos(2, 6, 4),
                Blocks.STONE_BRICKS.defaultBlockState());
        assertState(result, new BlockPos(2, 6, 14),
                Blocks.STONE_BRICKS.defaultBlockState());
        assertFalse(result.positions().contains(new BlockPos(2, 6, 3)));
        assertState(result, new BlockPos(2, 5, 6),
                Blocks.STONE_BRICKS.defaultBlockState());
        assertState(result, new BlockPos(2, 4, 8),
                Blocks.STONE_BRICKS.defaultBlockState());
        assertState(result, new BlockPos(2, 0, 7),
                Blocks.STONE_BRICKS.defaultBlockState());
        assertState(result, new BlockPos(22, 4, 10),
                Blocks.STONE_BRICKS.defaultBlockState());
    }

    @Test
    void retainingWallEdgesHaveSupportedRailingsButLowEmbankmentsDoNot() {
        for (int height : new int[]{5, 6, 8}) {
            StraightGeometry geometry = new StraightGeometry(
                    new RoadPoint(0.5, height, 1.5),
                    new RoadPoint(8.5, height, 1.5));
            BlockPlacementPlan slabs = BlockPlacementPlan.create(Level.OVERWORLD,
                    surface(height, 3, 9).blocks().stream()
                            .map(block -> new PlannedBlock(block.position(),
                                    Blocks.SMOOTH_STONE_SLAB.defaultBlockState()))
                            .toList());
            BlockPlacementPlan result = success(new RoadStructurePlanner().addStructures(
                    slabs, new MapWorld(0), geometry, 3, position -> false, 20_000));

            for (PlannedBlock slab : slabs.blocks()) {
                assertState(result, slab.position(), slab.targetState());
            }
            if (height == 5) {
                assertFalse(result.blocks().stream().anyMatch(block ->
                        block.targetState().is(Blocks.IRON_BARS)));
                continue;
            }
            for (int z : new int[]{-1, 3}) {
                assertState(result, new BlockPos(4, height - 1, z),
                        Blocks.SMOOTH_STONE.defaultBlockState());
                assertState(result, new BlockPos(4, height, z),
                        Blocks.SMOOTH_STONE.defaultBlockState());
                assertState(result, new BlockPos(4, height + 1, z),
                        Blocks.IRON_BARS.defaultBlockState()
                                .setValue(CrossCollisionBlock.EAST, true)
                                .setValue(CrossCollisionBlock.WEST, true));
                assertBlock(result, new BlockPos(4, height + 2, z), Blocks.IRON_TRAPDOOR);
            }
            assertState(result, new BlockPos(4, height - 1, 0),
                    Blocks.POLISHED_ANDESITE.defaultBlockState());
            assertFalse(result.positions().contains(new BlockPos(-1, height + 1, 1)));
            assertFalse(result.positions().contains(new BlockPos(9, height + 1, 1)));
        }
    }

    @Test
    void slabBridgeHasSolidOuterLedgeUnderEveryRailing() {
        BlockPlacementPlan slabs = BlockPlacementPlan.create(Level.OVERWORLD,
                surface(9, 3, 9).blocks().stream()
                        .map(block -> new PlannedBlock(block.position(),
                                Blocks.SMOOTH_STONE_SLAB.defaultBlockState()))
                        .toList());
        StraightGeometry geometry = new StraightGeometry(
                new RoadPoint(0.5, 9.0, 1.5),
                new RoadPoint(8.5, 9.0, 1.5));
        BlockPlacementPlan result = success(new RoadStructurePlanner().addStructures(
                slabs, new MapWorld(0), geometry, 3, position -> false, 20_000));

        for (PlannedBlock slab : slabs.blocks()) {
            assertState(result, slab.position(), slab.targetState());
            assertFalse(result.positions().contains(slab.position().above()));
        }
        for (int z : new int[]{-1, 3}) {
            for (int x = 0; x < 9; x++) {
                assertState(result, new BlockPos(x, 8, z),
                        Blocks.SMOOTH_STONE.defaultBlockState());
                assertState(result, new BlockPos(x, 9, z),
                        Blocks.SMOOTH_STONE.defaultBlockState());
                assertBlock(result, new BlockPos(x, 10, z), Blocks.IRON_BARS);
            }
        }
        MapWorld builtWorld = new MapWorld(0);
        result.blocks().forEach(block -> builtWorld.states.put(block.position(), block.targetState()));
        BlockPlacementPlan rebuilt = success(new RoadStructurePlanner().addStructures(
                slabs, builtWorld, geometry, 3, result.positions()::contains, 20_000));
        for (PlannedBlock block : result.blocks()) {
            if (block.targetState().is(Blocks.IRON_BARS)) {
                assertState(rebuilt, block.position(), block.targetState());
            }
        }
        assertInstanceOf(BlockPlanResult.Failure.class,
                new RoadStructurePlanner().addStructures(slabs, new MapWorld(0),
                        geometry, 3, position -> false, result.blocks().size() - 1));
    }

    @Test
    void wideReferenceStyleViaductUsesPairedPiersAndCrossbeam() {
        MapWorld world = new MapWorld(0);
        BlockPlacementPlan result = success(new RoadStructurePlanner()
                .addStructures(
                        surface(9, 27, 25),
                        world,
                        new StraightGeometry(
                                new RoadPoint(0.5, 9.0, 13.5),
                                new RoadPoint(24.5, 9.0, 13.5)
                        ),
                        27,
                        position -> false,
                        20_000
                ));

        assertState(result, new BlockPos(2, 6, 3),
                Blocks.STONE_BRICKS.defaultBlockState());
        assertState(result, new BlockPos(2, 6, 7),
                Blocks.STONE_BRICKS.defaultBlockState());
        assertFalse(result.positions().contains(new BlockPos(2, 6, 8)));
        assertFalse(result.positions().contains(new BlockPos(2, 6, 18)));
        assertState(result, new BlockPos(2, 6, 19),
                Blocks.STONE_BRICKS.defaultBlockState());
        assertState(result, new BlockPos(2, 6, 23),
                Blocks.STONE_BRICKS.defaultBlockState());
        assertState(result, new BlockPos(2, 4, 8),
                Blocks.STONE_BRICKS.defaultBlockState());
        assertState(result, new BlockPos(2, 4, 18),
                Blocks.STONE_BRICKS.defaultBlockState());
        assertState(result, new BlockPos(2, 3, 13),
                Blocks.STONE_BRICKS.defaultBlockState());
        assertFalse(result.positions().contains(new BlockPos(2, 2, 13)));
        assertState(result, new BlockPos(2, 0, 6),
                Blocks.STONE_BRICKS.defaultBlockState());
        assertState(result, new BlockPos(22, 0, 20),
                Blocks.STONE_BRICKS.defaultBlockState());
    }

    @Test
    void diagonalViaductBarriersFormUnbranchedEdgePaths() {
        MapWorld world = new MapWorld(0);
        StraightGeometry geometry = new StraightGeometry(
                new RoadPoint(0.5, 9.0, 0.5),
                new RoadPoint(12.5, 9.0, 6.5)
        );
        BlockPlacementPlan surface = success(new StraightRoadPlanner().plan(
                new StraightRoadPlanRequest(
                        Level.OVERWORLD,
                        geometry,
                        new ResolvedRoadSurface(
                                5,
                                Blocks.GRAY_CONCRETE.defaultBlockState()
                        )
                ),
                20_000,
                20_000
        ));
        BlockPlacementPlan result = success(new RoadStructurePlanner()
                .addStructures(
                        surface,
                        world,
                        geometry,
                        5,
                        position -> false,
                        20_000
                ));

        Set<BlockPos> barriers = result.blocks().stream()
                .filter(block -> block.targetState().is(Blocks.IRON_BARS))
                .map(PlannedBlock::position)
                .collect(java.util.stream.Collectors.toSet());
        assertFalse(barriers.isEmpty());
        for (BlockPos barrier : barriers) {
            assertState(result, barrier.below(), Blocks.SMOOTH_STONE.defaultBlockState());
            assertState(result, barrier.below(2), Blocks.SMOOTH_STONE.defaultBlockState());
        }
        assertTrue(barriers.stream().allMatch(position ->
                cardinalNeighborCount(position, barriers) <= 2));
    }

    @Test
    void crossingOpensBothRailingsAndRemovesOwnedBarrierBlocks() {
        MapWorld world = new MapWorld(0);
        Set<BlockPos> existingRoad = new java.util.HashSet<>();
        for (int z = -1; z <= 3; z++) {
            existingRoad.add(new BlockPos(4, 9, z));
        }
        for (int z : new int[]{0, 2}) {
            BlockPos barrier = new BlockPos(4, 10, z);
            BlockPos cap = barrier.above();
            existingRoad.add(barrier);
            existingRoad.add(cap);
            world.states.put(
                    barrier,
                    Blocks.IRON_BARS.defaultBlockState()
            );
            world.states.put(
                    cap,
                    Blocks.IRON_TRAPDOOR.defaultBlockState()
            );
        }
        StraightGeometry geometry = new StraightGeometry(
                new RoadPoint(0.5, 9.0, 1.5),
                new RoadPoint(8.5, 9.0, 1.5)
        );
        BlockPlacementPlan result = success(new RoadStructurePlanner()
                .addStructures(
                        surface(9, 3, 9),
                        world,
                        geometry,
                        3,
                        existingRoad::contains,
                        20_000
                ));

        assertState(result, new BlockPos(4, 10, 0),
                Blocks.AIR.defaultBlockState());
        assertState(result, new BlockPos(4, 11, 0),
                Blocks.AIR.defaultBlockState());
        assertState(result, new BlockPos(4, 10, 2),
                Blocks.AIR.defaultBlockState());
        assertState(result, new BlockPos(4, 11, 2),
                Blocks.AIR.defaultBlockState());
        assertState(result, new BlockPos(3, 10, -1),
                Blocks.IRON_BARS.defaultBlockState()
                        .setValue(CrossCollisionBlock.EAST, false)
                        .setValue(CrossCollisionBlock.WEST, true));
    }

    @Test
    void geometrylessContinuationDoesNotFenceAcrossTheRoadEnd() {
        MapWorld world = new MapWorld(0);
        Set<BlockPos> existingRoad = Set.of(
                new BlockPos(-1, 9, 0),
                new BlockPos(-1, 9, 1),
                new BlockPos(-1, 9, 2)
        );
        BlockPlacementPlan result = success(new RoadStructurePlanner()
                .addStructures(
                        surface(9, 3, 3),
                        world,
                        List.of(),
                        existingRoad::contains,
                        20_000
                ));

        assertFalse(result.positions().contains(new BlockPos(0, 10, 1)));
        assertBlock(result, new BlockPos(0, 10, -1), Blocks.IRON_BARS);
    }

    @Test
    void ownedSupportBlocksDoNotTurnAnElevatedNodeIntoAnEmbankment() {
        MapWorld world = new MapWorld(0);
        Set<BlockPos> ownedSupports = new java.util.HashSet<>();
        for (int x = 0; x < 3; x++) {
            for (int z = 0; z < 3; z++) {
                for (int y = 1; y <= 7; y++) {
                    BlockPos position = new BlockPos(x, y, z);
                    ownedSupports.add(position);
                    world.states.put(
                            position,
                            Blocks.DIRT.defaultBlockState()
                    );
                }
            }
        }

        BlockPlacementPlan result = success(new RoadStructurePlanner()
                .addStructures(
                        surface(9, 3, 3),
                        world,
                        List.of(),
                        ownedSupports::contains,
                        20_000
                ));

        assertState(result, new BlockPos(1, 8, 1),
                Blocks.COBBLESTONE.defaultBlockState());
        assertState(result, new BlockPos(1, 7, 1),
                Blocks.SMOOTH_STONE.defaultBlockState());
        assertFalse(result.blocks().stream().anyMatch(block ->
                block.targetState().is(Blocks.DIRT)
                        || block.targetState().is(Blocks.GRASS_BLOCK)));
    }

    @Test
    void raisedRoadUsesLocalTerrainHeightEvenNearADeck() {
        MapWorld world = new MapWorld(0);
        for (int x = 0; x < 3; x++) {
            for (int z = 0; z < 3; z++) {
                for (int y = 1; y <= 6; y++) {
                    world.states.put(
                            new BlockPos(x, y, z),
                            Blocks.STONE.defaultBlockState()
                    );
                }
            }
        }
        StraightGeometry approach = new StraightGeometry(
                new RoadPoint(0.5, 9.0, 1.5),
                new RoadPoint(20.5, 9.0, 1.5)
        );

        BlockPlacementPlan result = success(new RoadStructurePlanner()
                .addStructures(
                        surface(9, 3, 3),
                        world,
                        List.of(new RoadStructurePlanner.StructureSpan(
                                approach,
                                3
                        )),
                        position -> false,
                        20_000
                ));

        assertBlock(result, new BlockPos(1, 8, 1), Blocks.DIRT);
        assertBlock(result, new BlockPos(1, 7, 1), Blocks.DIRT);
        assertFalse(result.positions().contains(new BlockPos(1, 6, 1)));
    }

    @Test
    void gradeSeparatedRoadBelowForcesADeckWithoutAColumnThroughIt() {
        MapWorld world = new MapWorld(Integer.MIN_VALUE);
        BlockPos crossedRoad = new BlockPos(0, 64, 0);
        world.states.put(
                crossedRoad,
                Blocks.GRAY_CONCRETE.defaultBlockState()
        );
        BlockPlacementPlan result = success(new RoadStructurePlanner()
                .addStructures(
                        surface(71, 1, 1),
                        world,
                        null,
                        1,
                        crossedRoad::equals,
                        1_000
                ));

        assertState(result, new BlockPos(0, 70, 0),
                Blocks.SMOOTH_STONE.defaultBlockState());
        assertFalse(result.positions().contains(new BlockPos(0, 69, 0)));
        assertFalse(result.positions().contains(crossedRoad));
    }

    @Test
    void basicAndSolidBaseRoadsBridgeAProtectedCrossingAndAnUnsupportedColumn() {
        int roadY = 73;
        var crossing = new BlockPos(3, 64, 1);
        var unsupported = new BlockPos(5, roadY, 1);
        MapWorld world = new MapWorld(Integer.MIN_VALUE);
        for (int x = 0; x < 8; x++) {
            for (int z = 0; z < 3; z++) {
                world.states.put(new BlockPos(x, roadY - 3, z), Blocks.STONE.defaultBlockState());
            }
        }
        world.states.remove(new BlockPos(crossing.getX(), roadY - 3, crossing.getZ()));
        world.states.remove(unsupported.below(3));
        world.states.put(crossing, Blocks.GRAY_CONCRETE.defaultBlockState());
        var geometry = new StraightGeometry(new RoadPoint(0.5, roadY, 1.5), new RoadPoint(7.5, roadY, 1.5));
        var planner = new RoadStructurePlanner();

        for (var settings : List.of(RoadStructureSettings.BASIC,
                new RoadStructureSettings(RoadStructureSettings.Type.SOLID_BASE, false,
                        RoadStructureSettings.QuaySide.NONE))) {
            var span = new RoadStructurePlanner.StructureSpan(geometry, 3, List.of(), settings, null);
            var built = success(planner.addStructures(surface(roadY, 3, 8), world, List.of(span),
                    crossing::equals, 10_000));
            assertBlock(built, new BlockPos(crossing.getX(), roadY - 1, crossing.getZ()), Blocks.COBBLESTONE);
            assertBlock(built, unsupported.below(), Blocks.COBBLESTONE);
            assertTrue(built.blocks().stream().noneMatch(block -> block.position().getX() == crossing.getX()
                    && block.position().getZ() == crossing.getZ()
                    && block.position().getY() <= crossing.getY() + RoadOverpassPlanner.MINIMUM_FREE_HEIGHT));
            assertBlock(built, new BlockPos(0, roadY - 1, 1),
                    settings.type() == RoadStructureSettings.Type.BASIC ? Blocks.DIRT : Blocks.GRAY_CONCRETE);
        }
    }

    @Test
    void removesTheCapWhenTheNewSurfaceReplacesTheExistingRailingBars() {
        var world = new MapWorld(80);
        BlockPos floor = new BlockPos(0, 82, 0);
        BlockPos cap = floor.above();
        BlockPos adjacentRail = floor.north();
        for (BlockPos rail : List.of(floor, adjacentRail)) {
            world.states.put(rail.below(), Blocks.SMOOTH_STONE.defaultBlockState());
            world.states.put(rail, Blocks.IRON_BARS.defaultBlockState());
            world.states.put(rail.above(), Blocks.IRON_TRAPDOOR.defaultBlockState());
        }
        var owned = Set.copyOf(world.states.keySet());
        var geometry = new StraightGeometry(new RoadPoint(0.5, 82, 0.5), new RoadPoint(4.5, 82, 0.5));
        var span = new RoadStructurePlanner.StructureSpan(geometry, 1, List.of(), RoadStructureSettings.BASIC, null);
        var planner = new RoadStructurePlanner();
        var built = success(planner.addStructures(surface(82, 1, 5), world, List.of(span), owned::contains, 1000));
        assertBlock(built, floor, Blocks.GRAY_CONCRETE);
        assertBlock(built, cap, Blocks.AIR);
        assertFalse(built.positions().contains(adjacentRail.above()));

        world.states.put(floor, Blocks.GRAY_CONCRETE.defaultBlockState());
        assertEquals(new BlockPlanResult.Failure(BlockPlanFailureCode.EXCAVATION_OBSTRUCTED),
                planner.addStructures(surface(82, 1, 5), world, List.of(span), owned::contains, 1000));
    }

    @Test
    void basicRoadDoesNotObstructAnExistingRoadWhenTheNewSurfaceIsTooLow() {
        int roadY = 69;
        var crossing = new BlockPos(2, 64, 1);
        MapWorld world = new MapWorld(63);
        world.states.put(crossing, Blocks.GRAY_CONCRETE.defaultBlockState());
        var geometry = new StraightGeometry(new RoadPoint(0.5, roadY, 1.5), new RoadPoint(4.5, roadY, 1.5));
        var span = new RoadStructurePlanner.StructureSpan(geometry, 3, List.of(), RoadStructureSettings.BASIC, null);

        assertEquals(new BlockPlanResult.Failure(BlockPlanFailureCode.EXCAVATION_OBSTRUCTED),
                new RoadStructurePlanner().addStructures(surface(roadY, 3, 5), world, List.of(span),
                        crossing::equals, 10_000));
    }

    @Test
    void replacementTransitionClearanceKeepsTheNewRoadSurface() {
        var world = new MapWorld(63);
        var limits = new ConstructionLimits(512, 10_000);
        var pavement = MinecraftIds.id("minecraft", "gray_concrete");
        var replacement = lampSegment(List.of(new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 3, pavement)),
                new StraightGeometry(new RoadPoint(0.5, 64, 0.5), new RoadPoint(20.5, 64, 0.5)),
                RoadStructureSettings.BASIC.withStreetLamps(false));
        BlockPos pavementPosition = new BlockPos(4, 64, 0);
        world.states.put(pavementPosition, Blocks.OAK_LEAVES.defaultBlockState());
        var planned = new RoadMaterializationPlanner().planRoadsForJunctions(
                Level.OVERWORLD, List.of(replacement), world, pos -> false, limits);
        assertBlock(success(planned.result()), pavementPosition, Blocks.GRAY_CONCRETE);
        var transitionSurface = BlockPlacementPlan.create(Level.OVERWORLD, List.of(
                new PlannedBlock(pavementPosition.offset(0, 0, 2), Blocks.GRAY_CONCRETE.defaultBlockState())));
        var node = new com.cookiecraftmods.roadbuilder.network.RoadNode(
                replacement.startNodeId(), replacement.referenceGeometry().start());
        var preparer = new RoadTransitionPlanPreparer();
        var unprotected = success(preparer.complete(transitionSurface, node, List.of(replacement),
                world, pos -> false, limits));
        assertBlock(unprotected, pavementPosition, Blocks.AIR);
        var protectedTransition = success(preparer.complete(transitionSurface, node, List.of(replacement),
                world, planned.protectedPositions()::contains, limits));
        assertFalse(protectedTransition.positions().contains(pavementPosition));
    }

    @Test
    void lowerRoadRelocatesTheExistingPierAndKeepsItOwnedByTheViaduct() {
        var world = new MapWorld(64);
        var limits = new ConstructionLimits(512, 100_000);
        var ledger = new PlacementOwnershipLedger(Level.OVERWORLD);
        var builder = new RoadMaterializationPlanner();
        var committer = new BlockPlanCommitter();
        var pavement = MinecraftIds.id("minecraft", "gray_concrete");
        var viaduct = new RoadStructureSettings(RoadStructureSettings.Type.VIADUCT, false,
                RoadStructureSettings.QuaySide.NONE, false);
        var upper = lampSegment(List.of(new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 7, pavement)),
                new StraightGeometry(new RoadPoint(0.5, 76, 0.5), new RoadPoint(44.5, 76, 0.5)), viaduct);
        var upperOwner = RoadMaterializationOwner.segment(upper.id());
        var upperId = committer.nextOperationId();
        var upperPlan = success(builder.plan(Level.OVERWORLD, List.of(upper), world, pos -> false, limits));
        assertInstanceOf(PlacementCommitResult.Success.class,
                committer.commit(upperId, upperOwner, upperPlan, world, ledger));
        var snapshot = new RoadGraphSnapshot(Level.OVERWORLD, 1, Map.of(), Map.of(),
                Map.of(upper.id(), upper), Map.of(), Map.of());
        var view = MaterializationRebuildWorld.forRoadConstruction(world, ledger, List.of(), snapshot)
                .withPierRelocation();

        var lower = lampSegment(List.of(new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 3, pavement)),
                new StraightGeometry(new RoadPoint(22.5, 66, -13.5), new RoadPoint(22.5, 66, 14.5)),
                RoadStructureSettings.BASIC.withStreetLamps(false));
        BlockPos crossing = new BlockPos(22, 66, 0);
        assertTrue(world.blockState(crossing).is(Blocks.STONE_BRICKS));
        var planned = builder.planRoadsForJunctions(Level.OVERWORLD, List.of(lower),
                view, view::isMaterializedRoadPosition, limits);
        var relocation = planned.relocatePiers(success(planned.result()), limits);
        var plan = success(relocation.result());
        assertEquals(1, relocation.patches().size());
        var patch = relocation.patches().get(0);
        assertEquals(upperId, patch.operationId());
        assertTrue(patch.removedPositions().contains(crossing));
        assertFalse(patch.positions().stream().anyMatch(pos ->
                Math.abs(pos.getX() - crossing.getX()) <= 1 && pos.getY() >= 66 && pos.getY() <= 71));
        assertBlock(plan, crossing, Blocks.GRAY_CONCRETE);
        assertBlock(plan, crossing.above(), Blocks.AIR);

        var lowerId = committer.nextOperationId();
        var lowerOwner = RoadMaterializationOwner.segment(lower.id());
        assertInstanceOf(PlacementCommitResult.Success.class, committer.commit(lowerId, plan, world, ledger));
        ledger.publishNetworkRepartitions(List.of(new OperationMaterializationRepartition(lowerId, List.of(
                new MaterializationPartition(lowerId, lowerOwner, success(planned.result()).positions()), patch))));
        assertTrue(ledger.operation(upperOwner).orElseThrow().positions().containsAll(patch.positions()));
        assertFalse(ledger.operation(upperOwner).orElseThrow().positions().contains(crossing));
        assertTrue(ledger.operation(lowerOwner).orElseThrow().positions().contains(crossing));
    }

    @Test
    void aProposedApproachDoesNotMakeTheTerrainBelowLookLikeAnExistingRoad() {
        var world = new MapWorld(77);
        var ground = new BlockPos(0, 77, 0);
        var surface = ground.above(4);
        var ledger = new PlacementOwnershipLedger(Level.OVERWORLD);
        var view = MaterializationRebuildWorld.forRoadConstruction(world, ledger, List.of());
        var result = RoadStructurePlanner.groundBelow(surface, view, ground::equals, new HashMap<>());
        assertEquals(ground, result.position());
        assertFalse(result.roadSurface());

        var committer = new BlockPlanCommitter();
        var plan = BlockPlacementPlan.create(Level.OVERWORLD,
                List.of(new PlannedBlock(ground, Blocks.GRAY_CONCRETE.defaultBlockState())));
        assertInstanceOf(PlacementCommitResult.Success.class, committer.commit(
                committer.nextOperationId(), RoadMaterializationOwner.segment(RoadSegmentId.create()),
                plan, world, ledger));
        assertTrue(RoadStructurePlanner.groundBelow(surface, view, ground::equals, new HashMap<>()).roadSurface());
    }

    @Test
    void updatingAnExistingJunctionKeepsItsOwnHistoryForDemolition() {
        var world = new MapWorld(64);
        var ledger = new PlacementOwnershipLedger(Level.OVERWORLD);
        var committer = new BlockPlanCommitter();
        var limits = new ConstructionLimits(512, 10_000);
        var segment = lampSegment(List.of(new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 3,
                        MinecraftIds.id("minecraft", "gray_concrete"))),
                new StraightGeometry(new RoadPoint(0.5, 65, 0.5), new RoadPoint(16.5, 65, 0.5)),
                RoadStructureSettings.BASIC);
        var oldJunctionId = committer.nextOperationId();
        var node = segment.endNodeId();
        var junctionOwner = RoadMaterializationOwner.node(node);
        var obsolete = new BlockPos(17, 65, 7);
        var kept = obsolete.north();
        var added = kept.north();
        var stone = Blocks.STONE.defaultBlockState();
        var pavement = Blocks.GRAY_CONCRETE.defaultBlockState();
        var oldPlan = BlockPlacementPlan.create(Level.OVERWORLD,
                List.of(new PlannedBlock(kept, stone), new PlannedBlock(obsolete, stone)));
        assertInstanceOf(PlacementCommitResult.Success.class,
                committer.commit(oldJunctionId, junctionOwner, oldPlan, world, ledger));
        var oldOperation = ledger.operation(junctionOwner).orElseThrow();

        var junctionPlan = BlockPlacementPlan.create(Level.OVERWORLD,
                List.of(new PlannedBlock(kept, pavement), new PlannedBlock(added, pavement)));
        var road = new BlockPos(7, 65, 0);
        var overlay = BlockPlacementPlan.create(Level.OVERWORLD,
                List.of(new PlannedBlock(road, pavement), new PlannedBlock(kept, pavement),
                        new PlannedBlock(added, pavement)));
        var overlayId = committer.nextOperationId();
        assertInstanceOf(PlacementCommitResult.Success.class, committer.commit(overlayId, overlay, world, ledger));
        var retained = PlacementOperation.create(overlayId, Level.OVERWORLD, List.of(road, kept, added));
        var repartition = new RoadMaterializationRepartitioner(limits).prepare(retained, List.of(segment),
                Level.OVERWORLD, Map.of(node, junctionPlan), Map.of(node, oldOperation));
        ledger.publishNetworkRepartitions(List.of(repartition));

        assertEquals(stone, world.blockState(obsolete));
        assertEquals(Set.of(kept, added, obsolete), Set.copyOf(ledger.operation(junctionOwner).orElseThrow().positions()));
        assertEquals(List.of(road), ledger.operation(RoadMaterializationOwner.segment(segment.id())).orElseThrow().positions());
        assertInstanceOf(PlacementRemovalResult.Success.class,
                new PlacementRemovalService().remove(oldJunctionId, RemovalMode.SAFE, world, ledger));
        assertTrue(world.blockState(kept).isAir());
        assertTrue(world.blockState(added).isAir());
        assertTrue(world.blockState(obsolete).isAir());
        assertTrue(ledger.stack(obsolete).isEmpty());
        assertTrue(ledger.stack(kept).isEmpty());
        assertTrue(ledger.stack(added).isEmpty());
        assertEquals(pavement, world.blockState(road));
    }

    @Test
    void solidBaseOutsideTheRasterizedSurfaceDoesNotCountAsALowerRoad() {
        var world = new MapWorld(63);
        var base = new BlockPos(10, 66, 4);
        var pavement = Blocks.GRAY_CONCRETE.defaultBlockState();
        var cap = Blocks.POLISHED_ANDESITE.defaultBlockState();
        var solidBase = new RoadStructureSettings(RoadStructureSettings.Type.SOLID_BASE, false,
                RoadStructureSettings.QuaySide.NONE);
        var upper = lampSegment(List.of(new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 3,
                        MinecraftIds.id("minecraft", "gray_concrete"))),
                new StraightGeometry(new RoadPoint(0.5, 69, 0.5), new RoadPoint(22.5, 69, 0.5)), solidBase);
        var ledger = new PlacementOwnershipLedger(Level.OVERWORLD);
        var committer = new BlockPlanCommitter();
        assertInstanceOf(PlacementCommitResult.Success.class, committer.commit(
                committer.nextOperationId(), RoadMaterializationOwner.segment(upper.id()),
                BlockPlacementPlan.create(Level.OVERWORLD, List.of(new PlannedBlock(base, pavement),
                        new PlannedBlock(base.above(), cap))), world, ledger));
        var snapshot = new RoadGraphSnapshot(Level.OVERWORLD, 1, Map.of(), Map.of(),
                Map.of(upper.id(), upper), Map.of(), Map.of());
        var view = MaterializationRebuildWorld.forRoadConstruction(world, ledger, List.of(), snapshot);
        assertFalse(view.hasKnownRoadSurface(base));
        assertTrue(view.isSolidBaseFoundation(base));
        assertFalse(view.isSolidBaseFoundation(base.above()));
        assertFalse(RoadStructurePlanner.groundBelow(base.above(), view, view::isMaterializedRoadPosition,
                new HashMap<>()).roadSurface());
    }

    @Test
    void quayOverVoidDoesNotCreateALowerRoadAtTheOuterRailing() {
        var world = new MapWorld(-64);
        var limits = ConstructionLimits.defaults();
        var quay = new RoadStructureSettings(RoadStructureSettings.Type.BASIC, false,
                RoadStructureSettings.QuaySide.LEFT, false);
        var host = lampSegment(List.of(new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 3,
                        MinecraftIds.id("minecraft", "gray_concrete"))),
                new StraightGeometry(new RoadPoint(0.5, 129, 1.5), new RoadPoint(22.5, 129, 1.5)), quay);
        var hostPlan = success(new RoadMaterializationPlanner().plan(Level.OVERWORLD, List.of(host),
                world, position -> false, limits));
        var cap = new BlockPos(10, 131, -1);
        assertBlock(hostPlan, cap, Blocks.IRON_TRAPDOOR);
        var ledger = new PlacementOwnershipLedger(Level.OVERWORLD);
        var committer = new BlockPlanCommitter();
        assertInstanceOf(PlacementCommitResult.Success.class, committer.commit(committer.nextOperationId(),
                RoadMaterializationOwner.segment(host.id()), hostPlan, world, ledger));
        var snapshot = new RoadGraphSnapshot(Level.OVERWORLD, 1, Map.of(), Map.of(),
                Map.of(host.id(), host), Map.of(), Map.of());
        var view = MaterializationRebuildWorld.forRoadConstruction(world, ledger, List.of(), snapshot);
        var floor = cap.above(3);
        var geometry = new StraightGeometry(new RoadPoint(9.5, 134, -0.5), new RoadPoint(11.5, 134, -0.5));
        var surface = BlockPlacementPlan.create(Level.OVERWORLD,
                List.of(new PlannedBlock(floor, Blocks.GRAY_CONCRETE.defaultBlockState())));
        var plan = success(new RoadStructurePlanner().addStructures(surface, view,
                List.of(new RoadStructurePlanner.StructureSpan(geometry, 1, List.of(), RoadStructureSettings.BASIC, null)),
                view::isMaterializedRoadPosition, limits.maximumAffectedBlocks()));
        assertBlock(plan, floor, Blocks.GRAY_CONCRETE);
        assertFalse(plan.positions().contains(cap));
        assertFalse(plan.positions().contains(cap.below()));
    }

    @Test
    void anApproachCanUseAQuayWallAsSupportWithoutReducingClearanceOverPavement() {
        var world = new MapWorld(63);
        var limits = ConstructionLimits.defaults();
        var quay = new RoadStructureSettings(RoadStructureSettings.Type.BASIC, false,
                RoadStructureSettings.QuaySide.LEFT, false);
        var bands = List.of(new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 3,
                MinecraftIds.id("minecraft", "polished_andesite")));
        var host = lampSegment(bands, new StraightGeometry(
                new RoadPoint(0.5, 70, 0.5), new RoadPoint(22.5, 70, 0.5)), quay);
        var hostSurface = success(new StraightRoadSegmentMaterializer().plan(Level.OVERWORLD, host, limits));
        var pavement = hostSurface.positions().stream()
                .filter(pos -> pos.getX() == 10 && pos.getZ() == 0).findFirst().orElseThrow();
        var wall = pavement.north(2).below();
        var andesite = Blocks.POLISHED_ANDESITE.defaultBlockState();
        var hostPlan = BlockPlacementPlan.create(Level.OVERWORLD, List.of(
                new PlannedBlock(pavement, andesite), new PlannedBlock(wall, andesite)));
        var ledger = new PlacementOwnershipLedger(Level.OVERWORLD);
        var committer = new BlockPlanCommitter();
        var owner = RoadMaterializationOwner.segment(host.id());
        assertInstanceOf(PlacementCommitResult.Success.class,
                committer.commit(committer.nextOperationId(), owner, hostPlan, world, ledger));
        var snapshot = new RoadGraphSnapshot(Level.OVERWORLD, 1, Map.of(), Map.of(),
                Map.of(host.id(), host), Map.of(), Map.of());
        var view = MaterializationRebuildWorld.forRoadConstruction(world, ledger, List.of(), snapshot);

        assertTrue(view.isMaterializedRoadPosition(wall), "ownership still protects the quay wall");
        var approaches = List.of(wall.above(3), pavement.above(3));
        var planner = new RoadStructurePlanner();
        for (BlockPos floor : approaches) {
            var geometry = new StraightGeometry(new RoadPoint(9.5, floor.getY(), floor.getZ() + 0.5),
                    new RoadPoint(11.5, floor.getY(), floor.getZ() + 0.5));
            var surface = BlockPlacementPlan.create(Level.OVERWORLD,
                    List.of(new PlannedBlock(floor, Blocks.GRAY_CONCRETE.defaultBlockState())));
            var result = planner.addStructures(surface, view, List.of(new RoadStructurePlanner.StructureSpan(
                    geometry, 1, List.of(), RoadStructureSettings.BASIC, null)),
                    view::isMaterializedRoadPosition, limits.maximumAffectedBlocks());
            if (floor.equals(wall.above(3))) {
                var plan = success(result);
                assertBlock(plan, floor, Blocks.GRAY_CONCRETE);
                assertFalse(plan.positions().contains(wall));
            } else {
                assertEquals(new BlockPlanResult.Failure(BlockPlanFailureCode.EXCAVATION_OBSTRUCTED), result);
            }
        }
    }

    @Test
    void aLowerJunctionApproachKeepsTheSupportedShoulderOfTheConnectedRoad() {
        var world = new MapWorld(63);
        var pavement = Blocks.GRAY_CONCRETE.defaultBlockState();
        var upper = lampSegment(List.of(new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 7,
                        MinecraftIds.id("minecraft", "gray_concrete"))),
                new StraightGeometry(new RoadPoint(-20.5, 65, 0.5), new RoadPoint(0.5, 65, 0.5)),
                RoadStructureSettings.BASIC);
        var shoulder = new BlockPos(-5, 65, 3);
        var floor = shoulder.below();
        var ledger = new PlacementOwnershipLedger(Level.OVERWORLD);
        var committer = new BlockPlanCommitter();
        assertInstanceOf(PlacementCommitResult.Success.class, committer.commit(
                committer.nextOperationId(), RoadMaterializationOwner.segment(upper.id()),
                BlockPlacementPlan.create(Level.OVERWORLD, List.of(new PlannedBlock(shoulder, pavement),
                        new PlannedBlock(floor, Blocks.DIRT.defaultBlockState()))), world, ledger));
        var snapshot = new RoadGraphSnapshot(Level.OVERWORLD, 1, Map.of(), Map.of(),
                Map.of(upper.id(), upper), Map.of(), Map.of());
        var approach = RoadSegment.path(RoadSegmentId.create(), RoadId.create(), upper.endNodeId(), RoadNodeId.create(),
                new StraightGeometry(upper.referenceGeometry().end(), new RoadPoint(-5.5, 64, 15.5)),
                upper.presetId(), upper.presetRevision(), upper.presetSnapshot(),
                upper.trafficHandedness(), List.of(RoadLaneId.create()));
        var worldView = MaterializationRebuildWorld.forRoadConstruction(world, ledger, List.of(), snapshot);
        var plan = BlockPlacementPlan.create(Level.OVERWORLD, List.of(new PlannedBlock(floor, pavement)));
        var planner = new SunkenRoadPlanner();
        assertInstanceOf(BlockPlanResult.Failure.class, planner.excavate(plan, Set.of(floor), worldView,
                worldView::isMaterializedRoadPosition, 100));

        var junctionView = worldView.withJunctionPlanning(List.of(approach), List.of());
        var connected = success(planner.excavate(plan, Set.of(floor), junctionView,
                junctionView::isMaterializedRoadPosition, 100));
        assertFalse(connected.positions().contains(shoulder));
    }

    @Test
    void rebuildingThroughLegacyJunctionSurfaceDoesNotRestoreItOnTheNextDemolition() {
        var world = new MapWorld(63);
        var ledger = new PlacementOwnershipLedger(Level.OVERWORLD);
        var committer = new BlockPlanCommitter();
        var pavement = Blocks.GRAY_CONCRETE.defaultBlockState();
        var median = Blocks.PODZOL.defaultBlockState();
        var railing = Blocks.SMOOTH_STONE.defaultBlockState();
        var eastbound = lampSegment(List.of(
                        new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 3, MinecraftIds.id("minecraft", "gray_concrete")),
                        new RoadSurfaceBand(RoadSurfaceRole.GRASS_MEDIAN, 1, MinecraftIds.id("minecraft", "podzol")),
                        new RoadSurfaceBand(RoadSurfaceRole.RAILING, 1, MinecraftIds.id("minecraft", "smooth_stone"))),
                new StraightGeometry(new RoadPoint(-24.5, 65, 0.5), new RoadPoint(0.5, 65, 0.5)),
                RoadStructureSettings.BASIC);
        var junctionId = eastbound.endNodeId();
        var northbound = RoadSegment.path(RoadSegmentId.create(), RoadId.create(), junctionId, RoadNodeId.create(),
                new StraightGeometry(new RoadPoint(0.5, 65, 0.5), new RoadPoint(0.5, 65, -24.5)),
                eastbound.presetId(), eastbound.presetRevision(), eastbound.presetSnapshot(),
                eastbound.trafficHandedness(), List.of(RoadLaneId.create()));
        var snapshot = new RoadGraphSnapshot(Level.OVERWORLD, 1, Map.of(),
                Map.of(junctionId, new com.cookiecraftmods.roadbuilder.network.RoadNode(
                        junctionId, eastbound.referenceGeometry().end())),
                Map.of(eastbound.id(), eastbound, northbound.id(), northbound), Map.of(), Map.of());
        var liveRoad = new BlockPos(-12, 65, 0);
        var leftover = new BlockPos(12, 65, 12);
        var otherLeftover = leftover.south();
        var roadOwner = RoadMaterializationOwner.segment(eastbound.id());
        assertInstanceOf(PlacementCommitResult.Success.class, committer.commit(
                committer.nextOperationId(), roadOwner, BlockPlacementPlan.create(Level.OVERWORLD,
                        List.of(new PlannedBlock(liveRoad, pavement), new PlannedBlock(leftover, median),
                                new PlannedBlock(otherLeftover, railing))),
                world, ledger));
        assertInstanceOf(PlacementCommitResult.Success.class, committer.commit(
                committer.nextOperationId(), RoadMaterializationOwner.node(junctionId),
                BlockPlacementPlan.create(Level.OVERWORLD, List.of(new PlannedBlock(BlockPos.ZERO.above(65), pavement))),
                world, ledger));
        var replacement = lampSegment(List.of(new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 3,
                        MinecraftIds.id("minecraft", "gray_concrete"))),
                new StraightGeometry(new RoadPoint(12.5, 64, 6.5), new RoadPoint(12.5, 64, 20.5)),
                RoadStructureSettings.BASIC);
        var mutation = new com.cookiecraftmods.roadbuilder.network.PreparedRoadNetworkMutation(1,
                new com.cookiecraftmods.roadbuilder.network.Road(replacement.roadId(), replacement.trafficHandedness()),
                true, List.of(), List.of(), List.of(replacement), List.of(), List.of());
        var view = MaterializationRebuildWorld.forRoadConstruction(world, ledger, List.of(), snapshot)
                .withJunctionPlanning(mutation);
        var replacementFloor = leftover.below();
        var plan = success(new SunkenRoadPlanner().excavate(BlockPlacementPlan.create(Level.OVERWORLD,
                List.of(new PlannedBlock(replacementFloor, pavement), new PlannedBlock(otherLeftover.below(), pavement))),
                Set.of(replacementFloor, otherLeftover.below()), view, view::isMaterializedRoadPosition, 100));
        assertBlock(plan, leftover, Blocks.AIR);
        assertBlock(plan, otherLeftover, Blocks.AIR);
        assertFalse(view.recoverLegacyJunctionSurface(liveRoad, pavement));
        var newId = committer.nextOperationId();
        assertInstanceOf(PlacementCommitResult.Success.class, committer.commit(newId, plan, world, ledger));
        var partitions = new ArrayList<>(view.releaseRecoveredSurface(plan, List.of()));
        assertEquals(1, partitions.size());
        assertTrue(partitions.get(0).positions().isEmpty());
        partitions.add(new MaterializationPartition(newId, RoadMaterializationOwner.segment(replacement.id()),
                plan.positions()));
        ledger.publishNetworkRepartitions(List.of(new OperationMaterializationRepartition(newId, partitions)));
        assertEquals(List.of(liveRoad), ledger.operation(roadOwner).orElseThrow().positions());
        assertInstanceOf(PlacementRemovalResult.Success.class,
                new PlacementRemovalService().remove(newId, RemovalMode.SAFE, world, ledger));
        assertTrue(world.blockState(leftover).isAir());
        assertTrue(ledger.stack(leftover).isEmpty());
        assertTrue(world.blockState(otherLeftover).isAir());
        assertTrue(ledger.stack(otherLeftover).isEmpty());
        assertEquals(pavement, world.blockState(liveRoad));
    }

    @Test
    void extendingAnOwnedSurfaceDistinguishesItsDeepSupportFromALowerRoad() {
        var surface = new BlockPos(582, 70, -172);
        var support = surface.below(3);
        var pavement = Blocks.SMOOTH_QUARTZ.defaultBlockState();
        var retainingWall = Blocks.POLISHED_ANDESITE.defaultBlockState();
        var air = Blocks.AIR.defaultBlockState();
        var world = new MapWorld(66);
        world.states.put(surface, pavement);
        world.states.put(support, retainingWall);
        var geometry = new StraightGeometry(new RoadPoint(582.5, 70, -171.5),
                new RoadPoint(588.5, 70, -171.5));
        var span = new RoadStructurePlanner.StructureSpan(geometry, 1, List.of(),
                RoadStructureSettings.BASIC, null);
        var plan = BlockPlacementPlan.create(Level.OVERWORLD, List.of(new PlannedBlock(surface, pavement)));
        var upperId = PlacementOperationId.create();
        var lowerId = PlacementOperationId.create();
        var upperOwner = RoadMaterializationOwner.segment(RoadSegmentId.create());
        var lowerOwner = RoadMaterializationOwner.segment(RoadSegmentId.create());
        var upperLayer = PositionChangeStack.of(new BlockChangeLayer(upperId, air, pavement));
        var planner = new RoadStructurePlanner();

        var connected = PlacementOwnershipLedger.restore(Level.OVERWORLD, Map.of(
                surface, upperLayer,
                support, PositionChangeStack.of(new BlockChangeLayer(upperId, air, retainingWall))),
                Map.of(upperId, upperOwner), () -> {});
        var sameSegment = new MaterializationRebuildWorld(world, connected, List.of());
        var built = success(planner.addStructures(plan, sameSegment, List.of(span),
                sameSegment::isMaterializedRoadPosition, 1_000));
        assertBlock(built, surface, Blocks.SMOOTH_QUARTZ);
        assertFalse(built.positions().contains(support));

        var separated = PlacementOwnershipLedger.restore(Level.OVERWORLD, Map.of(
                surface, upperLayer,
                support, PositionChangeStack.of(new BlockChangeLayer(lowerId, air, retainingWall))),
                Map.of(upperId, upperOwner, lowerId, lowerOwner), () -> {});
        var differentSegments = new MaterializationRebuildWorld(world, separated, List.of());
        assertEquals(new BlockPlanResult.Failure(BlockPlanFailureCode.EXCAVATION_OBSTRUCTED),
                planner.addStructures(plan, differentSegments, List.of(span),
                        differentSegments::isMaterializedRoadPosition, 1_000));
    }

    @Test
    void ownedEmbankmentDoesNotBlockAConnectionButSoilPavementDoes() {
        var floor = new BlockPos(806, 66, 485);
        var embankment = floor.below(2);
        var grass = Blocks.GRASS_BLOCK.defaultBlockState();
        var dirt = Blocks.DIRT.defaultBlockState();
        var world = new MapWorld(63);
        var start = RoadNodeId.create();
        var end = RoadNodeId.create();
        var segmentId = RoadSegmentId.create();
        var operation = PlacementOperationId.create();
        var oldGeometry = new StraightGeometry(new RoadPoint(799.5, 64, 485.5), new RoadPoint(813.5, 64, 485.5));
        var newGeometry = new StraightGeometry(new RoadPoint(806.5, 66, 481.5), new RoadPoint(806.5, 66, 489.5));
        var span = new RoadStructurePlanner.StructureSpan(newGeometry, 1, List.of(), RoadStructureSettings.BASIC, null);
        var surface = BlockPlacementPlan.create(Level.OVERWORLD,
                List.of(new PlannedBlock(floor, Blocks.GRAY_CONCRETE.defaultBlockState())));

        for (String pavement : List.of("gray_concrete", "grass_block", "dirt")) {
            var material = MinecraftIds.id("minecraft", pavement);
            var existing = RoadSegment.straight(segmentId, RoadId.create(), start, end, oldGeometry,
                    MinecraftIds.id("roadbuilder", "test_road"), 1, new RoadPresetSnapshot(3, material,
                            List.of(new LaneComponent(LaneType.VEHICLE, 3, 0, LaneTravelDirection.FORWARD))),
                    TrafficHandedness.RHT, List.of(RoadLaneId.create()));
            var snapshot = new RoadGraphSnapshot(Level.OVERWORLD, 1, Map.of(), Map.of(),
                    Map.of(segmentId, existing), Map.of(), Map.of());
            for (var owner : List.of(RoadMaterializationOwner.segment(segmentId), RoadMaterializationOwner.node(start))) {
                for (BlockState soil : List.of(grass, dirt)) {
                    world.states.put(embankment, soil);
                    var ledger = PlacementOwnershipLedger.restore(Level.OVERWORLD, Map.of(embankment,
                            PositionChangeStack.of(new BlockChangeLayer(operation, Blocks.AIR.defaultBlockState(), soil))),
                            Map.of(operation, owner), () -> {});
                    var view = new MaterializationRebuildWorld(world, ledger, List.of(), snapshot);
                    var nested = new MaterializationRebuildWorld(view, ledger, List.of());
                    assertTrue(ledger.stack(embankment).isPresent());
                    boolean isPavement = soil.equals(grass) ? pavement.equals("grass_block") : pavement.equals("dirt");
                    assertEquals(isPavement, nested.isMaterializedRoadPosition(embankment));
                    if (pavement.equals("gray_concrete")) {
                        var result = success(new RoadStructurePlanner().addStructures(surface, nested, List.of(span),
                                nested::isMaterializedRoadPosition, 1_000));
                        assertBlock(result, floor, Blocks.GRAY_CONCRETE);
                    } else if (isPavement && (soil.equals(grass)
                            || owner.type() == RoadMaterializationOwner.Type.SEGMENT)) {
                        assertEquals(new BlockPlanResult.Failure(BlockPlanFailureCode.EXCAVATION_OBSTRUCTED),
                                new RoadStructurePlanner().addStructures(surface, nested, List.of(span),
                                        nested::isMaterializedRoadPosition, 1_000));
                    }
                }
            }
        }
    }

    @Test
    void aSolidBaseSupportsTheApproachWithoutBecomingALowerRoad() {
        var floor = new BlockPos(999, 87, 906);
        var fill = floor.below(3);
        var pavement = Blocks.GRAY_CONCRETE.defaultBlockState();
        var world = new MapWorld(83);
        world.states.put(fill, pavement);
        var material = MinecraftIds.id("minecraft", "gray_concrete");
        var geometry = new StraightGeometry(new RoadPoint(993.5, 87, 906.5),
                new RoadPoint(1004.5, 87, 906.5));
        var segment = lampSegment(List.of(new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 3, material)),
                geometry, new RoadStructureSettings(RoadStructureSettings.Type.SOLID_BASE, false,
                        RoadStructureSettings.QuaySide.NONE));
        var graph = new RoadGraphSnapshot(Level.OVERWORLD, 1, Map.of(), Map.of(),
                Map.of(segment.id(), segment), Map.of(), Map.of());
        var operation = PlacementOperationId.create();
        var ledger = PlacementOwnershipLedger.restore(Level.OVERWORLD, Map.of(fill,
                PositionChangeStack.of(new BlockChangeLayer(operation, Blocks.AIR.defaultBlockState(), pavement))),
                Map.of(operation, RoadMaterializationOwner.segment(segment.id())), () -> {});
        var view = MaterializationRebuildWorld.forRoadConstruction(world, ledger, List.of(), graph);
        var surface = BlockPlacementPlan.create(Level.OVERWORLD, List.of(new PlannedBlock(floor, pavement)));
        var span = new RoadStructurePlanner.StructureSpan(
                geometry, 3, List.of(), RoadStructureSettings.BASIC, null);

        assertTrue(view.isMaterializedRoadPosition(fill));
        var plan = success(new RoadStructurePlanner().addStructures(surface, view, List.of(span),
                view::isMaterializedRoadPosition, 1000));
        assertBlock(plan, floor, Blocks.GRAY_CONCRETE);
        assertFalse(plan.positions().contains(fill));
    }

    @Test
    void connectionCanUseTheEmbankmentOfARoadWithAGrassMedian() {
        var surfaceY = 162;
        var floor = new BlockPos(48032, surfaceY, 18628);
        var fill = floor.below(2);
        var median = fill.north(2);
        var grass = Blocks.GRASS_BLOCK.defaultBlockState();
        var asphalt = MinecraftIds.id("minecraft", "gray_concrete");
        var world = new MapWorld(159);
        world.states.put(fill, grass);
        world.states.put(median, grass);
        var oldGeometry = new StraightGeometry(new RoadPoint(48025.5, surfaceY - 2, 18626.5),
                new RoadPoint(48040.5, surfaceY - 2, 18626.5));
        var segmentId = RoadSegmentId.create();
        var existing = RoadSegment.straight(segmentId, RoadId.create(), RoadNodeId.create(), RoadNodeId.create(),
                oldGeometry, MinecraftIds.id("roadbuilder", "grass_median"), 1,
                new RoadPresetSnapshot(3, asphalt,
                        List.of(new LaneComponent(LaneType.VEHICLE, 1, 1, LaneTravelDirection.FORWARD)),
                        List.of(new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 1, asphalt),
                                new RoadSurfaceBand(RoadSurfaceRole.GRASS_MEDIAN, 1,
                                        MinecraftIds.id("minecraft", "grass_block")),
                                new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 1, asphalt))),
                TrafficHandedness.RHT, List.of(RoadLaneId.create()));
        var snapshot = new RoadGraphSnapshot(Level.OVERWORLD, 1, Map.of(), Map.of(),
                Map.of(segmentId, existing), Map.of(), Map.of());
        var operation = PlacementOperationId.create();
        var layer = PositionChangeStack.of(new BlockChangeLayer(operation, Blocks.AIR.defaultBlockState(), grass));
        var ledger = PlacementOwnershipLedger.restore(Level.OVERWORLD, Map.of(fill, layer, median, layer),
                Map.of(operation, RoadMaterializationOwner.segment(segmentId)), () -> {});
        var view = MaterializationRebuildWorld.forRoadConstruction(world, ledger, List.of(), snapshot);
        assertTrue(view.isMaterializedRoadPosition(median));

        var newGeometry = new StraightGeometry(new RoadPoint(48029.5, surfaceY, 18628.5),
                new RoadPoint(48035.5, surfaceY, 18628.5));
        var span = new RoadStructurePlanner.StructureSpan(newGeometry, 1, List.of(), RoadStructureSettings.BASIC, null);
        var surface = BlockPlacementPlan.create(Level.OVERWORLD,
                List.of(new PlannedBlock(floor, Blocks.GRAY_CONCRETE.defaultBlockState())));
        var plan = success(new RoadStructurePlanner().addStructures(surface, view, List.of(span),
                view::isMaterializedRoadPosition, 1_000));
        assertBlock(plan, floor.below(), Blocks.DIRT);
        assertFalse(plan.positions().contains(fill));
    }

    @Test
    void retainingWallsAreLimitedToLongitudinalRoadSides() {
        MapWorld world = new MapWorld(59);
        BlockPos sideCut = new BlockPos(2, 66, -1);
        BlockPos frontCut = new BlockPos(-1, 66, 1);
        for (int y = 66;
                y <= 66 + RoadTunnelPlanner.FREE_HEIGHT + 1;
                y++) {
            world.states.put(
                    new BlockPos(sideCut.getX(), y, sideCut.getZ()),
                    Blocks.STONE.defaultBlockState()
            );
        }
        world.states.put(frontCut, Blocks.STONE.defaultBlockState());

        BlockPlacementPlan result = success(new RoadStructurePlanner()
                .addStructures(
                        surface(66, 3, 5),
                        world,
                        new StraightGeometry(
                                new RoadPoint(0.5, 66.0, 1.5),
                                new RoadPoint(4.5, 66.0, 1.5)
                        ),
                        3,
                        position -> false,
                        10_000
                ));

        assertState(result, new BlockPos(2, 65, 0),
                Blocks.POLISHED_ANDESITE.defaultBlockState());
        assertState(result, new BlockPos(0, 65, 1),
                Blocks.GRAY_CONCRETE.defaultBlockState());
        assertState(result, new BlockPos(4, 65, 1),
                Blocks.GRAY_CONCRETE.defaultBlockState());
        assertState(result, sideCut,
                Blocks.POLISHED_ANDESITE.defaultBlockState());
        assertState(
                result,
                sideCut.above(RoadTunnelPlanner.FREE_HEIGHT + 1),
                Blocks.POLISHED_ANDESITE.defaultBlockState()
        );
        assertFalse(result.positions().contains(frontCut));
    }

    @Test
    void lowCrossingKeepsDeckAndDoesNotBuildPiersThroughLowerRoad() {
        MapWorld world = new MapWorld(0);
        Set<BlockPos> lower = new HashSet<>();
        for (int x = 0; x < 25; x++) for (int z = 0; z < 7; z++) {
            BlockPos pos = new BlockPos(x, 2, z);
            lower.add(pos);
            world.states.put(pos, Blocks.GRAY_CONCRETE.defaultBlockState());
        }
        var geometry = new StraightGeometry(new RoadPoint(0.5, 7, 3.5), new RoadPoint(24.5, 7, 3.5));
        var built = success(new RoadStructurePlanner().addStructures(surface(7, 7, 25),
                world, geometry, 7, lower::contains, 20000));
        assertBlock(built, new BlockPos(10, 6, 3), Blocks.COBBLESTONE);
        assertTrue(built.blocks().stream().noneMatch(block -> block.position().getZ() >= 0
                && block.position().getZ() < 7 && block.position().getY() < 5
                && !block.targetState().isAir()));
    }

    @Test
    void bridgeClearsTrunkBelowDeck() {
        MapWorld world = new MapWorld(0);
        for (int y = 1; y < 12; y++) world.states.put(new BlockPos(5, y, 2),
                Blocks.OAK_LOG.defaultBlockState());
        var built = success(new RoadStructurePlanner().addStructures(surface(12, 5, 12), world, 20000));
        assertBlock(built, new BlockPos(5, 4, 2), Blocks.AIR);
    }

    @Test
    void railingUsesRaisedSlabColumnAndSolidBase() {
        var stone = MinecraftIds.id("minecraft", "smooth_stone");
        var bands = List.of(
                new com.cookiecraftmods.roadbuilder.preset.RoadSurfaceBand(
                        com.cookiecraftmods.roadbuilder.preset.RoadSurfaceRole.RAILING, 1, stone),
                new com.cookiecraftmods.roadbuilder.preset.RoadSurfaceBand(
                        com.cookiecraftmods.roadbuilder.preset.RoadSurfaceRole.PAVEMENT, 1, stone));
        var geometry = new StraightGeometry(new RoadPoint(0.5, 12.3, 1), new RoadPoint(10.5, 12.3, 1));
        var blocks = new ArrayList<PlannedBlock>();
        for (int x = 0; x <= 10; x++) for (int z = 0; z < 2; z++) blocks.add(new PlannedBlock(
                new BlockPos(x, 13, z), Blocks.SMOOTH_STONE_SLAB.defaultBlockState()));
        var built = success(new RoadStructurePlanner().addStructures(
                BlockPlacementPlan.create(Level.OVERWORLD, blocks), new MapWorld(0),
                List.of(new RoadStructurePlanner.StructureSpan(geometry, 2, bands)), pos -> false, 20000));
        assertState(built, new BlockPos(5, 13, 0), Blocks.SMOOTH_STONE_SLAB.defaultBlockState()
                .setValue(net.minecraft.world.level.block.SlabBlock.TYPE,
                        net.minecraft.world.level.block.state.properties.SlabType.DOUBLE));
        assertBlock(built, new BlockPos(5, 14, 0), Blocks.IRON_BARS);
    }

    @Test
    void gapBetweenLowerRoadsGetsWallsWithoutBlockingEitherRoad() {
        MapWorld world = new MapWorld(0);
        Set<BlockPos> lower = new HashSet<>();
        for (int x = 0; x < 12; x++) for (int z : new int[]{0, 2}) {
            BlockPos pos = new BlockPos(x, 2, z);
            lower.add(pos);
            world.states.put(pos, Blocks.GRAY_CONCRETE.defaultBlockState());
        }
        world.states.put(new BlockPos(5, 3, 1), Blocks.OAK_LOG.defaultBlockState());
        var built = success(new RoadStructurePlanner().addStructures(surface(12, 3, 12),
                world, List.of(), lower::contains, 20000));
        assertBlock(built, new BlockPos(5, 3, 1), Blocks.POLISHED_ANDESITE);
        assertTrue(built.blocks().stream().noneMatch(block -> !block.targetState().isAir()
                && (block.position().getZ() == 0 || block.position().getZ() == 2)
                && block.position().getY() < 10));
    }

    @Test
    void customBridgeWithinTwoBlocksDoesNotReceiveDeckOrPiers() {
        MapWorld world = new MapWorld(0);
        for (int x = 0; x < 12; x++) for (int z = 0; z < 3; z++)
            world.states.put(new BlockPos(x, 10, z), Blocks.STONE_BRICKS.defaultBlockState());
        var geometry = new StraightGeometry(new RoadPoint(0.5, 12, 1.5), new RoadPoint(11.5, 12, 1.5));
        var built = success(new RoadStructurePlanner().addStructures(surface(12, 3, 12),
                world, geometry, 3, pos -> false, 20000));
        assertTrue(built.blocks().stream().noneMatch(block -> !block.targetState().isAir()
                && block.position().getX() >= 0 && block.position().getX() < 12
                && block.position().getZ() >= 0 && block.position().getZ() < 3
                && block.position().getY() <= 10));
    }

    @Test
    void uphillRoadTransitionsFromEmbankmentToWallToViaduct() {
        var geometry = new StraightGeometry(new RoadPoint(0.5, 76, 1.5), new RoadPoint(50.5, 86, 1.5));
        var road = success(new StraightRoadPlanner().plan(new StraightRoadPlanRequest(
                Level.OVERWORLD, geometry, new ResolvedRoadSurface(3, Blocks.STONE.defaultBlockState())),
                20_000, 100_000));
        var built = success(new RoadStructurePlanner().addStructures(road,
                new MapWorld(75), geometry, 3, pos -> false, 20_000));
        assertBlock(built, new BlockPos(20, 79, 0), Blocks.DIRT);
        assertBlock(built, new BlockPos(20, 79, -1), Blocks.GRASS_BLOCK);
        assertBlock(built, new BlockPos(35, 82, 0), Blocks.POLISHED_ANDESITE);
        assertBlock(built, new BlockPos(40, 83, 1), Blocks.COBBLESTONE);
        assertFalse(built.positions().contains(new BlockPos(40, 80, 1)));
    }

    @Test
    void dryTerrainDipsKeepTheSurroundingSupportButWaterAndLongDipsKeepTheirDecks() {
        MapWorld world = new MapWorld(0);
        int roadY = 12;
        for (int x = 0; x < 35; x++) {
            for (int z = 0; z < 3; z++) {
                int groundY = (x >= 7 && x <= 9) || (x >= 19 && x <= 26) ? 3 : 8;
                world.states.put(new BlockPos(x, groundY, z), Blocks.STONE.defaultBlockState());
                if (x == 14) {
                    world.states.put(new BlockPos(x, 9, z), Blocks.WATER.defaultBlockState());
                }
            }
        }
        var geometry = new StraightGeometry(new RoadPoint(0.5, roadY, 1.5),
                new RoadPoint(34.5, roadY, 1.5));
        var built = success(new RoadStructurePlanner().addStructures(surface(roadY, 3, 35),
                world, geometry, 3, position -> false, 20_000));

        for (int x = 7; x <= 9; x++) {
            assertBlock(built, new BlockPos(x, roadY - 1, 1), Blocks.DIRT);
            assertFalse(built.positions().contains(new BlockPos(x, roadY + 1, -1)));
        }
        assertBlock(built, new BlockPos(14, roadY - 1, 1), Blocks.COBBLESTONE);
        assertBlock(built, new BlockPos(22, roadY - 1, 1), Blocks.COBBLESTONE);
    }

    @Test
    void aGraphSplitDoesNotRestartTheSupportProfileOfTheSameRoad() {
        MapWorld world = new MapWorld(0);
        int roadY = 12;
        for (int x = 0; x < 21; x++) {
            for (int z = 0; z < 3; z++) {
                int groundY = x >= 9 && x <= 11 ? 3 : 8;
                world.states.put(new BlockPos(x, groundY, z), Blocks.STONE.defaultBlockState());
            }
        }
        var roadId = com.cookiecraftmods.roadbuilder.network.RoadId.create();
        var start = new RoadPoint(0.5, roadY, 1.5);
        var split = new RoadPoint(10.5, roadY, 1.5);
        var end = new RoadPoint(20.5, roadY, 1.5);
        var first = new RoadStructurePlanner.StructureSpan(
                new StraightGeometry(start, split), 3, List.of(), false, roadId);
        var reversed = new RoadStructurePlanner.StructureSpan(
                new StraightGeometry(end, split), 3, List.of(), false, roadId);
        var built = success(new RoadStructurePlanner().addStructures(surface(roadY, 3, 21),
                world, List.of(first, reversed), position -> false, 20_000));

        for (int x = 9; x <= 11; x++) {
            assertBlock(built, new BlockPos(x, roadY - 1, 1), Blocks.DIRT);
        }
    }

    @Test
    void shortCutWallOnOneSideIsSmoothedWithoutAffectingTheOtherSide() {
        MapWorld world = new MapWorld(63);
        int roadY = 64;
        for (int x = 0; x < 20; x++) {
            for (int y = roadY; y <= roadY + 2; y++) {
                world.states.put(new BlockPos(x, y, 1), Blocks.STONE.defaultBlockState());
                if (x >= 8 && x <= 10) {
                    world.states.put(new BlockPos(x, y, -1), Blocks.STONE.defaultBlockState());
                }
            }
        }
        var geometry = new StraightGeometry(new RoadPoint(0.5, roadY, 0.5),
                new RoadPoint(19.5, roadY, 0.5));
        var built = success(new RoadStructurePlanner().addStructures(surface(roadY, 1, 20),
                world, geometry, 1, position -> false, 20_000));

        assertFalse(built.positions().contains(new BlockPos(9, roadY, -1)));
        assertBlock(built, new BlockPos(9, roadY, 1), Blocks.POLISHED_ANDESITE);
    }

    @Test
    void relocatedPierCapsStayWithinTheDeckFootprint() {
        MapWorld world = new MapWorld(0);
        Set<BlockPos> lower = new HashSet<>();
        for (int x=0; x<25; x++) {
            BlockPos position = new BlockPos(x, 2, 5);
            lower.add(position);
            world.states.put(position, Blocks.GRAY_CONCRETE.defaultBlockState());
        }
        var geometry = new StraightGeometry(new RoadPoint(0.5, 12, 5.5), new RoadPoint(24.5, 12, 5.5));
        var built = success(new RoadStructurePlanner().addStructures(surface(12, 11, 25),
                world, geometry, 11, lower::contains, 20000));
        var pillars = built.blocks().stream().filter(block -> block.targetState().is(Blocks.STONE_BRICKS)).toList();
        assertFalse(pillars.isEmpty());
        assertTrue(pillars.stream().allMatch(block -> block.position().getZ() >= 0
                && block.position().getZ() < 11 && block.position().getX() >= 0 && block.position().getX() < 25));
        assertTrue(pillars.stream().noneMatch(block -> block.position().getZ() == 5));
    }

    @Test
    void ownedClearanceAirDoesNotHideTheLowerRoadOrCreateWallsOnItsLanes() {
        MapWorld world = new MapWorld(70);
        Set<BlockPos> owned = new HashSet<>();
        for(int x=0;x<12;x++) for(int z=0;z<5;z++) {
            world.states.put(new BlockPos(x,75,z),Blocks.GRAY_CONCRETE.defaultBlockState());
            for(int y=75;y<=87;y++) owned.add(new BlockPos(x,y,z));
        }
        var geometry = new StraightGeometry(new RoadPoint(0.5,83,2.5),new RoadPoint(11.5,83,2.5));
        var built = success(new RoadStructurePlanner().addStructures(surface(83,5,12),world,
                geometry,5,owned::contains,20000));
        assertBlock(built,new BlockPos(5,81,2),Blocks.SMOOTH_STONE);
        assertTrue(built.blocks().stream().noneMatch(block -> !block.targetState().isAir()
                && block.position().getZ()>=0 && block.position().getZ()<5
                && block.position().getY()>=76 && block.position().getY()<=80));
    }

    private static BlockPlacementPlan surface(int y, int width, int length) {
        List<PlannedBlock> blocks = new ArrayList<>();
        for (int x = 0; x < length; x++) {
            for (int z = 0; z < width; z++) {
                blocks.add(new PlannedBlock(
                        new BlockPos(x, y, z),
                        Blocks.GRAY_CONCRETE.defaultBlockState()
                ));
            }
        }
        return BlockPlacementPlan.create(Level.OVERWORLD, blocks);
    }

    private static BlockPlacementPlan success(BlockPlanResult result) {
        return assertInstanceOf(BlockPlanResult.Success.class, result).plan();
    }

    private static int cardinalNeighborCount(
            BlockPos position,
            Set<BlockPos> positions
    ) {
        int count = 0;
        if (positions.contains(position.north())) {
            count++;
        }
        if (positions.contains(position.east())) {
            count++;
        }
        if (positions.contains(position.south())) {
            count++;
        }
        if (positions.contains(position.west())) {
            count++;
        }
        return count;
    }

    private static void assertBlock(
            BlockPlacementPlan plan,
            BlockPos position,
            net.minecraft.world.level.block.Block block
    ) {
        assertTrue(plan.blocks().stream().anyMatch(planned ->
                planned.position().equals(position)
                        && planned.targetState().is(block)));
    }

    private static void assertState(
            BlockPlacementPlan plan,
            BlockPos position,
            BlockState state
    ) {
        assertTrue(plan.blocks().stream().anyMatch(block ->
                block.position().equals(position)
                        && block.targetState().equals(state)), () ->
                "expected " + state + " at " + position + "; planned "
                        + plan.blocks().stream()
                        .filter(block -> block.position().equals(position))
                        .toList());
    }

    private static final class MapWorld implements PlacementBlockWorld {
        private final int groundY;
        private final Map<BlockPos, BlockState> states = new HashMap<>();
        private final Set<BlockPos> blockEntities = new HashSet<>();

        private MapWorld(int groundY) {
            this.groundY = groundY;
        }

        @Override
        public ResourceKey<Level> dimension() {
            return Level.OVERWORLD;
        }

        @Override
        public BlockState blockState(BlockPos position) {
            return states.getOrDefault(
                    position,
                    position.getY() <= groundY
                            ? Blocks.STONE.defaultBlockState()
                            : Blocks.AIR.defaultBlockState()
            );
        }

        @Override
        public boolean hasBlockEntity(BlockPos position) {
            return blockEntities.contains(position);
        }

        @Override
        public boolean setBlockState(BlockPos position, BlockState state) {
            states.put(position.immutable(), state);
            return true;
        }
    }

}
