package com.cookiecraftmods.roadbuilder.placement;

import com.cookiecraftmods.roadbuilder.compat.MinecraftBlocks;

import com.cookiecraftmods.roadbuilder.compat.MinecraftIds;
import com.cookiecraftmods.roadbuilder.geometry.CubicBezierGeometry;

import com.cookiecraftmods.roadbuilder.geometry.RoadPoint;
import com.cookiecraftmods.roadbuilder.geometry.StraightGeometry;
import com.cookiecraftmods.roadbuilder.network.RoadPresetSnapshot;
import com.cookiecraftmods.roadbuilder.network.RoadStructureSettings;
import com.cookiecraftmods.roadbuilder.networking.RoadGraphSnapshotS2CPacket;
import com.cookiecraftmods.roadbuilder.persistence.RoadBuilderNetworkSavedData;
import com.cookiecraftmods.roadbuilder.preset.*;
import com.cookiecraftmods.roadbuilder.test.MinecraftBootstrap;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class SunkenRoadPlannerTest {
    @BeforeAll static void bootstrap() { MinecraftBootstrap.bootstrap(); }

    @Test void excavatesToSkyWithSteppedSlopesAndPreservesSurface() {
        var position = new BlockPos(0, 64, 0);
        var surface = BlockPlacementPlan.create(Level.OVERWORLD,
                List.of(new PlannedBlock(position, Blocks.GRAY_CONCRETE.defaultBlockState())));
        var result = new SunkenRoadPlanner().excavate(surface, Set.of(position), new Terrain(80), p -> false, 20000);
        var plan = assertInstanceOf(BlockPlanResult.Success.class, result).plan();
        Map<BlockPos, BlockState> states = plan.blocks().stream()
                .collect(Collectors.toMap(PlannedBlock::position, PlannedBlock::targetState));
        assertEquals(Blocks.GRAY_CONCRETE.defaultBlockState(), states.get(position));
        assertTrue(states.get(position.above(16)).isAir());
        assertTrue(states.get(new BlockPos(1, 66, 0)).isAir());
        assertTrue(states.get(new BlockPos(1, 65, 0)).isAir());
        assertFalse(states.containsKey(new BlockPos(1, 64, 0)));
        assertFalse(states.containsKey(new BlockPos(2, 65, 0)));
        assertFalse(states.containsKey(new BlockPos(17, 80, 0)));
    }

    @Test void respectsBudgetAndRejectsProtectedRoadsAndFluids() {
        var position = new BlockPos(0, 64, 0);
        var surface = BlockPlacementPlan.create(Level.OVERWORLD,
                List.of(new PlannedBlock(position, Blocks.GRAY_CONCRETE.defaultBlockState())));
        var planner = new SunkenRoadPlanner();
        assertInstanceOf(BlockPlanResult.Failure.class,
                planner.excavate(surface, Set.of(position), new Terrain(80), p -> false, 10));
        assertEquals(new BlockPlanResult.Failure(BlockPlanFailureCode.EXCAVATION_OBSTRUCTED),
                planner.excavate(surface, Set.of(position), new Terrain(80), position.above()::equals, 20000));
        var water = new Terrain(80) {
            @Override public BlockState blockState(BlockPos pos) {
                return pos.equals(position.above()) ? Blocks.WATER.defaultBlockState() : super.blockState(pos);
            }
        };
        assertEquals(new BlockPlanResult.Failure(BlockPlanFailureCode.EXCAVATION_OBSTRUCTED),
                planner.excavate(surface, Set.of(position), water, p -> false, 20000));
    }

    @Test void plansAnObstructingBlockEntityForConfirmationWithoutCuttingIntoItsNeighbors() {
        var floor = new BlockPos(0, 64, 0);
        var obstacle = floor.above();
        var surface = BlockPlacementPlan.create(Level.OVERWORLD,
                List.of(new PlannedBlock(floor, Blocks.GRAY_CONCRETE.defaultBlockState())));
        var clearance = new BlockEntityClearance(Map.of(), (pos, state) -> new CompoundTag(), pos -> fail());
        var terrain = new Terrain(65) {
            @Override public BlockEntityClearance blockEntityClearance() { return clearance; }
            @Override public BlockState blockState(BlockPos pos) {
                return obstacle.equals(pos) || obstacle.east().equals(pos)
                        ? Blocks.CHEST.defaultBlockState() : super.blockState(pos);
            }
        };
        var view = MaterializationRebuildWorld.forRoadConstruction(terrain,
                new PlacementOwnershipLedger(Level.OVERWORLD), List.of());
        var plan = assertInstanceOf(BlockPlanResult.Success.class,
                new SunkenRoadPlanner().excavate(surface, Set.of(floor), view, pos -> false, 2000)).plan();
        assertTrue(plan.blocks().contains(new PlannedBlock(obstacle, Blocks.AIR.defaultBlockState())));
        assertFalse(plan.positions().contains(obstacle.east()));
        assertTrue(clearance.pending().isEmpty());
    }

    @Test void excavationOnlyClearsApprovedTrafficCraftBarriersWithDefaultData() {
        var floor = new BlockPos(-36799, 148, 7160);
        var barrier = floor.above();
        var surface = BlockPlacementPlan.create(Level.OVERWORLD,
                List.of(new PlannedBlock(floor, Blocks.GRAY_CONCRETE.defaultBlockState())));
        for (var id : List.of(MinecraftIds.id("trafficcraft", "guardrail"),
                MinecraftIds.id("trafficcraft", "concrete_barrier"),
                MinecraftIds.id("trafficcraft", "road_barrier_fence"),
                MinecraftIds.id("trafficcraft", "street_sign"),
                MinecraftIds.id("other", "concrete_barrier"))) {
            for (boolean customData : List.of(false, true)) {
                var world = new Terrain(floor.getY()) {
                    @Override public BlockState blockState(BlockPos pos) {
                        return barrier.equals(pos) ? Blocks.IRON_BARS.defaultBlockState() : super.blockState(pos);
                    }
                    @Override public boolean hasBlockEntity(BlockPos pos) { return barrier.equals(pos); }
                    @Override public boolean canClearBlockEntityForPlacement(BlockPos pos, BlockState state) {
                        return barrier.equals(pos) && TerrainRestorationPolicy.isTrafficCraftBarrier(id) && !customData;
                    }
                };
                var view = MaterializationRebuildWorld.forRoadConstruction(world,
                        new PlacementOwnershipLedger(Level.OVERWORLD), List.of());
                var result = new SunkenRoadPlanner().excavate(surface, Set.of(floor), view,
                        view::isMaterializedRoadPosition, 1000);
                if (customData || !id.getNamespace().equals("trafficcraft") || id.getPath().equals("street_sign")) {
                    assertEquals(new BlockPlanResult.Failure(BlockPlanFailureCode.EXCAVATION_OBSTRUCTED), result);
                } else {
                    var plan = assertInstanceOf(BlockPlanResult.Success.class, result).plan();
                    assertTrue(plan.blocks().contains(new PlannedBlock(barrier, Blocks.AIR.defaultBlockState())));
                }
            }
        }
    }

    @Test void proposedApproachDoesNotProtectTerrainThatReplacedAnOldRoad() {
        var floor = new BlockPos(-80, 69, 1145);
        var obstacle = floor.above();
        var surface = BlockPlacementPlan.create(Level.OVERWORLD,
                List.of(new PlannedBlock(floor, Blocks.GRAY_CONCRETE.defaultBlockState())));
        var world = new Terrain(70) {
            @Override public BlockState blockState(BlockPos position) {
                return position.equals(obstacle) ? Blocks.POLISHED_ANDESITE.defaultBlockState() : super.blockState(position);
            }
        };
        var operation = PlacementOperationId.create();
        var owner = RoadMaterializationOwner.segment(com.cookiecraftmods.roadbuilder.network.RoadSegmentId.create());
        var ledger = PlacementOwnershipLedger.restore(Level.OVERWORLD, Map.of(obstacle, PositionChangeStack.of(
                new BlockChangeLayer(operation, Blocks.GRASS_BLOCK.defaultBlockState(),
                        Blocks.GRAY_CONCRETE.defaultBlockState()))), Map.of(operation, owner), () -> {});
        var view = MaterializationRebuildWorld.forRoadConstruction(world, ledger, List.of());
        var result = new SunkenRoadPlanner().excavate(surface, Set.of(floor), view, obstacle::equals, 1000);
        var plan = assertInstanceOf(BlockPlanResult.Success.class, result).plan();
        assertTrue(plan.blocks().contains(new PlannedBlock(obstacle, Blocks.AIR.defaultBlockState())));
    }

    @Test void clipsTheSideSlopeAtAProtectedApproachWithoutRejectingTheRoad() {
        var floor = new BlockPos(567, 65, 1118);
        var protectedApproach = new BlockPos(567, 68, 1117);
        var surface = BlockPlacementPlan.create(Level.OVERWORLD,
                List.of(new PlannedBlock(floor, Blocks.GRAY_CONCRETE.defaultBlockState())));

        var result = new SunkenRoadPlanner().excavate(
                surface, Set.of(floor), new Terrain(72), protectedApproach::equals, 20000);

        var plan = assertInstanceOf(BlockPlanResult.Success.class, result).plan();
        assertTrue(plan.blocks().contains(new PlannedBlock(floor, Blocks.GRAY_CONCRETE.defaultBlockState())));
        assertTrue(plan.blocks().contains(new PlannedBlock(floor.above(), Blocks.AIR.defaultBlockState())));
        assertTrue(plan.blocks().contains(new PlannedBlock(floor.offset(1, 2, 0), Blocks.AIR.defaultBlockState())));
        assertFalse(plan.blocks().stream().anyMatch(block ->
                block.position().getX() == protectedApproach.getX()
                        && block.position().getZ() == protectedApproach.getZ()));
    }

    @Test void excavatesBelowAnExistingTunnelRoofWithoutRemovingTheCover() {
        var floor = new BlockPos(583, 66, 1098);
        var roof = floor.above(RoadTunnelPlanner.FREE_HEIGHT + 1);
        var surface = BlockPlacementPlan.create(Level.OVERWORLD,
                List.of(new PlannedBlock(floor, Blocks.GRAY_CONCRETE.defaultBlockState())));
        var world = new Terrain(roof.getY() + 3) {
            @Override public BlockState blockState(BlockPos position) {
                return position.equals(roof) ? Blocks.POLISHED_ANDESITE.defaultBlockState()
                        : super.blockState(position);
            }
        };

        var plan = assertInstanceOf(BlockPlanResult.Success.class, new SunkenRoadPlanner().excavate(
                surface, Set.of(floor), world, roof::equals, 20000)).plan();

        assertEquals(RoadTunnelPlanner.FREE_HEIGHT + 1, plan.affectedBlockCount());
        assertTrue(plan.blocks().contains(new PlannedBlock(roof.below(), Blocks.AIR.defaultBlockState())));
        assertTrue(plan.blocks().stream().allMatch(block ->
                block.position().getY() < roof.getY()));
    }

    @Test void opensAnExistingRoadsideWallWithinTheNewPavementWithoutCuttingTheRoof() {
        var floor = new BlockPos(562, 66, 1110);
        var adjoiningPavement = floor.west();
        var roof = floor.above(RoadTunnelPlanner.FREE_HEIGHT + 1);
        Set<BlockPos> wall = Set.of(floor, floor.above(), floor.above(2));
        var surface = BlockPlacementPlan.create(Level.OVERWORLD,
                List.of(new PlannedBlock(floor, Blocks.GRAY_CONCRETE.defaultBlockState())));
        var world = new Terrain(65) {
            @Override public BlockState blockState(BlockPos position) {
                if (wall.contains(position) || position.equals(roof)) return Blocks.POLISHED_ANDESITE.defaultBlockState();
                if (position.equals(adjoiningPavement)) return Blocks.SMOOTH_STONE_SLAB.defaultBlockState();
                return super.blockState(position);
            }
        };
        var planner = new SunkenRoadPlanner();

        var plan = assertInstanceOf(BlockPlanResult.Success.class, planner.excavate(
                surface, Set.of(floor), world,
                position -> wall.contains(position) || position.equals(adjoiningPavement) || position.equals(roof),
                20000)).plan();

        assertTrue(plan.blocks().contains(new PlannedBlock(floor.above(), Blocks.AIR.defaultBlockState())));
        assertTrue(plan.blocks().contains(new PlannedBlock(floor.above(2), Blocks.AIR.defaultBlockState())));
        assertFalse(plan.positions().contains(adjoiningPavement));
        assertFalse(plan.positions().contains(roof));
        assertInstanceOf(BlockPlanResult.Failure.class, planner.excavate(
                surface, Set.of(floor), world, position -> wall.contains(position) || position.equals(roof), 20000));
    }

    @Test void modePersistsSynchronizesAndBuildsOpenCutWithoutTunnel() {
        var data = RoadBuilderNetworkSavedData.create(Level.OVERWORLD);
        var material = MinecraftIds.id("minecraft", "gray_concrete");
        var preset = new RoadPreset(RoadPreset.CURRENT_SCHEMA_VERSION, 1, 3, material,
                List.of(new LaneComponent(LaneType.VEHICLE, 3, 0, LaneTravelDirection.FORWARD)));
        assertFalse(RoadPresetSnapshot.from(preset).sunkenRoad());
        var mutation = data.graph().prepareRoadNetwork(
                new StraightGeometry(new RoadPoint(0.5, 64, 0.5), new RoadPoint(20.5, 64, 0.5)),
                MinecraftIds.id("roadbuilder", "test"), preset, TrafficHandedness.RHT).withSunkenRoad(true);
        data.graph().applyNetworkMutation(mutation);
        var saved = data.save(new CompoundTag());
        var loaded = RoadBuilderNetworkSavedData.load(Level.OVERWORLD, saved);
        assertTrue(loaded.isCompatible());
        assertEquals(data.graph().snapshot(), loaded.graph().snapshot());
        var snapshot = loaded.graph().snapshot();
        assertTrue(snapshot.segments().values().stream().allMatch(s -> s.presetSnapshot().sunkenRoad()));
        var buffer = PacketByteBufs.create();
        try {
            var packet = RoadGraphSnapshotS2CPacket.current(snapshot);
            packet.write(buffer);
            assertEquals(packet, RoadGraphSnapshotS2CPacket.TYPE.read(buffer));
        } finally { buffer.release(); }
        var result = new RoadMaterializationPlanner().plan(Level.OVERWORLD,
                List.copyOf(snapshot.segments().values()), new Terrain(80), p -> false,
                new ConstructionLimits(512, 131072));
        var plan = assertInstanceOf(BlockPlanResult.Success.class, result).plan();
        assertTrue(plan.blocks().stream().anyMatch(b -> b.position().equals(new BlockPos(10, 80, 0))
                && b.targetState().isAir()));
        assertFalse(plan.blocks().stream().anyMatch(b -> b.targetState().is(Blocks.POLISHED_ANDESITE)));
    }

    @Test void excavationPreservesAnExistingHalfBlockRoadStepOnTheNewFloor() {
        var floor = new BlockPos(829, 65, 523);
        var step = floor.above();
        var surface = BlockPlacementPlan.create(Level.OVERWORLD,
                List.of(new PlannedBlock(floor, Blocks.GRAY_CONCRETE.defaultBlockState())));
        var planner = new SunkenRoadPlanner();
        for (var slab : List.of(Blocks.SMOOTH_QUARTZ_SLAB, Blocks.GRANITE_SLAB)) {
            var world = new Terrain(65) {
                @Override public BlockState blockState(BlockPos position) {
                    if (position.equals(step)) return slab.defaultBlockState();
                    if (position.equals(step.above())) return MinecraftBlocks.shortGrass().defaultBlockState();
                    return super.blockState(position);
                }

                @Override public int highestBlockY(int x, int z) { return step.above().getY(); }
            };
            var result = assertInstanceOf(BlockPlanResult.Success.class,
                    planner.excavate(surface, Set.of(floor), world, step::equals, 20000)).plan();
            assertFalse(result.positions().contains(step));
            assertTrue(result.blocks().contains(new PlannedBlock(step.above(), Blocks.AIR.defaultBlockState())));
        }
    }

    @Test void excavationStillRejectsAnUpperHalfSlabOrAnOverheadSlab() {
        var floor = new BlockPos(829, 65, 523);
        var surface = BlockPlacementPlan.create(Level.OVERWORLD,
                List.of(new PlannedBlock(floor, Blocks.GRAY_CONCRETE.defaultBlockState())));
        var planner = new SunkenRoadPlanner();
        for (var block : List.of(
                new PlannedBlock(floor.above(), Blocks.GRANITE_SLAB.defaultBlockState()
                        .setValue(net.minecraft.world.level.block.SlabBlock.TYPE,
                                net.minecraft.world.level.block.state.properties.SlabType.TOP)),
                new PlannedBlock(floor.above(2), Blocks.GRANITE_SLAB.defaultBlockState()))) {
            var world = new Terrain(65) {
                @Override public BlockState blockState(BlockPos position) {
                    return position.equals(block.position()) ? block.targetState() : super.blockState(position);
                }

                @Override public int highestBlockY(int x, int z) { return block.position().getY(); }
            };
            assertEquals(new BlockPlanResult.Failure(BlockPlanFailureCode.EXCAVATION_OBSTRUCTED),
                    planner.excavate(surface, Set.of(floor), world, block.position()::equals, 20000));
        }
    }

    @Test void junctionCanClearAnExistingSlabAlreadyScheduledForRemoval() {
        var floor = new BlockPos(551, 63, 1274);
        var oldSlab = floor.above();
        var junction = BlockPlacementPlan.create(Level.OVERWORLD, List.of(
                new PlannedBlock(floor, Blocks.GRAY_CONCRETE.defaultBlockState()),
                new PlannedBlock(oldSlab, Blocks.AIR.defaultBlockState())));
        var world = new Terrain(62) {
            @Override public BlockState blockState(BlockPos pos) {
                return pos.equals(oldSlab) ? Blocks.SMOOTH_STONE_SLAB.defaultBlockState()
                        : super.blockState(pos);
            }
        };
        var plan = assertInstanceOf(BlockPlanResult.Success.class,
                new SunkenRoadPlanner().excavate(junction, Set.of(floor), world,
                        oldSlab::equals, 20000)).plan();
        assertTrue(plan.blocks().stream().anyMatch(block ->
                block.position().equals(oldSlab) && block.targetState().isAir()));
        var unplannedRemoval = BlockPlacementPlan.create(Level.OVERWORLD,
                List.of(new PlannedBlock(floor, Blocks.GRAY_CONCRETE.defaultBlockState())));
        assertInstanceOf(BlockPlanResult.Failure.class,
                new SunkenRoadPlanner().excavate(unplannedRemoval, Set.of(floor), world,
                        oldSlab::equals, 20000));
    }

    @Test void junctionExcavationCanOverlapVegetationClearedByTheProposedRoad() {
        var floor = new BlockPos(586, 63, 1308);
        var grass = new BlockPos(586, 71, 1308);
        var roadBlock = floor.offset(1, 0, 0);
        var proposedRoad = BlockPlacementPlan.create(Level.OVERWORLD, List.of(
                new PlannedBlock(roadBlock, Blocks.GRAY_CONCRETE.defaultBlockState()),
                new PlannedBlock(grass, Blocks.AIR.defaultBlockState())));
        var junction = BlockPlacementPlan.create(Level.OVERWORLD,
                List.of(new PlannedBlock(floor, Blocks.GRAY_CONCRETE.defaultBlockState())));
        var world = new Terrain(62) {
            @Override public BlockState blockState(BlockPos pos) {
                return pos.equals(grass) ? MinecraftBlocks.shortGrass().defaultBlockState() : super.blockState(pos);
            }
        };
        var protectedTargets = BlockPositionSets.nonAirTargets(proposedRoad);
        var plan = assertInstanceOf(BlockPlanResult.Success.class,
                new SunkenRoadPlanner().excavate(junction, Set.of(floor), world,
                        protectedTargets::contains, 20000)).plan();
        assertTrue(protectedTargets.contains(roadBlock));
        assertTrue(plan.blocks().stream().anyMatch(block ->
                block.position().equals(grass) && block.targetState().isAir()));
        assertInstanceOf(BlockPlanResult.Failure.class,
                new SunkenRoadPlanner().excavate(junction, Set.of(floor), world,
                        BlockPositionSets.copyOf(proposedRoad.positions())::contains, 20000));
    }

    @Test void junctionCanRecutProposedRoadFillWhileProtectingTheSurface() {
        var material = MinecraftIds.id("minecraft", "grass_block");
        var preset = new RoadPreset(RoadPreset.CURRENT_SCHEMA_VERSION, 1, 3, material,
                List.of(new LaneComponent(LaneType.VEHICLE, 3, 0, LaneTravelDirection.FORWARD)));
        var graph = RoadBuilderNetworkSavedData.create(Level.OVERWORLD).graph();
        var mutation = graph.prepareRoadNetwork(new StraightGeometry(
                new RoadPoint(0.5, 66, 0.5), new RoadPoint(20.5, 66, 0.5)),
                material, preset, TrafficHandedness.RHT);
        var terrain = new Terrain(64);
        var roads = new RoadMaterializationPlanner().planRoadsForJunctions(
                Level.OVERWORLD, mutation, terrain, new PlacementOwnershipLedger(Level.OVERWORLD),
                ConstructionLimits.defaults());
        var plan = assertInstanceOf(BlockPlanResult.Success.class, roads.result()).plan();
        var fill = new BlockPos(10, 65, 0);
        assertTrue(plan.blocks().contains(new PlannedBlock(fill, Blocks.DIRT.defaultBlockState())));
        assertFalse(roads.protectedPositions().contains(fill));
        assertTrue(roads.protectedPositions().contains(fill.above()), "Grass pavement still needs protection");

        var junction = BlockPlacementPlan.create(Level.OVERWORLD, List.of(
                new PlannedBlock(fill.below(), Blocks.GRAY_CONCRETE.defaultBlockState())));
        var oldDirt = new Terrain(65);
        var excavation = assertInstanceOf(BlockPlanResult.Success.class, new SunkenRoadPlanner().excavate(
                junction, Set.of(fill.below()), oldDirt, roads.protectedPositions()::contains, 1000)).plan();
        assertTrue(excavation.blocks().contains(new PlannedBlock(fill, Blocks.AIR.defaultBlockState())));
    }

    @Test void junctionExcavationCanInterruptAProposedRailingAndKeepsTheApproachPavement() {
        var material = MinecraftIds.id("minecraft", "smooth_stone_slab");
        var preset = new RoadPreset(RoadPreset.CURRENT_SCHEMA_VERSION, 1, 3, material,
                List.of(new LaneComponent(LaneType.VEHICLE, 3, 0, LaneTravelDirection.FORWARD)));
        var graph = RoadBuilderNetworkSavedData.create(Level.OVERWORLD).graph();
        var mutation = graph.prepareRoadNetwork(new StraightGeometry(
                new RoadPoint(0.5, 70, 1.5), new RoadPoint(20.5, 70, 1.5)),
                material, preset, TrafficHandedness.RHT);
        var roads = new RoadMaterializationPlanner().planRoadsForJunctions(
                Level.OVERWORLD, mutation, new Terrain(64),
                new PlacementOwnershipLedger(Level.OVERWORLD), ConstructionLimits.defaults());
        var road = assertInstanceOf(BlockPlanResult.Success.class, roads.result()).plan();
        var cap = road.blocks().stream()
                .filter(block -> block.targetState().is(Blocks.IRON_TRAPDOOR))
                .findFirst().orElseThrow().position();
        assertTrue(road.blocks().stream().anyMatch(block ->
                block.position().equals(cap.below()) && block.targetState().is(Blocks.IRON_BARS)));
        assertFalse(roads.protectedPositions().contains(cap));
        assertFalse(roads.protectedPositions().contains(cap.below()));
        var wall = road.blocks().stream()
                .filter(block -> block.targetState().is(Blocks.POLISHED_ANDESITE))
                .findFirst().orElseThrow().position();
        assertFalse(roads.protectedPositions().contains(wall));
        assertTrue(roads.protectedPositions().contains(new BlockPos(10, 70, 1)));

        var floor = cap.below(2);
        var junction = BlockPlacementPlan.create(Level.OVERWORLD,
                List.of(new PlannedBlock(floor, Blocks.GRAY_CONCRETE.defaultBlockState())));
        var hillside = new Terrain(64) {
            @Override public BlockState blockState(BlockPos position) {
                return position.equals(cap) ? Blocks.STONE.defaultBlockState() : super.blockState(position);
            }
        };
        var excavation = assertInstanceOf(BlockPlanResult.Success.class, new SunkenRoadPlanner().excavate(
                junction, Set.of(floor), hillside, roads.protectedPositions()::contains, 2000)).plan();
        assertTrue(excavation.blocks().contains(new PlannedBlock(cap, Blocks.AIR.defaultBlockState())));
    }

    @Test void junctionProtectionRetainsATunnelRoofPlannedInTheSameOperation() {
        var material = MinecraftIds.id("minecraft", "gray_concrete");
        var preset = new RoadPreset(RoadPreset.CURRENT_SCHEMA_VERSION, 1, 3, material,
                List.of(new LaneComponent(LaneType.VEHICLE, 3, 0, LaneTravelDirection.FORWARD)));
        var graph = RoadBuilderNetworkSavedData.create(Level.OVERWORLD).graph();
        var mutation = graph.prepareRoadNetwork(new StraightGeometry(
                new RoadPoint(0.5, 66, 0.5), new RoadPoint(30.5, 66, 0.5)),
                material, preset, TrafficHandedness.RHT);
        var roads = new RoadMaterializationPlanner().planRoadsForJunctions(
                Level.OVERWORLD, mutation, new Terrain(80),
                new PlacementOwnershipLedger(Level.OVERWORLD), ConstructionLimits.defaults());
        var plan = assertInstanceOf(BlockPlanResult.Success.class, roads.result()).plan();
        var roof = new BlockPos(15, 66 + RoadTunnelPlanner.FREE_HEIGHT + 1, 0);

        assertTrue(plan.blocks().contains(new PlannedBlock(roof, Blocks.POLISHED_ANDESITE.defaultBlockState())));
        assertTrue(roads.protectedPositions().contains(roof));
    }

    @Test void plannedRoadSurfaceIsKeptAndExplicitClearingStillProtectsFluidsAndBlockEntities() {
        var floor = new BlockPos(0, 63, 0);
        var above = floor.above();
        var planner = new SunkenRoadPlanner();
        var surface = BlockPlacementPlan.create(Level.OVERWORLD, List.of(
                new PlannedBlock(floor, Blocks.GRAY_CONCRETE.defaultBlockState()),
                new PlannedBlock(above, Blocks.SMOOTH_STONE_SLAB.defaultBlockState())));
        var plan = assertInstanceOf(BlockPlanResult.Success.class,
                planner.excavate(surface, Set.of(floor), new Terrain(64),
                        above::equals, 20000)).plan();
        assertTrue(plan.blocks().stream().anyMatch(block -> block.position().equals(above)
                && block.targetState().is(Blocks.SMOOTH_STONE_SLAB)));
        var clearing = BlockPlacementPlan.create(Level.OVERWORLD, List.of(
                new PlannedBlock(floor, Blocks.GRAY_CONCRETE.defaultBlockState()),
                new PlannedBlock(above, Blocks.AIR.defaultBlockState())));
        for (boolean fluid : List.of(false, true)) {
            var world = new Terrain(64) {
                @Override public BlockState blockState(BlockPos pos) {
                    return fluid && pos.equals(above) ? Blocks.WATER.defaultBlockState()
                            : super.blockState(pos);
                }
                @Override public boolean hasBlockEntity(BlockPos pos) {
                    return !fluid && pos.equals(above);
                }
            };
            assertInstanceOf(BlockPlanResult.Failure.class, planner.excavate(
                    clearing, Set.of(floor), world, above::equals, 20000));
        }
    }

    @Test void opensTheSideOfAnOwnedTunnelAndKeepsItsRoof() {
        var material = MinecraftIds.id("minecraft", "gray_concrete");
        var preset = new RoadPreset(RoadPreset.CURRENT_SCHEMA_VERSION, 1, 19, material,
                List.of(new LaneComponent(LaneType.VEHICLE, 3, 0, LaneTravelDirection.FORWARD)));
        var graph = RoadBuilderNetworkSavedData.create(Level.OVERWORLD).graph();
        var geometry = new CubicBezierGeometry(
                new RoadPoint(-63.41677, 84, -244.15598), new RoadPoint(-105.62667, 84, -323.16728),
                new RoadPoint(-139.55837, 84, -406.59783), new RoadPoint(-164.47681, 84, -492.64162));
        var tunnel = new RoadStructureSettings(RoadStructureSettings.Type.TUNNEL, false,
                RoadStructureSettings.QuaySide.NONE);
        var mutation = graph.prepareRoadNetwork(geometry, material, preset, TrafficHandedness.RHT, tunnel);
        graph.applyNetworkMutation(mutation);
        BlockPos pavement = new BlockPos(-57, 84, -252);
        BlockPos floor = pavement.east();
        BlockPos lintel = floor.above(RoadTunnelPlanner.FREE_HEIGHT + 1);
        BlockPos roof = lintel.west();
        var andesite = Blocks.POLISHED_ANDESITE.defaultBlockState();
        var concrete = Blocks.GRAY_CONCRETE.defaultBlockState();
        var before = Blocks.STONE.defaultBlockState();
        var air = Blocks.AIR.defaultBlockState();
        var owner = RoadMaterializationOwner.segment(mutation.placedSegments().get(0).id());
        var plan = BlockPlacementPlan.create(Level.OVERWORLD, List.of(new PlannedBlock(floor, concrete)));

        for (boolean sameOwner : List.of(true, false)) {
            var visible = new java.util.HashMap<BlockPos, BlockState>();
            var stacks = new java.util.HashMap<BlockPos, PositionChangeStack>();
            var tunnelId = PlacementOperationId.create();
            var obstructionId = sameOwner ? tunnelId : PlacementOperationId.create();
            for (BlockPos block : BlockPos.betweenClosed(floor, lintel)) {
                var position = block.immutable();
                visible.put(position, andesite);
                var id = position.equals(floor.above()) ? obstructionId : tunnelId;
                stacks.put(position, PositionChangeStack.of(new BlockChangeLayer(id, before, andesite)));
            }
            visible.put(pavement, concrete);
            visible.put(roof, andesite);
            stacks.put(pavement, PositionChangeStack.of(new BlockChangeLayer(tunnelId, before, concrete)));
            stacks.put(roof, PositionChangeStack.of(new BlockChangeLayer(tunnelId, before, andesite)));
            var ledger = PlacementOwnershipLedger.restore(Level.OVERWORLD, stacks, Map.of(tunnelId, owner), () -> {});
            var world = new Terrain(83) {
                @Override public int highestBlockY(int x, int z) { return lintel.getY(); }
                @Override public BlockState blockState(BlockPos position) {
                    return visible.getOrDefault(position, super.blockState(position));
                }
            };
            var view = MaterializationRebuildWorld.forRoadConstruction(world, ledger, List.of(), graph.snapshot());
            var result = new SunkenRoadPlanner().excavate(plan, Set.of(floor), view,
                    view::isMaterializedRoadPosition, 1000);
            if (sameOwner) {
                var opening = assertInstanceOf(BlockPlanResult.Success.class, result).plan();
                for (int height = 1; height <= RoadTunnelPlanner.FREE_HEIGHT; height++) {
                    assertTrue(opening.blocks().contains(new PlannedBlock(floor.above(height), air)));
                }
                assertFalse(opening.positions().contains(lintel));
                assertFalse(opening.positions().contains(roof));
            } else {
                assertEquals(new BlockPlanResult.Failure(BlockPlanFailureCode.EXCAVATION_OBSTRUCTED), result);
            }
        }
    }

    private static class Terrain implements PlacementBlockWorld {
        private final int height;
        Terrain(int height) { this.height = height; }
        @Override public net.minecraft.resources.ResourceKey<Level> dimension() { return Level.OVERWORLD; }
        @Override public BlockState blockState(BlockPos position) {
            return (position.getY() <= height ? Blocks.STONE : Blocks.AIR).defaultBlockState();
        }
        @Override public boolean hasBlockEntity(BlockPos position) { return false; }
        @Override public boolean setBlockState(BlockPos position, BlockState state) { throw new UnsupportedOperationException(); }
    }
}
