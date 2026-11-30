package com.cookiecraftmods.roadbuilder.placement;

import com.cookiecraftmods.roadbuilder.compat.MinecraftIds;

import com.cookiecraftmods.roadbuilder.geometry.RoadPoint;
import com.cookiecraftmods.roadbuilder.geometry.StraightGeometry;
import com.cookiecraftmods.roadbuilder.network.RoadId;
import com.cookiecraftmods.roadbuilder.network.RoadLaneId;
import com.cookiecraftmods.roadbuilder.network.RoadNode;
import com.cookiecraftmods.roadbuilder.network.RoadNodeId;
import com.cookiecraftmods.roadbuilder.network.RoadPresetSnapshot;
import com.cookiecraftmods.roadbuilder.network.RoadSegment;
import com.cookiecraftmods.roadbuilder.network.RoadSegmentId;
import com.cookiecraftmods.roadbuilder.preset.LaneComponent;
import com.cookiecraftmods.roadbuilder.preset.LaneTravelDirection;
import com.cookiecraftmods.roadbuilder.preset.LaneType;
import com.cookiecraftmods.roadbuilder.preset.RoadPreset;
import com.cookiecraftmods.roadbuilder.preset.RoadMarkingPattern;
import com.cookiecraftmods.roadbuilder.preset.RoadSurfaceBand;
import com.cookiecraftmods.roadbuilder.preset.RoadSurfaceRole;
import com.cookiecraftmods.roadbuilder.preset.TrafficHandedness;
import com.cookiecraftmods.roadbuilder.test.MinecraftBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SmoothRoadTransitionMaterializerTest {
    private static final ResourceLocation PRESET_ID =
            MinecraftIds.id("roadbuilder", "transition_test");

    @BeforeAll
    static void bootstrapMinecraft() {
        MinecraftBootstrap.bootstrap();
    }

    @Test
    void fractionalTransitionLengthsIncludeTheEndpointWithoutSamplingPastIt() {
        var random = new java.util.Random(151774716);
        for (boolean reversed : new boolean[]{false, true}) {
            for (int i = 0; i < 60; i++) {
                double length = i == 0 ? 15.177471607775244 : 8 + random.nextDouble() * 15;
                RoadNodeId nodeId = new RoadNodeId(UUID.randomUUID());
                RoadNodeId farId = new RoadNodeId(UUID.randomUUID());
                RoadNode node = new RoadNode(nodeId, new RoadPoint(0.5, 64, 0.5));
                RoadPoint far = new RoadPoint(0.5 + length, 64, 0.5);
                RoadSegment narrow = segment(reversed ? far : node.position(),
                        reversed ? node.position() : far, reversed ? farId : nodeId,
                        reversed ? nodeId : farId, preset(7, 1));
                RoadSegment wide = segment(new RoadPoint(-40.5, 64, 0.5), node.position(),
                        new RoadNodeId(UUID.randomUUID()), nodeId, preset(15, 2));
                var result = org.junit.jupiter.api.Assertions.assertDoesNotThrow(() ->
                        new SmoothRoadTransitionMaterializer().plan(Level.OVERWORLD, node,
                                List.of(narrow, wide), 10000, 100000),
                        "fractional transition length " + length + ", reversed=" + reversed);
                var plan = assertInstanceOf(BlockPlanResult.Success.class, result).plan();
                assertTrue(plan.positions().contains(BlockPos.containing(far.x(), far.y(), far.z())),
                        "The final cross section must remain in the plan");
            }
        }
    }

    @Test
    void laneOffsetWidthChangesBlendFromTheActualWideRoadBoundary() {
        for (boolean reversed : new boolean[]{false, true}) {
            for (boolean wideCentered : new boolean[]{false, true}) {
                RoadNodeId nodeId = new RoadNodeId(UUID.randomUUID());
                RoadPoint wideEnd = new RoadPoint(0.5, 64, 0.5);
                RoadPoint narrowEnd = new RoadPoint(0.5, 64, 4.5);
                RoadNode node = new RoadNode(nodeId, wideCentered ? wideEnd : narrowEnd);
                RoadPoint wideFar = new RoadPoint(-50.5, 64, 0.5);
                RoadPoint narrowFar = new RoadPoint(50.5, 64, 4.5);
                RoadNodeId wideId = new RoadNodeId(UUID.randomUUID());
                RoadNodeId narrowId = new RoadNodeId(UUID.randomUUID());
                RoadSegment wide = segment(reversed ? wideEnd : wideFar, reversed ? wideFar : wideEnd,
                        reversed ? nodeId : wideId, reversed ? wideId : nodeId, preset(15, 2));
                RoadSegment narrow = segment(reversed ? narrowFar : narrowEnd, reversed ? narrowEnd : narrowFar,
                        reversed ? narrowId : nodeId, reversed ? nodeId : narrowId, preset(7, 1));
                assertTrue(SmoothRoadTransitionMaterializer.supports(node, List.of(narrow, wide)));
                var geometry = SmoothRoadTransitionMaterializer.transitionGeometry(node, narrow, wide, 24);
                assertEquals(wideEnd, geometry.start(), "Use the physical wide end cap, not the graph node");
                assertEquals(new RoadPoint(24.5, 64, 4.5), geometry.end());
                var plan = assertInstanceOf(BlockPlanResult.Success.class,
                        new SmoothRoadTransitionMaterializer().plan(Level.OVERWORLD, node,
                                List.of(narrow, wide), 10000, 100000)).plan();
                assertTrue(plan.positions().contains(new BlockPos(0, 64, -7)),
                        "The taper must cover the wide road's outer edge at the seam");
                assertTrue(plan.positions().contains(new BlockPos(12, 64, -2)),
                        "The missing side of the offset merge must taper gradually");
            }
        }
    }

    @Test
    void curvedTransitionMatchesTheRoadTangentAtBothEnds() {
        for (boolean reversed : new boolean[]{false, true}) {
            RoadNodeId nodeId = new RoadNodeId(UUID.randomUUID());
            RoadNodeId farId = new RoadNodeId(UUID.randomUUID());
            RoadNode node = new RoadNode(nodeId, new RoadPoint(0.5, 64.0, 0.5));
            RoadPoint far = new RoadPoint(40.5, 68.0, 20.5);
            var curve = new com.cookiecraftmods.roadbuilder.geometry.QuadraticBezierGeometry(
                    reversed ? far : node.position(),
                    new RoadPoint(20.5, 65.0, 0.5),
                    reversed ? node.position() : far);
            RoadSegment narrow = RoadSegment.path(
                    new RoadSegmentId(UUID.randomUUID()), new RoadId(UUID.randomUUID()),
                    reversed ? farId : nodeId, reversed ? nodeId : farId,
                    curve, PRESET_ID, 1, RoadPresetSnapshot.from(preset(7, 1)),
                    TrafficHandedness.RHT, List.of(new RoadLaneId(UUID.randomUUID())));
            RoadSegment wide = segment(new RoadPoint(-40.5, 64.0, 0.5), node.position(),
                    new RoadNodeId(UUID.randomUUID()), nodeId, preset(15, 2));
            var transition = SmoothRoadTransitionMaterializer.transitionGeometry(
                    node, narrow, wide, 20.0);
            var expected = curve.sample(reversed ? curve.length() - 20.0 : 20.0);
            var actual = transition.sample(transition.length());
            assertEquals(expected.position().x(), actual.position().x(), 1.0e-8);
            assertEquals(expected.position().y(), actual.position().y(), 1.0e-8);
            assertEquals(expected.position().z(), actual.position().z(), 1.0e-8);
            var tangent = expected.tangent().scale(reversed ? -1.0 : 1.0);
            assertEquals(tangent.x(), actual.tangent().x(), 1.0e-8);
            assertEquals(tangent.y(), actual.tangent().y(), 1.0e-8);
            assertEquals(tangent.z(), actual.tangent().z(), 1.0e-8);
            assertEquals(1.0, transition.sample(0.0).tangent().x(), 1.0e-8);
        }
    }

    @Test
    void widthTransitionUsesTheRoadPavementAndOneSurfacePerColumn() {
        var nodeId = RoadNodeId.create();
        var start = new RoadPoint(0.5, 64, 0.5);
        var node = new RoadNode(nodeId, start);
        var pavement = MinecraftIds.id("minecraft", "stone");
        var wide = segment(new RoadPoint(-35.5, 64, 0.5), start,
                RoadNodeId.create(), nodeId, preset(17, 1, pavement));
        var narrow = segment(start, new RoadPoint(38.5, 72, 0.5),
                nodeId, RoadNodeId.create(), preset(13, 1, pavement));

        var plan = assertInstanceOf(BlockPlanResult.Success.class,
                new SmoothRoadTransitionMaterializer().plan(Level.OVERWORLD, node,
                        List.of(wide, narrow), 10_000, 100_000)).plan();
        assertTrue(plan.blocks().stream().anyMatch(block -> block.targetState().is(Blocks.STONE)));
        assertFalse(plan.blocks().stream().anyMatch(block -> block.targetState().is(Blocks.GRAY_CONCRETE)));
        assertEquals(plan.affectedBlockCount(), plan.positions().stream()
                .map(position -> position.atY(0)).distinct().count());
    }

    @Test
    void widthTransitionDoesNotDipBelowTwoLevelEndCaps() {
        var nodeId = RoadNodeId.create();
        var start = new RoadPoint(0.5, 64, 0.5);
        var node = new RoadNode(nodeId, start);
        var wide = segment(new RoadPoint(-24.5, 69, 0.5), start,
                RoadNodeId.create(), nodeId, preset(17, 1));
        var narrow = segment(start, new RoadPoint(25.5, 64, 2.5),
                nodeId, RoadNodeId.create(), preset(13, 1));
        var geometry = SmoothRoadTransitionMaterializer.transitionGeometry(node, narrow, wide, 12);

        for (int index = 0; index <= 20; index++) {
            assertEquals(64, geometry.sample(geometry.length() * (index / 20.0)).position().y(), 1.0e-8);
        }
    }

    @Test
    void tapersAConnectedNarrowRoadIntoTheWiderCrossSection() {
        RoadNodeId nodeId = new RoadNodeId(UUID.randomUUID());
        RoadNode node = new RoadNode(nodeId, new RoadPoint(0.5, 64.0, 0.5));
        RoadSegment narrow = segment(
                new RoadPoint(-30.5, 64.0, 0.5),
                node.position(),
                new RoadNodeId(UUID.randomUUID()),
                nodeId,
                preset(7, 1)
        );
        RoadSegment wide = segment(
                node.position(),
                new RoadPoint(30.5, 64.0, 0.5),
                nodeId,
                new RoadNodeId(UUID.randomUUID()),
                preset(15, 2)
        );

        BlockPlacementPlan plan = assertInstanceOf(
                BlockPlanResult.Success.class,
                new SmoothRoadTransitionMaterializer().plan(
                        Level.OVERWORLD,
                        node,
                        List.of(narrow, wide),
                        10_000,
                        100_000
                )
        ).plan();

        assertTrue(SmoothRoadTransitionMaterializer.supports(
                node, List.of(narrow, wide)
        ));
        assertTrue(plan.positions().contains(new BlockPos(0, 64, 7)));
        assertTrue(plan.blocks().stream().anyMatch(block ->
                block.position().equals(new BlockPos(0, 64, 7))
                        && block.targetState().is(Blocks.SMOOTH_STONE)));
        assertTrue(plan.blocks().stream().anyMatch(block ->
                block.position().equals(new BlockPos(0, 64, 3))
                        && block.targetState().is(Blocks.GRAY_CONCRETE)));
        assertTrue(plan.positions().contains(new BlockPos(-12, 64, 5)));
        assertFalse(plan.positions().contains(new BlockPos(-12, 64, 7)));
        assertFalse(plan.positions().contains(new BlockPos(-24, 64, 5)));
    }

    @Test
    void roundsAWidthChangeThroughANinetyDegreeBend() {
        RoadNodeId nodeId = new RoadNodeId(UUID.randomUUID());
        RoadNode node = new RoadNode(nodeId, new RoadPoint(0.5, 64.0, 0.5));
        RoadSegment west = segment(
                new RoadPoint(-20.5, 64.0, 0.5),
                node.position(),
                new RoadNodeId(UUID.randomUUID()),
                nodeId,
                preset(7, 1)
        );
        RoadSegment south = segment(
                node.position(),
                new RoadPoint(0.5, 64.0, 20.5),
                nodeId,
                new RoadNodeId(UUID.randomUUID()),
                preset(15, 2)
        );

        List<RoadSegment> incident = List.of(west, south);
        assertTrue(SmoothRoadTransitionMaterializer.supports(node, incident));
        BlockPlacementPlan plan = assertInstanceOf(
                BlockPlanResult.Success.class,
                new SmoothRoadTransitionMaterializer().plan(
                        Level.OVERWORLD,
                        node,
                        incident,
                        10_000,
                        100_000
                )
        ).plan();
        assertTrue(plan.positions().stream().anyMatch(position ->
                position.getX() < 0 && position.getZ() < 0));

        BlockPlacementPlan corner = assertInstanceOf(
                BlockPlanResult.Success.class,
                new StraightRoadIntersectionMaterializer().plan(
                        Level.OVERWORLD,
                        node,
                        incident,
                        MinecraftIds.id("minecraft", "gray_concrete"),
                        MinecraftIds.id("minecraft", "smooth_stone"),
                        10_000,
                        100_000
                )
        ).plan();
        Map<BlockPos, BlockState> transitionStates = plan.blocks().stream()
                .collect(java.util.stream.Collectors.toMap(
                        PlannedBlock::position,
                        PlannedBlock::targetState
                ));
        assertTrue(corner.blocks().stream().anyMatch(block ->
                transitionStates.containsKey(block.position())
                        && !transitionStates.get(block.position()).equals(
                                block.targetState()
                        )));

        BlockPlacementPlan prepared = assertInstanceOf(
                BlockPlanResult.Success.class,
                new RoadTransitionPlanPreparer().plan(
                        Level.OVERWORLD,
                        node,
                        incident,
                        new FlatWorld(63),
                        position -> false,
                        ConstructionLimits.defaults()
                )
        ).plan();
        var curvedSurfacePositions = plan.positions();
        var fanOnlyPositions = corner.positions().stream()
                .filter(position -> position.getY() == 64)
                .filter(position -> !curvedSurfacePositions.contains(position))
                .toList();
        assertFalse(fanOnlyPositions.isEmpty());
        assertTrue(fanOnlyPositions.stream().noneMatch(
                prepared.positions()::contains
        ));
    }

    @Test
    void doubleLineKeepsBothStripesAndItsGapWhenDashedLinesEnd() {
        var asphalt = MinecraftIds.id("minecraft", "gray_concrete");
        var pavement = new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 3, asphalt);
        var edge = new RoadSurfaceBand(RoadSurfaceRole.PAVEMENT, 2, asphalt);
        var dashed = new RoadSurfaceBand(RoadSurfaceRole.MARKING, 1,
                MinecraftIds.id("minecraft", "yellow_concrete"), RoadMarkingPattern.DASHED);
        var doubleLine = new RoadSurfaceBand(RoadSurfaceRole.MARKING, 3,
                MinecraftIds.id("minecraft", "white_concrete"), RoadMarkingPattern.DOUBLE_CONTINUOUS);
        var lanes = List.of(new LaneComponent(LaneType.VEHICLE, 2, 3, LaneTravelDirection.FORWARD));
        var widePreset = new RoadPreset(RoadPreset.CURRENT_SCHEMA_VERSION, 1, 15, asphalt, lanes,
                List.of(edge, dashed, pavement, doubleLine, pavement, dashed, edge));
        var narrowPreset = new RoadPreset(RoadPreset.CURRENT_SCHEMA_VERSION, 1, 9, asphalt, lanes,
                List.of(pavement, doubleLine, pavement));
        var node = new RoadNode(new RoadNodeId(UUID.randomUUID()), new RoadPoint(0.5, 64, 0.5));
        var wide = segment(new RoadPoint(-30.5, 64, 0.5), node.position(),
                new RoadNodeId(UUID.randomUUID()), node.id(), widePreset);
        var narrow = segment(node.position(), new RoadPoint(30.5, 64, 0.5),
                node.id(), new RoadNodeId(UUID.randomUUID()), narrowPreset);

        var plan = assertInstanceOf(BlockPlanResult.Success.class, new SmoothRoadTransitionMaterializer()
                .plan(Level.OVERWORLD, node, List.of(wide, narrow), 10_000, 100_000)).plan();
        var blocks = plan.blocks().stream().collect(java.util.stream.Collectors.toMap(
                PlannedBlock::position, block -> block.targetState().getBlock()));
        for (int x = 0; x <= 18; x++) {
            assertEquals(Blocks.WHITE_CONCRETE, blocks.get(new BlockPos(x, 64, -1)));
            assertEquals(Blocks.GRAY_CONCRETE, blocks.get(new BlockPos(x, 64, 0)));
            assertEquals(Blocks.WHITE_CONCRETE, blocks.get(new BlockPos(x, 64, 1)));
        }
    }

    private static RoadPreset preset(int width, int sidewalkWidth) {
        return preset(width, sidewalkWidth, MinecraftIds.id("minecraft", "gray_concrete"));
    }

    private static RoadPreset preset(int width, int sidewalkWidth, ResourceLocation pavement) {
        int pavementWidth = width - sidewalkWidth * 2;
        return new RoadPreset(
                RoadPreset.CURRENT_SCHEMA_VERSION,
                1,
                width,
                MinecraftIds.id("minecraft", "gray_concrete"),
                List.of(new LaneComponent(
                        LaneType.VEHICLE,
                        Math.min(3.0, pavementWidth),
                        0.0,
                        LaneTravelDirection.FORWARD
                )),
                List.of(
                        new RoadSurfaceBand(
                                RoadSurfaceRole.SIDEWALK,
                                sidewalkWidth,
                                MinecraftIds.id("minecraft", "smooth_stone")
                        ),
                        new RoadSurfaceBand(
                                RoadSurfaceRole.PAVEMENT,
                                pavementWidth,
                                pavement
                        ),
                        new RoadSurfaceBand(
                                RoadSurfaceRole.SIDEWALK,
                                sidewalkWidth,
                                MinecraftIds.id("minecraft", "smooth_stone")
                        )
                )
        );
    }

    private static RoadSegment segment(
            RoadPoint start,
            RoadPoint end,
            RoadNodeId startId,
            RoadNodeId endId,
            RoadPreset preset
    ) {
        return RoadSegment.straight(
                new RoadSegmentId(UUID.randomUUID()),
                new RoadId(UUID.randomUUID()),
                startId,
                endId,
                new StraightGeometry(start, end),
                PRESET_ID,
                preset.revision(),
                RoadPresetSnapshot.from(preset),
                TrafficHandedness.RHT,
                List.of(new RoadLaneId(UUID.randomUUID()))
        );
    }

    private static final class FlatWorld implements PlacementBlockWorld {
        private final int groundY;

        private FlatWorld(int groundY) {
            this.groundY = groundY;
        }

        @Override
        public ResourceKey<Level> dimension() {
            return Level.OVERWORLD;
        }

        @Override
        public BlockState blockState(BlockPos position) {
            return position.getY() <= groundY
                    ? Blocks.STONE.defaultBlockState()
                    : Blocks.AIR.defaultBlockState();
        }

        @Override
        public boolean hasBlockEntity(BlockPos position) {
            return false;
        }

        @Override
        public boolean setBlockState(BlockPos position, BlockState state) {
            return true;
        }
    }
}
