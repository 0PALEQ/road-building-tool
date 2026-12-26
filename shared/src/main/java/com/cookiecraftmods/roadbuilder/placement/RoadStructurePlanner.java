package com.cookiecraftmods.roadbuilder.placement;

import com.cookiecraftmods.roadbuilder.geometry.PathSample;
import com.cookiecraftmods.roadbuilder.preset.RoadSurfaceBand;
import com.cookiecraftmods.roadbuilder.preset.RoadSurfaceRole;
import com.cookiecraftmods.roadbuilder.preset.LaneComponent;
import com.cookiecraftmods.roadbuilder.geometry.ReferenceGeometry;
import com.cookiecraftmods.roadbuilder.geometry.RoadPoint;
import com.cookiecraftmods.roadbuilder.geometry.RoadVector;
import com.cookiecraftmods.roadbuilder.RoadBuilder;
import com.cookiecraftmods.roadbuilder.network.RoadId;
import com.cookiecraftmods.roadbuilder.network.RoadSegment;
import com.cookiecraftmods.roadbuilder.network.RoadStructureSettings;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CrossCollisionBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.Predicate;

public final class RoadStructurePlanner {
    public static final int MAXIMUM_TERRAIN_FILL_HEIGHT = 5;
    public static final int MAXIMUM_SOLID_BASE_HEIGHT = 8;
    public static final int DECK_THICKNESS = 2;
    public static final int MAXIMUM_GROUND_SCAN_DEPTH = 128;

    private static final int PAIRED_PIER_MINIMUM_ROAD_WIDTH = 24;
    private static final double PIER_SPACING = 20.0;
    private static final double PIER_END_INSET = 2.0;

    private static final int CUT_WALL_HEIGHT =
            RoadTunnelPlanner.FREE_HEIGHT + 2;
    private static final int MINIMUM_EXPOSED_HEIGHT = 2;
    private static final int MINIMUM_RETAINING_HEIGHT = 5;
    private static final int AT_GRADE_ROAD_GAP = 1;
    static final int MAXIMUM_PRESET_RAILING_EDGE_DISTANCE = 2;
    private static final int[][] CARDINAL_DIRECTIONS = {
            {1, 0}, {-1, 0}, {0, 1}, {0, -1}
    };

    private final RoadStructureMaterialSet materials;

    public RoadStructurePlanner() {
        this(RoadStructureMaterialSet.standard());
    }

    public RoadStructurePlanner(RoadStructureMaterialSet materials) {
        this.materials = Objects.requireNonNull(materials, "materials");
    }

    public BlockPlanResult addStructures(
            BlockPlacementPlan surfacePlan,
            PlacementBlockWorld world,
            int maximumAffectedBlocks
    ) {
        return addStructures(
                surfacePlan,
                world,
                List.of(),
                position -> false,
                maximumAffectedBlocks
        );
    }

    public BlockPlanResult addStructures(
            BlockPlacementPlan surfacePlan,
            PlacementBlockWorld world,
            ReferenceGeometry geometry,
            int roadWidth,
            Predicate<BlockPos> existingRoadPosition,
            int maximumAffectedBlocks
    ) {
        List<StructureSpan> spans = geometry == null
                ? List.of()
                : List.of(new StructureSpan(geometry, roadWidth));
        return addStructures(
                surfacePlan,
                world,
                spans,
                existingRoadPosition,
                maximumAffectedBlocks
        );
    }

    public BlockPlanResult addStructures(
            BlockPlacementPlan surfacePlan,
            PlacementBlockWorld world,
            List<StructureSpan> spans,
            Predicate<BlockPos> existingRoadPosition,
            int maximumAffectedBlocks
    ) {
        return addStructures(surfacePlan, world, spans, existingRoadPosition, maximumAffectedBlocks, false);
    }

    public BlockPlanResult addJunctionStructures(BlockPlacementPlan surfacePlan, PlacementBlockWorld world,
            List<StructureSpan> spans, Predicate<BlockPos> existingRoadPosition, int maximumAffectedBlocks) {
        return addStructures(surfacePlan, world, spans, existingRoadPosition, maximumAffectedBlocks, true);
    }

    private BlockPlanResult addStructures(BlockPlacementPlan surfacePlan, PlacementBlockWorld world,
            List<StructureSpan> spans, Predicate<BlockPos> existingRoadPosition, int maximumAffectedBlocks,
            boolean junction) {
        Objects.requireNonNull(surfacePlan, "surfacePlan");
        Objects.requireNonNull(world, "world");
        spans = List.copyOf(Objects.requireNonNull(spans, "spans"));
        Objects.requireNonNull(existingRoadPosition, "existingRoadPosition");
        if (!surfacePlan.dimension().equals(world.dimension())) {
            throw new IllegalArgumentException("plan and world dimensions differ");
        }
        if (maximumAffectedBlocks < 1) {
            throw new IllegalArgumentException(
                    "maximumAffectedBlocks must be positive"
            );
        }

        Map<GroundKey, Ground> groundCache = new HashMap<>();
        RoadStructureProfile profile = new RoadStructureProfile(spans);
        Map<BlockPos, RoadStructureProfile.Location> locations = structureLocations(surfacePlan, spans, profile);
        Map<BlockPos, Support> supports = supportProfile(
                surfacePlan, profile, locations, world, existingRoadPosition, groundCache);
        surfacePlan = prepareStructureSurface(surfacePlan, spans, world, existingRoadPosition, supports);
        if (world instanceof MaterializationRebuildWorld materialized) {
            materialized.recordPierClearanceSurfaces(surfacePlan);
        }
        Map<BlockPos, PlannedBlock> targets = new LinkedHashMap<>();
        Set<BlockPos> surfacePositions = new HashSet<>();
        Set<BlockPos> roadSurfacePositions = new HashSet<>();
        Set<HorizontalColumn> footprint = new HashSet<>();
        for (PlannedBlock block : surfacePlan.blocks()) {
            targets.put(block.position(), block);
            surfacePositions.add(block.position());
            if (!block.targetState().isAir()) {
                roadSurfacePositions.add(block.position());
                footprint.add(new HorizontalColumn(
                        block.position().getX(),
                        block.position().getZ()
                ));
            }
        }

        Set<BlockPos> sunkenSurfaces = new HashSet<>(SunkenRoadPlanner.surfacePositions(surfacePlan, spans));
        var embankments = new PriorityQueue<>(Comparator.comparingInt(EmbankmentCandidate::topY).reversed()
                .thenComparingInt(EmbankmentCandidate::lowestTopY)
                .thenComparing(EmbankmentCandidate::origin));
        Set<BlockPos> railingSurfacePositions = new HashSet<>();
        Map<BlockPos, RoadStructureProfile.Location> quayRailings = new HashMap<>();
        Set<BlockPos> deckSurfaces = new HashSet<>();
        Map<BlockPos, Boolean> cutWalls = new HashMap<>();
        Set<BlockPos> basicCutWalls = new HashSet<>();
        for (PlannedBlock surface : surfacePlan.blocks()) {
            if (surface.targetState().isAir()) {
                continue;
            }
            BlockPos position = surface.position();
            var location = locations.get(position);
            var settings = location == null ? RoadStructureSettings.LEGACY : location.settings();
            var type = settings.type();
            Ground ground = groundBelow(position, world, existingRoadPosition, groundCache, settings.forcesTerrain());
            int verticalGap = position.getY() - ground.position().getY();
            boolean edge = isEdge(position, footprint);
            boolean sideEdge = isSideEdge(position, footprint, spans);
            boolean roadBelow = ground.roadSurface() && verticalGap > AT_GRADE_ROAD_GAP;
            boolean besideLowerRoad = false;
            for (int[] direction : CARDINAL_DIRECTIONS) {
                Ground adjacent = groundBelow(position.offset(direction[0], 0, direction[1]),
                        world, existingRoadPosition, groundCache, settings.forcesTerrain());
                if (adjacent.roadSurface()
                        && position.getY() - adjacent.position().getY() > AT_GRADE_ROAD_GAP) {
                    besideLowerRoad = true;
                }
            }
            Support support = supports.get(position);
            boolean deck = support == Support.DECK;
            boolean quay = sideEdge && location != null && (location.quayAt(0, 0)
                    || location.span().roadWidth() == 1 && settings.quaySide() != RoadStructureSettings.QuaySide.NONE);
            if (sideEdge && (type == RoadStructureSettings.Type.SOLID_BASE || quay)) {
                railingSurfacePositions.add(position);
            }
            if (quay) {
                quayRailings.put(position, location);
                if (!addQuayWall(targets, surfacePositions, position, location, spans, footprint,
                        world, existingRoadPosition, groundCache, maximumAffectedBlocks)) {
                    return failure();
                }
            }
            if (type == RoadStructureSettings.Type.BASIC) {
                sunkenSurfaces.add(position);
            }
            // Clear vegetation below the deck without treating trunks as foundations.
            for (int y = position.getY() - 1; y > ground.position().getY(); y--) {
                BlockPos obstacle = new BlockPos(position.getX(), y, position.getZ());
                if (!existingRoadPosition.test(obstacle) && !world.hasBlockEntity(obstacle)
                        && isVegetation(world.blockState(obstacle)) && !isRoadDecoration(world, obstacle)
                        && !put(targets, surfacePositions, obstacle, Blocks.AIR.defaultBlockState(),
                        maximumAffectedBlocks)) return failure();
            }

            if (deck) {
                deckSurfaces.add(position);
                int deckFloor = ground.position().getY();
                if (roadBelow && type != RoadStructureSettings.Type.LEGACY
                        && type != RoadStructureSettings.Type.VIADUCT) {
                    deckFloor += RoadOverpassPlanner.MINIMUM_FREE_HEIGHT;
                    if (position.getY() <= deckFloor) {
                        RoadBuilder.LOGGER.warn(
                                "Rejected road crossing: surface={}, lowerRoad={}, freeHeight={}, required={}",
                                position.toShortString(), ground.position().toShortString(),
                                verticalGap - 1, RoadOverpassPlanner.MINIMUM_FREE_HEIGHT);
                        return new BlockPlanResult.Failure(BlockPlanFailureCode.EXCAVATION_OBSTRUCTED);
                    }
                } else if (type == RoadStructureSettings.Type.VIADUCT
                        && !existingRoadPosition.test(ground.position())) {
                    deckFloor = Math.max(world.minimumBuildHeight() - 1,
                            Math.min(deckFloor, position.getY() - DECK_THICKNESS - 1));
                }
                if (!addDeck(
                        targets,
                        surfacePositions,
                        position,
                        deckFloor,
                        sideEdge,
                        maximumAffectedBlocks
                )) {
                    return failure();
                }
                railingSurfacePositions.add(position);
                if (type == RoadStructureSettings.Type.LEGACY
                        && besideLowerRoad && !roadBelow && ground.solid() && !ground.fluidEncountered()) {
                    for (int y = position.getY() - 1;
                            y > ground.position().getY(); y--) {
                        BlockPos wall = new BlockPos(position.getX(), y, position.getZ());
                        if (!existingRoadPosition.test(wall)
                                && !put(targets, surfacePositions, wall, materials.retainingWall(),
                                maximumAffectedBlocks)) return failure();
                    }
                }
            } else if (verticalGap > 1) {
                if (sideEdge && support == Support.SOLID_BASE) {
                    railingSurfacePositions.add(position);
                }
                boolean wall = settings.quaySide() == RoadStructureSettings.QuaySide.BOTH
                        || quay || type != RoadStructureSettings.Type.SOLID_BASE
                        && (besideLowerRoad || sideEdge && support == Support.SOLID_BASE);
                BlockState state;
                if (wall) {
                    state = materials.retainingWall();
                } else if (type == RoadStructureSettings.Type.SOLID_BASE) {
                    state = solidBaseMaterial(location.span(), position);
                } else {
                    state = support == Support.EMBANKMENT ? materials.terrainFill() : materials.reinforcedBase();
                }
                for (int y = position.getY() - 1;
                        y > ground.position().getY();
                        y--) {
                    BlockPos supportBlock = new BlockPos(
                            position.getX(),
                            y,
                            position.getZ()
                    );
                    if (existingRoadPosition.test(supportBlock)) {
                        continue;
                    }
                    if (!put(
                            targets,
                            surfacePositions,
                            supportBlock,
                            state,
                            maximumAffectedBlocks
                    )) {
                        return failure();
                    }
                }
            }
            if (edge
                    && support == Support.EMBANKMENT
                    && type != RoadStructureSettings.Type.TUNNEL
                    && !besideLowerRoad
                    && (verticalGap > 1 || settings.forcesTerrain())) {
                int lowestTopY = settings.forcesTerrain() ? world.minimumBuildHeight() + 1
                        : position.getY() - Math.min(verticalGap, MAXIMUM_TERRAIN_FILL_HEIGHT) + 1;
                addEmbankmentNeighbors(embankments, footprint,
                        new EmbankmentCandidate(position, position, location, lowestTopY));
            }

            if (sideEdge && !settings.sunkenRoad()
                    && !deck
                    && !roadBelow
                    && !ground.fluidEncountered()
                    && (type == RoadStructureSettings.Type.BASIC
                    || type == RoadStructureSettings.Type.LEGACY
                            && !sunkenSurfaces.contains(position) && verticalGap <= MAXIMUM_SOLID_BASE_HEIGHT)) {
                collectCutWalls(cutWalls, basicCutWalls, position, footprint, spans, world,
                        existingRoadPosition, type == RoadStructureSettings.Type.BASIC);
            }
        }

        profile.mergeShortRuns(cutWalls, (position, buildWall) -> buildWall
                ? hasCutTerrain(position, 1, world, existingRoadPosition)
                : !hasCutTerrain(position, basicCutWalls.contains(position) ? MINIMUM_RETAINING_HEIGHT * 2
                        : RoadTunnelPlanner.FREE_HEIGHT + 1, world, existingRoadPosition));
        if (!addCutWalls(targets, surfacePositions, cutWalls, basicCutWalls, world,
                existingRoadPosition, maximumAffectedBlocks)) {
            return failure();
        }

        Set<BlockPos> barrierPositions = barrierPositions(
                railingSurfacePositions,
                quayRailings,
                roadSurfacePositions,
                spans,
                world,
                existingRoadPosition,
                junction
        );
        // A terrain cut wall beside the road is not an exposed drop.
        barrierPositions.removeIf(position -> {
            PlannedBlock curb = targets.get(position.below());
            return (curb != null && !curb.targetState().isAir())
                    || (cutWalls.containsKey(position.below())
                    && hasCutTerrain(position.below(), 1, world, existingRoadPosition));
        });
        Set<BlockPos> presetBarriers = new HashSet<>();
        for (StructureSpan span : junction ? List.<StructureSpan>of() : spans) {
            int column = 0;
            for (RoadSurfaceBand band : span.surfaceBands()) {
                if (band.role() == RoadSurfaceRole.RAILING) {
                    Set<BlockPos> bandPositions = new HashSet<>();
                    for (int index = 0; index < band.width(); index++) {
                        addBarrierPath(bandPositions, span.geometry(),
                                (span.roadWidth() - 1) / 2.0 - column - index);
                    }
                    bandPositions = alignToSurface(bandPositions, roadSurfacePositions);
                    if (column == 0 || column + band.width() == span.roadWidth()) {
                        bandPositions.removeIf(position -> !isExposedHorizontalEdge(
                                position, roadSurfacePositions, existingRoadPosition));
                    }
                    bandPositions.removeIf(position -> {
                        PlannedBlock base = targets.get(position);
                        return base == null || !matchesBandMaterial(base.targetState(), band);
                    });
                    presetBarriers.addAll(bandPositions);
                }
                column += band.width();
            }
        }
        presetBarriers.retainAll(roadSurfacePositions);
        Predicate<BlockPos> vehicleLane = position -> profile.occupiesVehicleLane(position)
                || world instanceof MaterializationRebuildWorld materialized
                && materialized.occupiesExistingVehicleLane(position, 0);
        presetBarriers.removeIf(vehicleLane);
        barrierPositions.removeIf(position -> vehicleLane.test(position.below()));
        // A joining span can also put a preset railing beside an automatic one.
        barrierPositions.removeIf(position -> {
            for (int[] direction : CARDINAL_DIRECTIONS) {
                if (presetBarriers.contains(position.below().offset(
                        direction[0], 0, direction[1]))) {
                    return true;
                }
            }
            return false;
        });
        presetBarriers.stream().map(BlockPos::above).forEach(barrierPositions::add);
        if (!addBarriers(
                targets,
                surfacePositions,
                barrierPositions,
                roadSurfacePositions,
                world,
                existingRoadPosition,
                maximumAffectedBlocks
        )) {
            return failure();
        }

        if (!addEmbankments(
                targets,
                surfacePositions,
                embankments,
                footprint,
                world,
                existingRoadPosition,
                groundCache,
                maximumAffectedBlocks
        )) {
            return failure();
        }
        for (StructureSpan span : spans) {
            if (!addPillars(
                    targets,
                    surfacePositions,
                    span.geometry(),
                    span.roadWidth(),
                    span.structure().type() == RoadStructureSettings.Type.VIADUCT,
                    world,
                    existingRoadPosition,
                    footprint,
                    deckSurfaces,
                    groundCache,
                    maximumAffectedBlocks
            )) {
                return failure();
            }
        }
        basicCutWalls.removeIf(position -> !cutWalls.getOrDefault(position, false));
        if (!clearObstructingBarriers(targets, surfacePositions, roadSurfacePositions, world,
                existingRoadPosition, junction ? position -> true : profile::occupiesVehicleLane,
                maximumAffectedBlocks)) {
            return failure();
        }
        if (!clearRaisedRailings(targets, surfacePositions, roadSurfacePositions, sunkenSurfaces,
                world, existingRoadPosition, maximumAffectedBlocks)) {
            return failure();
        }
        return new SunkenRoadPlanner().excavate(BlockPlacementPlan.create(
                surfacePlan.dimension(), targets.values()), sunkenSurfaces, basicCutWalls,
                world, existingRoadPosition, maximumAffectedBlocks);
    }

    boolean isBarrier(BlockState state) {
        return state != null && state.is(materials.barrier().getBlock());
    }

    private boolean clearObstructingBarriers(Map<BlockPos, PlannedBlock> targets, Set<BlockPos> surfacePositions,
            Set<BlockPos> roadSurfacePositions, PlacementBlockWorld world, Predicate<BlockPos> existingRoad,
            Predicate<BlockPos> needsClearance, int maximumAffectedBlocks) {
        for (BlockPos floor : roadSurfacePositions) {
            BlockPos rail = floor.above();
            if (roadSurfacePositions.contains(rail) || !existingRoad.test(rail)
                    || !isBarrier(world.blockState(rail)) || !needsClearance.test(floor)) {
                continue;
            }
            BlockPos cap = rail.above();
            if (!put(targets, surfacePositions, rail, Blocks.AIR.defaultBlockState(), maximumAffectedBlocks)
                    || (existingRoad.test(cap) && isBarrierCap(world.blockState(cap))
                    && !put(targets, surfacePositions, cap, Blocks.AIR.defaultBlockState(), maximumAffectedBlocks))) {
                return false;
            }
        }
        return true;
    }

    private boolean clearRaisedRailings(Map<BlockPos, PlannedBlock> targets, Set<BlockPos> surfacePositions,
            Set<BlockPos> roadSurfacePositions, Set<BlockPos> cutSurfaces, PlacementBlockWorld world,
            Predicate<BlockPos> existingRoad, int maximumAffectedBlocks) {
        for (BlockPos floor : cutSurfaces) {
            BlockPos base = floor.above();
            BlockPos rail = base.above();
            BlockPos cap = rail.above();
            if (roadSurfacePositions.contains(base) || roadSurfacePositions.contains(rail)
                    || !existingRoad.test(base) || !existingRoad.test(rail)
                    || !isBarrier(world.blockState(rail))) {
                continue;
            }
            BlockState foundation = world.blockState(base);
            if (!foundation.is(materials.deckFascia().getBlock())
                    && !(foundation.getBlock() instanceof SlabBlock
                    && foundation.getValue(SlabBlock.TYPE) == SlabType.DOUBLE)) {
                continue;
            }
            // A narrow railing can straddle the lower side of a half-block road connection.
            if (!put(targets, surfacePositions, base, Blocks.AIR.defaultBlockState(), maximumAffectedBlocks)
                    || !put(targets, surfacePositions, rail, Blocks.AIR.defaultBlockState(), maximumAffectedBlocks)
                    || (existingRoad.test(cap) && isBarrierCap(world.blockState(cap))
                    && !put(targets, surfacePositions, cap, Blocks.AIR.defaultBlockState(), maximumAffectedBlocks))) {
                return false;
            }
        }
        return true;
    }

    boolean isBarrierCap(BlockState state) {
        return state != null && state.is(materials.barrierCap().getBlock());
    }

    boolean isLandscaping(BlockState state) {
        // Junctions can reshape fill, walls, and railings planned for their approaches.
        return state.is(materials.terrainFill().getBlock())
                || state.is(materials.embankmentSurface().getBlock())
                || state.is(materials.retainingWall().getBlock())
                || state.is(materials.barrier().getBlock())
                || state.is(materials.barrierCap().getBlock());
    }

    /** Adapts median and railing surfaces to their supporting structures before layer merging. */
    public BlockPlacementPlan prepareStructureSurface(
            BlockPlacementPlan surface, List<StructureSpan> spans,
            PlacementBlockWorld world, Predicate<BlockPos> existingRoadPosition
    ) {
        boolean hasGrassMedian = spans.stream().flatMap(span -> span.surfaceBands().stream())
                .anyMatch(band -> band.role() == RoadSurfaceRole.GRASS_MEDIAN);
        RoadStructureProfile profile = new RoadStructureProfile(spans);
        Map<BlockPos, Support> supports = hasGrassMedian
                ? supportProfile(surface, profile, structureLocations(surface, spans, profile),
                        world, existingRoadPosition, new HashMap<>())
                : Map.of();
        return prepareStructureSurface(surface, spans, world, existingRoadPosition, supports);
    }

    private BlockPlacementPlan prepareStructureSurface(
            BlockPlacementPlan surface, List<StructureSpan> spans,
            PlacementBlockWorld world, Predicate<BlockPos> existingRoadPosition,
            Map<BlockPos, Support> supports
    ) {
        surface = prepareBridgeMedians(surface, spans, supports);
        Map<BlockPos, PlannedBlock> blocks = new LinkedHashMap<>();
        surface.blocks().forEach(block -> blocks.put(block.position(), block));
        Set<BlockPos> footprint = surface.blocks().stream()
                .filter(block -> !block.targetState().isAir())
                .map(PlannedBlock::position).collect(java.util.stream.Collectors.toSet());
        for (StructureSpan span : spans) {
            RoadSurfaceBand pavement = span.surfaceBands().stream()
                    .filter(band -> band.role() == RoadSurfaceRole.PAVEMENT)
                    .findFirst().orElse(null);
            if (pavement == null) {
                continue;
            }
            int column = 0;
            for (RoadSurfaceBand band : span.surfaceBands()) {
                if (band.role() == RoadSurfaceRole.RAILING) {
                    Set<BlockPos> positions = new HashSet<>();
                    for (int index = 0; index < band.width(); index++) {
                        addBarrierPath(positions, span.geometry(),
                                (span.roadWidth() - 1) / 2.0 - column - index);
                    }
                    positions = alignToSurface(positions, footprint);
                    boolean edge = column == 0 || column + band.width() == span.roadWidth();
                    for (BlockPos position : positions) {
                        PlannedBlock base = blocks.get(position);
                        if (base == null || !matchesBandMaterial(base.targetState(), band)) {
                            continue;
                        }
                        BlockState old = world.blockState(position);
                        boolean existingPavement = existingRoadPosition.test(position)
                                && !old.isAir() && !matchesBandMaterial(old, band);
                        boolean buriedEdge = edge && !isExposedHorizontalEdge(
                                position, footprint, existingRoadPosition);
                        BlockState state = base.targetState();
                        if (existingPavement) {
                            state = old;
                        } else if (buriedEdge) {
                            state = RoadBlockStateFactory.solid(
                                    BuiltInRegistries.BLOCK.get(pavement.block()));
                            if (base.targetState().getBlock() instanceof SlabBlock
                                    && base.targetState().getValue(SlabBlock.TYPE) == SlabType.BOTTOM) {
                                state = RoadBlockStateFactory.slabCompanion(state)
                                        .map(slab -> slab.setValue(SlabBlock.TYPE, SlabType.BOTTOM))
                                        .orElse(state);
                            }
                        } else if (state.getBlock() instanceof SlabBlock) {
                            state = state.setValue(SlabBlock.TYPE, SlabType.DOUBLE);
                        }
                        blocks.put(position, new PlannedBlock(position, state));
                    }
                }
                column += band.width();
            }
        }
        return BlockPlacementPlan.create(surface.dimension(), blocks.values());
    }

    private BlockPlacementPlan prepareBridgeMedians(
            BlockPlacementPlan surface, List<StructureSpan> spans, Map<BlockPos, Support> supports
    ) {
        if (spans.stream().flatMap(span -> span.surfaceBands().stream())
                .noneMatch(band -> band.role() == RoadSurfaceRole.GRASS_MEDIAN)) {
            return surface;
        }
        Map<BlockPos, PlannedBlock> blocks = new LinkedHashMap<>();
        surface.blocks().forEach(block -> blocks.put(block.position(), block));
        for (StructureSpan span : spans) {
            BlockState replacement = span.surfaceBands().stream()
                    .filter(band -> band.role() == RoadSurfaceRole.CONCRETE_MEDIAN)
                    .findFirst().map(band -> RoadBlockStateFactory.solid(
                            BuiltInRegistries.BLOCK.get(band.block())))
                    .orElse(materials.deckFascia());
            int column = 0;
            for (RoadSurfaceBand band : span.surfaceBands()) {
                if (band.role() == RoadSurfaceRole.GRASS_MEDIAN) {
                    Set<BlockPos> candidates = new HashSet<>();
                    for (int index = 0; index < band.width(); index++) {
                        addBarrierPath(candidates, span.geometry(),
                                (span.roadWidth() - 1) / 2.0 - column - index);
                    }
                    for (BlockPos position : candidates) {
                        PlannedBlock block = blocks.get(position);
                        if (block == null || !matchesBandMaterial(block.targetState(), band)) {
                            continue;
                        }
                        if (supports.get(position) == Support.DECK) {
                            BlockState state = replacement;
                            if (block.targetState().getBlock() instanceof SlabBlock
                                    && block.targetState().getValue(SlabBlock.TYPE) == SlabType.BOTTOM) {
                                state = RoadBlockStateFactory.slabCompanion(state)
                                        .map(slab -> slab.setValue(SlabBlock.TYPE, SlabType.BOTTOM))
                                        .orElse(state);
                            }
                            blocks.put(position, new PlannedBlock(position, state));
                        }
                    }
                }
                column += band.width();
            }
        }
        return BlockPlacementPlan.create(surface.dimension(), blocks.values());
    }

    static boolean matchesBandMaterial(BlockState state, RoadSurfaceBand band) {
        return band.blockSet().stream().anyMatch(id -> {
            BlockState material = BuiltInRegistries.BLOCK.get(id).defaultBlockState();
            return state.is(material.getBlock()) || RoadBlockStateFactory.slabCompanion(material)
                    .map(slab -> state.is(slab.getBlock())).orElse(false);
        });
    }

    private boolean addDeck(
            Map<BlockPos, PlannedBlock> targets,
            Set<BlockPos> surfacePositions,
            BlockPos surface,
            int groundY,
            boolean sideEdge,
            int maximumAffectedBlocks
    ) {
        for (int depth = 1; depth <= DECK_THICKNESS; depth++) {
            int y = surface.getY() - depth;
            if (y <= groundY) {
                break;
            }
            if (depth == DECK_THICKNESS && sideEdge) {
                continue;
            }
            BlockState state = depth == 1
                    ? sideEdge
                            ? materials.deckFascia()
                            : materials.deckCore()
                    : materials.deckSoffit();
            if (!put(
                    targets,
                    surfacePositions,
                    new BlockPos(surface.getX(), y, surface.getZ()),
                    state,
                    maximumAffectedBlocks
            )) {
                return false;
            }
        }
        return true;
    }

    private boolean addBarriers(
            Map<BlockPos, PlannedBlock> targets,
            Set<BlockPos> surfacePositions,
            Set<BlockPos> barrierPositions,
            Set<BlockPos> roadSurfacePositions,
            PlacementBlockWorld world,
            Predicate<BlockPos> existingRoadPosition,
            int maximumAffectedBlocks
    ) {
        for (BlockPos position : barrierPositions) {
            PlannedBlock base = targets.get(position.below());
            if (base != null && base.targetState().getBlock() instanceof SlabBlock) {
                targets.put(base.position(), new PlannedBlock(base.position(),
                        base.targetState().setValue(SlabBlock.TYPE, SlabType.DOUBLE)));
            }
            // Carry the fascia out beneath the railing and up to road level.
            // A full curb supports the bars even beside a bottom-slab surface.
            if (!surfacePositions.contains(position.below())
                    && (!put(targets, surfacePositions, position.below(2),
                    materials.deckFascia(), maximumAffectedBlocks)
                    || !put(targets, surfacePositions, position.below(),
                    materials.deckFascia(), maximumAffectedBlocks))) {
                return false;
            }
            BlockState state = materials.barrier();
            if (state.is(Blocks.IRON_BARS)) {
                state = state
                        .setValue(
                                CrossCollisionBlock.NORTH,
                                barrierPositions.contains(position.north())
                        )
                        .setValue(
                                CrossCollisionBlock.EAST,
                                barrierPositions.contains(position.east())
                        )
                        .setValue(
                                CrossCollisionBlock.SOUTH,
                                barrierPositions.contains(position.south())
                        )
                        .setValue(
                                CrossCollisionBlock.WEST,
                                barrierPositions.contains(position.west())
                        );
            }
            if (!put(
                    targets,
                    surfacePositions,
                    position,
                    state,
                    maximumAffectedBlocks
            ) || !put(
                    targets,
                    surfacePositions,
                    position.above(),
                    materials.barrierCap(),
                    maximumAffectedBlocks
            )) {
                return false;
            }
        }
        for (BlockPos surface : roadSurfacePositions) {
            BlockPos barrier = surface.above();
            if (!barrierPositions.contains(barrier) && existingRoadPosition.test(barrier)) {
                BlockState aboveSurface = world.blockState(barrier);
                // The new surface can replace the bars of a lower road at a half-block transition.
                boolean capOfReplacedBarrier = isBarrierCap(aboveSurface)
                        && existingRoadPosition.test(surface) && isBarrier(world.blockState(surface));
                if ((isBarrier(aboveSurface) || capOfReplacedBarrier)
                        && !put(targets, surfacePositions, barrier, Blocks.AIR.defaultBlockState(), maximumAffectedBlocks)) {
                    return false;
                }
            }
            BlockPos cap = barrier.above();
            if (!barrierPositions.contains(barrier)
                    && existingRoadPosition.test(cap)
                    && world.blockState(cap).is(
                            materials.barrierCap().getBlock()
                    )
                    && !put(
                            targets,
                            surfacePositions,
                            cap,
                            Blocks.AIR.defaultBlockState(),
                            maximumAffectedBlocks
                    )) {
                return false;
            }
        }
        return true;
    }

    private Set<BlockPos> barrierPositions(
            Set<BlockPos> railingSurfacePositions,
            Map<BlockPos, RoadStructureProfile.Location> quayRailings,
            Set<BlockPos> roadSurfacePositions,
            List<StructureSpan> spans,
            PlacementBlockWorld world,
            Predicate<BlockPos> existingRoadPosition,
            boolean junction
    ) {
        Set<BlockPos> candidates = new HashSet<>();
        Set<BlockPos> outerEdges = new HashSet<>();
        Set<HorizontalColumn> footprint = new HashSet<>();
        for (BlockPos surface : roadSurfacePositions) {
            footprint.add(new HorizontalColumn(surface.getX(), surface.getZ()));
        }
        for (BlockPos surface : railingSurfacePositions) {
            var quay = quayRailings.get(surface);
            for (int[] direction : CARDINAL_DIRECTIONS) {
                if (quay != null && !quay.quayAt(direction[0], direction[1])) {
                    continue;
                }
                BlockPos outer = surface.offset(direction[0], 0, direction[1]);
                boolean existingLedge = existingRoadPosition.test(outer)
                        && world.blockState(outer).equals(materials.deckFascia())
                        && existingRoadPosition.test(outer.above())
                        && world.blockState(outer.above()).is(
                                materials.barrier().getBlock());
                boolean occupied = existingRoadPosition.test(outer)
                        || existingRoadPosition.test(outer.below())
                        || existingRoadPosition.test(outer.above())
                        || existingRoadPosition.test(outer.above(2));
                if (!footprint.contains(new HorizontalColumn(
                        outer.getX(), outer.getZ()))
                        && !isEndDirection(surface, direction, spans)
                        && (existingLedge || !occupied)) {
                    outerEdges.add(outer);
                }
            }
        }
        if (spans.isEmpty()) {
            candidates.addAll(outerEdges);
        } else {
            for (StructureSpan span : spans) {
                addAutomaticBarrierPaths(candidates, span, junction);
            }
            candidates = alignToSurface(candidates, outerEdges);
        }
        candidates.removeIf(position -> !isExposedHorizontalEdge(
                position,
                roadSurfacePositions,
                existingRoadPosition
        ));
        return candidates.stream()
                .map(BlockPos::above)
                .collect(java.util.stream.Collectors.toSet());
    }

    private static void addAutomaticBarrierPaths(Set<BlockPos> candidates, StructureSpan span, boolean junction) {
        boolean leftRailing = false;
        boolean rightRailing = false;
        int column = 0;
        for (RoadSurfaceBand band : junction ? List.<RoadSurfaceBand>of() : span.surfaceBands()) {
            int bandEnd = column + band.width();
            if (band.role() == RoadSurfaceRole.RAILING) {
                leftRailing |= column <= MAXIMUM_PRESET_RAILING_EDGE_DISTANCE;
                rightRailing |= span.roadWidth() - bandEnd <= MAXIMUM_PRESET_RAILING_EDGE_DISTANCE;
            }
            column = bandEnd;
        }

        double edgeOffset = (span.roadWidth() + 1) / 2.0;
        if (!leftRailing) {
            addBarrierPath(candidates, span.geometry(), edgeOffset);
        }
        if (!rightRailing) {
            addBarrierPath(candidates, span.geometry(), -edgeOffset);
        }
    }

    private static Set<BlockPos> alignToSurface(Set<BlockPos> path, Set<BlockPos> surface) {
        Set<BlockPos> aligned = new HashSet<>();
        for (BlockPos position : path) {
            if (surface.contains(position.above())) aligned.add(position.above());
            else if (surface.contains(position)) aligned.add(position);
        }
        return aligned;
    }

    private static void addBarrierPath(
            Set<BlockPos> candidates,
            ReferenceGeometry geometry,
            double lateralOffset
    ) {
        int steps = Math.max(
                1,
                (int) Math.ceil(
                        geometry.length() / RoadPathPlanner.MAXIMUM_PATH_STEP
                )
        );
        PathSample previous = geometry.sample(0.0);
        for (int index = 1; index <= steps; index++) {
            double distance = index == steps
                    ? geometry.length()
                    : geometry.length() * index / steps;
            PathSample next = geometry.sample(distance);
            rasterizeBarrierSpan(
                    candidates,
                    previous.offsetLaterally(lateralOffset).position(),
                    next.offsetLaterally(lateralOffset).position()
            );
            previous = next;
        }
    }

    private static void rasterizeBarrierSpan(
            Set<BlockPos> candidates,
            RoadPoint start,
            RoadPoint end
    ) {
        int x = floorToInt(start.x());
        int z = floorToInt(start.z());
        int finalX = floorToInt(end.x());
        int finalZ = floorToInt(end.z());
        addBarrierCandidate(candidates, x, z, start.y());
        double deltaX = end.x() - start.x();
        double deltaZ = end.z() - start.z();
        int stepX = Double.compare(deltaX, 0.0);
        int stepZ = Double.compare(deltaZ, 0.0);
        double deltaTimeX = stepX == 0
                ? Double.POSITIVE_INFINITY
                : Math.abs(1.0 / deltaX);
        double deltaTimeZ = stepZ == 0
                ? Double.POSITIVE_INFINITY
                : Math.abs(1.0 / deltaZ);
        double nextTimeX = firstBoundaryTime(
                start.x(),
                x,
                deltaX,
                stepX
        );
        double nextTimeZ = firstBoundaryTime(
                start.z(),
                z,
                deltaZ,
                stepZ
        );
        while (x != finalX || z != finalZ) {
            if (x == finalX) {
                z += stepZ;
                addBarrierCandidate(
                        candidates,
                        x,
                        z,
                        interpolate(start.y(), end.y(), nextTimeZ)
                );
                nextTimeZ += deltaTimeZ;
            } else if (z == finalZ) {
                x += stepX;
                addBarrierCandidate(
                        candidates,
                        x,
                        z,
                        interpolate(start.y(), end.y(), nextTimeX)
                );
                nextTimeX += deltaTimeX;
            } else if (Math.abs(nextTimeX - nextTimeZ) <= 1.0e-12) {
                double time = nextTimeX;
                x += stepX;
                addBarrierCandidate(
                        candidates,
                        x,
                        z,
                        interpolate(start.y(), end.y(), time)
                );
                z += stepZ;
                addBarrierCandidate(
                        candidates,
                        x,
                        z,
                        interpolate(start.y(), end.y(), time)
                );
                nextTimeX += deltaTimeX;
                nextTimeZ += deltaTimeZ;
            } else if (nextTimeX < nextTimeZ) {
                x += stepX;
                addBarrierCandidate(
                        candidates,
                        x,
                        z,
                        interpolate(start.y(), end.y(), nextTimeX)
                );
                nextTimeX += deltaTimeX;
            } else {
                z += stepZ;
                addBarrierCandidate(
                        candidates,
                        x,
                        z,
                        interpolate(start.y(), end.y(), nextTimeZ)
                );
                nextTimeZ += deltaTimeZ;
            }
        }
    }

    private static void addBarrierCandidate(
            Set<BlockPos> candidates,
            int x,
            int z,
            double y
    ) {
        candidates.add(new BlockPos(x, floorToInt(y + 0.5), z));
    }

    private static double firstBoundaryTime(
            double coordinate,
            int cell,
            double delta,
            int step
    ) {
        if (step == 0) {
            return Double.POSITIVE_INFINITY;
        }
        double boundary = step > 0 ? cell + 1.0 : cell;
        return (boundary - coordinate) / delta;
    }

    private static double interpolate(double start, double end, double time) {
        return start + (end - start) * Math.max(0.0, Math.min(1.0, time));
    }

    private static boolean isExposedHorizontalEdge(
            BlockPos position,
            Set<BlockPos> roadSurfacePositions,
            Predicate<BlockPos> existingRoadPosition
    ) {
        for (int[] direction : CARDINAL_DIRECTIONS) {
            BlockPos neighbor = position.offset(direction[0], 0, direction[1]);
            if (!roadSurfacePositions.contains(neighbor)
                    && !existingRoadPosition.test(neighbor)) {
                return true;
            }
        }
        return false;
    }

    private static void addEmbankmentNeighbors(
            PriorityQueue<EmbankmentCandidate> candidates, Set<HorizontalColumn> occupied,
            EmbankmentCandidate from
    ) {
        if (from.topY() <= from.lowestTopY()) return;
        var origin = from.origin();
        var location = from.source();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                BlockPos next = from.top().offset(dx, -1, dz);
                if (occupied.contains(new HorizontalColumn(next.getX(), next.getZ()))) continue;
                if (location != null && location.quayAt(next.getX() - origin.getX(), next.getZ() - origin.getZ())) {
                    continue;
                }
                candidates.add(new EmbankmentCandidate(next, origin, location, from.lowestTopY()));
            }
        }
    }

    private boolean addEmbankments(
            Map<BlockPos, PlannedBlock> targets,
            Set<BlockPos> surfacePositions,
            PriorityQueue<EmbankmentCandidate> candidates,
            Set<HorizontalColumn> footprint,
            PlacementBlockWorld world,
            Predicate<BlockPos> existingRoadPosition,
            Map<GroundKey, Ground> groundCache,
            int maximumAffectedBlocks
    ) {
        Set<HorizontalColumn> occupied = new HashSet<>(footprint);
        while (!candidates.isEmpty()) {
            EmbankmentCandidate candidate = candidates.remove();
            BlockPos top = candidate.top();
            HorizontalColumn column = new HorizontalColumn(top.getX(), top.getZ());
            if (!occupied.add(column) || top.getY() <= world.minimumBuildHeight()) continue;
            boolean forced = candidate.source() != null && candidate.source().settings().forcesTerrain();
            Ground ground = groundBelow(top.atY(candidate.origin().getY()), world, existingRoadPosition,
                    groundCache, forced);
            if (!ground.solid()
                    || ground.fluidEncountered() && !forced
                    || ground.position().getY() >= candidate.topY()
                    || existingRoadPosition.test(ground.position())) {
                continue;
            }
            boolean available = true;
            for (int y = ground.position().getY() + 1;
                    y <= candidate.topY();
                    y++) {
                BlockPos position = new BlockPos(column.x(), y, column.z());
                BlockState state = world.blockState(position);
                if (targets.containsKey(position) || existingRoadPosition.test(position)
                        || world.hasBlockEntity(position)
                        || !state.getFluidState().isEmpty() && !(forced && state.is(Blocks.WATER))) {
                    available = false;
                    break;
                }
            }
            if (!available) {
                continue;
            }
            for (int y = ground.position().getY() + 1;
                    y <= candidate.topY();
                    y++) {
                BlockState state = y == candidate.topY()
                        ? materials.embankmentSurface()
                        : materials.terrainFill();
                if (!put(
                        targets,
                        surfacePositions,
                        new BlockPos(column.x(), y, column.z()),
                        state,
                        maximumAffectedBlocks
                )) {
                    return false;
                }
            }
            for (int y = candidate.topY() + 1;
                    y <= candidate.clearanceY();
                    y++) {
                BlockPos position = new BlockPos(column.x(), y, column.z());
                if (existingRoadPosition.test(position)
                        || world.hasBlockEntity(position)) {
                    break;
                }
                BlockState state = world.blockState(position);
                if (!state.getFluidState().isEmpty()) {
                    break;
                }
                if (isVegetation(state)
                        && !put(
                                targets,
                                surfacePositions,
                                position,
                                Blocks.AIR.defaultBlockState(),
                                maximumAffectedBlocks
                        )) {
                    return false;
                }
                if (isSolidTerrain(state)) {
                    break;
                }
            }
            addEmbankmentNeighbors(candidates, occupied, candidate);
        }
        return true;
    }

    private static void collectCutWalls(
            Map<BlockPos, Boolean> walls,
            Set<BlockPos> basicWalls,
            BlockPos surface,
            Set<HorizontalColumn> footprint,
            List<StructureSpan> spans,
            PlacementBlockWorld world,
            Predicate<BlockPos> existingRoadPosition, boolean basic
    ) {
        for (int[] direction : CARDINAL_DIRECTIONS) {
            BlockPos base = surface.offset(direction[0], 0, direction[1]);
            if (footprint.contains(new HorizontalColumn(base.getX(), base.getZ()))
                    || isEndDirection(surface, direction, spans)) {
                continue;
            }
            if (basic) {
                basicWalls.add(base);
            }
            int height = basic ? MINIMUM_RETAINING_HEIGHT : MINIMUM_EXPOSED_HEIGHT + 1;
            walls.merge(base, hasCutTerrain(base, height, world, existingRoadPosition), Boolean::logicalOr);
        }
    }

    private boolean addQuayWall(
            Map<BlockPos, PlannedBlock> targets, Set<BlockPos> surfacePositions, BlockPos surface,
            RoadStructureProfile.Location location, List<StructureSpan> spans, Set<HorizontalColumn> footprint,
            PlacementBlockWorld world, Predicate<BlockPos> existingRoadPosition, Map<GroundKey, Ground> groundCache,
            int maximumAffectedBlocks
    ) {
        for (int[] direction : CARDINAL_DIRECTIONS) {
            BlockPos edge = surface.offset(direction[0], 0, direction[1]);
            if (!location.quayAt(direction[0], direction[1])
                    || footprint.contains(new HorizontalColumn(edge.getX(), edge.getZ()))
                    || isEndDirection(surface, direction, spans)) {
                continue;
            }
            Ground ground = groundBelow(edge, world, existingRoadPosition, groundCache, location.settings().forcesTerrain());
            if (!ground.solid() || existingRoadPosition.test(ground.position())) {
                continue;
            }
            for (int y = edge.getY() - 1; y > ground.position().getY(); y--) {
                BlockPos position = edge.atY(y);
                if (existingRoadPosition.test(position) || world.hasBlockEntity(position)) {
                    break;
                }
                if (!put(targets, surfacePositions, position, materials.retainingWall(), maximumAffectedBlocks)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean hasCutTerrain(
            BlockPos base, int height, PlacementBlockWorld world,
            Predicate<BlockPos> existingRoadPosition
    ) {
        for (int offset = 0; offset < height; offset++) {
            BlockPos position = base.above(offset);
            if (existingRoadPosition.test(position) || world.hasBlockEntity(position)
                    || !isSolidTerrain(world.blockState(position))) {
                return false;
            }
        }
        return true;
    }

    private boolean addCutWalls(
            Map<BlockPos, PlannedBlock> targets,
            Set<BlockPos> surfacePositions,
            Map<BlockPos, Boolean> walls,
            Set<BlockPos> basicWalls,
            PlacementBlockWorld world,
            Predicate<BlockPos> existingRoadPosition,
            int maximumAffectedBlocks
    ) {
        for (var wall : walls.entrySet()) {
            boolean solidRun = true;
            int height = basicWalls.contains(wall.getKey()) && wall.getValue()
                    ? world.maximumBuildHeight() - wall.getKey().getY() : CUT_WALL_HEIGHT;
            for (int offset = 0; offset < height; offset++) {
                BlockPos position = wall.getKey().above(offset);
                if (existingRoadPosition.test(position)
                        || world.hasBlockEntity(position)) {
                    break;
                }
                BlockState state = world.blockState(position);
                if (!state.getFluidState().isEmpty()) {
                    break;
                }
                if (state.isAir()) {
                    if (basicWalls.contains(wall.getKey())) {
                        break;
                    }
                    solidRun = false;
                    continue;
                }
                if (isVegetation(state)) {
                    solidRun = false;
                    if (!put(
                            targets,
                            surfacePositions,
                            position,
                            Blocks.AIR.defaultBlockState(),
                            maximumAffectedBlocks
                    )) {
                        return false;
                    }
                    continue;
                }
                if (!solidRun || !isSolidTerrain(state)) {
                    break;
                }
                if (wall.getValue() && !put(
                        targets,
                        surfacePositions,
                        position,
                        materials.retainingWall(),
                        maximumAffectedBlocks
                )) {
                    return false;
                }
            }
        }
        return true;
    }

    private static Map<BlockPos, RoadStructureProfile.Location> structureLocations(
            BlockPlacementPlan surface, List<StructureSpan> spans, RoadStructureProfile profile
    ) {
        if (spans.stream().allMatch(span -> span.structure().type() == RoadStructureSettings.Type.LEGACY)) {
            return Map.of();
        }
        Map<BlockPos, RoadStructureProfile.Location> locations = new HashMap<>();
        for (PlannedBlock block : surface.blocks()) {
            if (!block.targetState().isAir()) {
                var location = profile.location(block.position());
                if (location != null) {
                    locations.put(block.position(), location);
                }
            }
        }
        return locations;
    }

    private BlockState solidBaseMaterial(StructureSpan span, BlockPos position) {
        for (RoadSurfaceBand band : span.surfaceBands()) {
            if (band.role() == RoadSurfaceRole.PAVEMENT) {
                var palette = band.blockSet();
                var block = BuiltInRegistries.BLOCK.get(
                        palette.get(Math.floorMod(position.hashCode(), palette.size())));
                BlockState state = RoadBlockStateFactory.solid(block);
                if (state.blocksMotion() && state.getFluidState().isEmpty() && !state.hasBlockEntity()) {
                    return state;
                }
            }
        }
        return materials.reinforcedBase();
    }

    private static Map<BlockPos, Support> supportProfile(
            BlockPlacementPlan surface, RoadStructureProfile profile,
            Map<BlockPos, RoadStructureProfile.Location> locations, PlacementBlockWorld world,
            Predicate<BlockPos> existingRoadPosition, Map<GroundKey, Ground> groundCache
    ) {
        Map<BlockPos, Support> supports = new HashMap<>();
        for (PlannedBlock block : surface.blocks()) {
            if (!block.targetState().isAir()) {
                BlockPos position = block.position();
                var location = locations.get(position);
                Ground ground = groundBelow(position, world, existingRoadPosition, groundCache,
                        location != null && location.settings().forcesTerrain());
                int gap = position.getY() - ground.position().getY();
                boolean roadBelow = ground.roadSurface() && gap > AT_GRADE_ROAD_GAP;
                // The chosen structure can require a deck at a specific rasterized column.
                boolean interruptedFoundation = gap > AT_GRADE_ROAD_GAP && (!ground.solid() || roadBelow);
                var type = location == null ? RoadStructureSettings.Type.LEGACY : location.settings().type();
                Support support = switch (type) {
                    case AUTOMATIC -> throw new IllegalArgumentException("resolve the road type before planning blocks");
                    case LEGACY -> roadBelow || ground.fluidEncountered() || gap > MAXIMUM_SOLID_BASE_HEIGHT
                            ? Support.DECK
                            : gap > MAXIMUM_TERRAIN_FILL_HEIGHT ? Support.SOLID_BASE : Support.EMBANKMENT;
                    case BASIC, TUNNEL -> interruptedFoundation ? Support.DECK : Support.EMBANKMENT;
                    case VIADUCT -> Support.DECK;
                    case SOLID_BASE -> interruptedFoundation ? Support.DECK : Support.SOLID_BASE;
                };
                supports.put(position, support);
            }
        }
        profile.mergeShortRuns(supports, (position, replacement) -> {
            var location = locations.get(position);
            if (location != null && location.settings().type() != RoadStructureSettings.Type.LEGACY) {
                return false;
            }
            Ground ground = groundBelow(position, world, existingRoadPosition, groundCache);
            int gap = position.getY() - ground.position().getY();
            if (replacement == Support.DECK) {
                return gap > DECK_THICKNESS;
            }
            return ground.solid() && !ground.fluidEncountered()
                    && !existingRoadPosition.test(ground.position())
                    && gap <= MAXIMUM_SOLID_BASE_HEIGHT + MAXIMUM_TERRAIN_FILL_HEIGHT;
        });
        return supports;
    }

    private enum Support {
        EMBANKMENT, SOLID_BASE, DECK
    }

    private boolean addPillars(
            Map<BlockPos, PlannedBlock> targets,
            Set<BlockPos> surfacePositions,
            ReferenceGeometry geometry,
            int roadWidth,
            boolean viaduct,
            PlacementBlockWorld world,
            Predicate<BlockPos> existingRoadPosition,
            Set<HorizontalColumn> footprint,
            Set<BlockPos> deckSurfaces,
            Map<GroundKey, Ground> groundCache,
            int maximumAffectedBlocks
    ) {
        if (deckSurfaces.isEmpty()) {
            return true;
        }
        int diameter = roadWidth >= 15 ? 3 : roadWidth >= 7 ? 2 : 1;
        boolean paired = roadWidth >= PAIRED_PIER_MINIMUM_ROAD_WIDTH;
        double pairedOffset = roadWidth * 0.2;
        double[] lateralOffsets = paired
                ? new double[]{-pairedOffset, pairedOffset}
                : new double[]{0.0};
        for (double distance : pillarDistances(geometry.length())) {
            PathSample sample = geometry.sample(distance);
            HorizontalColumn sampleColumn = new HorizontalColumn(
                    floorToInt(sample.position().x()),
                    floorToInt(sample.position().z())
            );
            if (!footprint.contains(sampleColumn)) {
                continue;
            }
            RoadVector left = sample.tangent().horizontalLeftUnit();
            double horizontalLength = sample.tangent().horizontalLength();
            RoadVector forward = new RoadVector(
                    sample.tangent().x() / horizontalLength,
                    0.0,
                    sample.tangent().z() / horizontalLength
            );
            int surfaceY = floorToInt(sample.position().y() + 0.5);
            int pillarTopY = surfaceY - DECK_THICKNESS - 1;
            int minimumOffset = -(diameter / 2);
            int maximumOffset = minimumOffset + diameter - 1;
            int capReach = Math.min(4, Math.max(1, roadWidth / 4));
            int lowerCapReach = Math.max(1, capReach / 2);
            List<PierSite> sites = new java.util.ArrayList<>(
                    lateralOffsets.length
            );
            for (double lateralOffset : lateralOffsets) {
                RoadPoint center = sample.position().add(
                        left.scale(lateralOffset)
                );
                if (!availablePierSite(center, forward, left, minimumOffset, maximumOffset,
                        surfaceY, footprint, world, existingRoadPosition, groundCache)) {
                    RoadPoint replacement = null;
                    for (int shift = 1; shift <= roadWidth / 2 && replacement == null; shift++) {
                        for (int sign : new int[]{-1, 1}) {
                            RoadPoint candidate = center.add(left.scale(sign * shift));
                            if (availablePierSite(candidate, forward, left, minimumOffset, maximumOffset,
                                    surfaceY, footprint, world, existingRoadPosition, groundCache)) {
                                replacement = candidate;
                                break;
                            }
                        }
                    }
                    if (replacement == null) {
                        sites.add(new PierSite((int) Math.signum(lateralOffset), false));
                        continue;
                    }
                    center = replacement;
                }
                int centerX = floorToInt(center.x());
                int centerZ = floorToInt(center.z());
                Ground centerGround = groundBelow(
                        new BlockPos(centerX, surfaceY, centerZ),
                        world,
                        existingRoadPosition,
                        groundCache
                );
                int verticalGap = surfaceY - centerGround.position().getY();
                BlockPos pierSurface = new BlockPos(centerX, surfaceY, centerZ);
                boolean hasDeck = deckSurfaces.contains(pierSurface)
                        || deckSurfaces.contains(pierSurface.above())
                        || deckSurfaces.contains(pierSurface.below());
                boolean active = hasDeck && centerGround.solid()
                        && (viaduct && verticalGap > DECK_THICKNESS + 1
                        || centerGround.fluidEncountered()
                        || verticalGap > MAXIMUM_SOLID_BASE_HEIGHT)
                        && !existingRoadPosition.test(
                                centerGround.position()
                        );
                PierSite site = new PierSite(
                        (int) Math.signum(lateralOffset),
                        active
                );
                sites.add(site);
                if (!active) {
                    continue;
                }

                Set<HorizontalColumn> shaft = localColumns(
                        center,
                        forward,
                        left,
                        minimumOffset,
                        maximumOffset,
                        minimumOffset,
                        maximumOffset
                );
                for (HorizontalColumn column : shaft) {
                    Ground ground = groundBelow(
                            new BlockPos(column.x(), surfaceY, column.z()),
                            world,
                            existingRoadPosition,
                            groundCache
                    );
                    int columnGap = surfaceY - ground.position().getY();
                    if (!ground.solid()
                            || (!ground.fluidEncountered()
                            && columnGap <= MAXIMUM_SOLID_BASE_HEIGHT)
                            || existingRoadPosition.test(ground.position())) {
                        continue;
                    }
                    for (int y = pillarTopY - 2;
                            y >= ground.position().getY();
                            y--) {
                        BlockPos position = new BlockPos(
                                column.x(),
                                y,
                                column.z()
                        );
                        if (existingRoadPosition.test(position)) {
                            break;
                        }
                        if (!put(
                                targets,
                                surfacePositions,
                                position,
                                materials.pillar(),
                                maximumAffectedBlocks
                        )) {
                            return false;
                        }
                    }
                }

                Set<HorizontalColumn> footing = localColumns(
                        center,
                        forward,
                        left,
                        minimumOffset,
                        maximumOffset,
                        minimumOffset - 1,
                        maximumOffset + 1
                );
                for (HorizontalColumn column : footing) {
                    Ground ground = groundBelow(
                            new BlockPos(column.x(), surfaceY, column.z()),
                            world,
                            existingRoadPosition,
                            groundCache
                    );
                    if (!ground.solid()
                            || existingRoadPosition.test(ground.position())) {
                        continue;
                    }
                    if (!put(
                            targets,
                            surfacePositions,
                            ground.position(),
                            materials.pillar(),
                            maximumAffectedBlocks
                    )) {
                        return false;
                    }
                }

                int topMinimum;
                int topMaximum;
                int lowerMinimum;
                int lowerMaximum;
                if (!paired) {
                    topMinimum = minimumOffset - capReach;
                    topMaximum = maximumOffset + capReach;
                    lowerMinimum = minimumOffset - lowerCapReach;
                    lowerMaximum = maximumOffset + lowerCapReach;
                } else if (site.outwardDirection() < 0) {
                    topMinimum = minimumOffset - capReach;
                    topMaximum = minimumOffset;
                    lowerMinimum = minimumOffset - lowerCapReach;
                    lowerMaximum = maximumOffset - 1;
                } else {
                    topMinimum = maximumOffset;
                    topMaximum = maximumOffset + capReach;
                    lowerMinimum = minimumOffset + 1;
                    lowerMaximum = maximumOffset + lowerCapReach;
                }
                if (!putPillarLayer(
                        targets,
                        surfacePositions,
                        localColumns(
                                center,
                                forward,
                                left,
                                minimumOffset,
                                maximumOffset,
                                topMinimum,
                                topMaximum
                        ),
                        pillarTopY,
                        footprint,
                        existingRoadPosition,
                        maximumAffectedBlocks
                ) || !putPillarLayer(
                        targets,
                        surfacePositions,
                        localColumns(
                                center,
                                forward,
                                left,
                                minimumOffset,
                                maximumOffset,
                                lowerMinimum,
                                lowerMaximum
                        ),
                        pillarTopY - 1,
                        footprint,
                        existingRoadPosition,
                        maximumAffectedBlocks
                )) {
                    return false;
                }
            }

            if (paired && sites.stream().allMatch(PierSite::active)) {
                int beamHalfWidth = (int) Math.floor(pairedOffset)
                        + diameter / 2;
                if (!putPillarLayer(
                        targets,
                        surfacePositions,
                        localColumns(
                                sample.position(),
                                forward,
                                left,
                                minimumOffset,
                                maximumOffset,
                                -beamHalfWidth,
                                beamHalfWidth
                        ),
                        pillarTopY - 3,
                        footprint,
                        existingRoadPosition,
                        maximumAffectedBlocks
                )) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean availablePierSite(
            RoadPoint center, RoadVector forward, RoadVector left, int minimumOffset, int maximumOffset,
            int surfaceY, Set<HorizontalColumn> footprint, PlacementBlockWorld world,
            Predicate<BlockPos> existingRoadPosition, Map<GroundKey, Ground> groundCache
    ) {
        for (HorizontalColumn column : localColumns(center, forward, left,
                minimumOffset, maximumOffset, minimumOffset - 1, maximumOffset + 1)) {
            if (!footprint.contains(column)) return false;
            Ground ground = groundBelow(new BlockPos(column.x(), surfaceY, column.z()),
                    world, existingRoadPosition, groundCache);
            if (!ground.solid() || existingRoadPosition.test(ground.position())) return false;
            for (int y = ground.position().getY(); y < surfaceY - DECK_THICKNESS; y++) {
                BlockPos position = new BlockPos(column.x(), y, column.z());
                if (existingRoadPosition.test(position) || world.hasBlockEntity(position)) return false;
            }
        }
        return true;
    }

    private static List<Double> pillarDistances(double length) {
        if (length <= PIER_END_INSET * 2.0) {
            return List.of(length / 2.0);
        }
        List<Double> distances = new java.util.ArrayList<>();
        for (double distance = PIER_END_INSET;
                distance <= length - PIER_END_INSET;
                distance += PIER_SPACING) {
            distances.add(distance);
        }
        return List.copyOf(distances);
    }

    private static Set<HorizontalColumn> localColumns(
            RoadPoint center,
            RoadVector forward,
            RoadVector left,
            int minimumLongitudinalOffset,
            int maximumLongitudinalOffset,
            int minimumLateralOffset,
            int maximumLateralOffset
    ) {
        Set<HorizontalColumn> columns = new HashSet<>();
        for (int longitudinal = minimumLongitudinalOffset;
                longitudinal <= maximumLongitudinalOffset;
                longitudinal++) {
            for (int lateral = minimumLateralOffset;
                    lateral <= maximumLateralOffset;
                    lateral++) {
                RoadPoint position = center
                        .add(forward.scale(longitudinal))
                        .add(left.scale(lateral));
                columns.add(new HorizontalColumn(
                        floorToInt(position.x()),
                        floorToInt(position.z())
                ));
            }
        }
        return columns;
    }

    private boolean putPillarLayer(
            Map<BlockPos, PlannedBlock> targets,
            Set<BlockPos> surfacePositions,
            Set<HorizontalColumn> columns,
            int y,
            Set<HorizontalColumn> footprint,
            Predicate<BlockPos> existingRoadPosition,
            int maximumAffectedBlocks
    ) {
        for (HorizontalColumn column : columns) {
            if (!footprint.contains(column)) continue;
            BlockPos position = new BlockPos(column.x(), y, column.z());
            boolean roadBelow = false;
            for (int depth = 0; depth <= MAXIMUM_GROUND_SCAN_DEPTH; depth++) {
                if (existingRoadPosition.test(position.below(depth))) {
                    roadBelow = true;
                    break;
                }
            }
            if (roadBelow) continue;
            if (!put(
                    targets,
                    surfacePositions,
                    position,
                    materials.pillar(),
                    maximumAffectedBlocks
            )) {
                return false;
            }
        }
        return true;
    }

    static Ground groundBelow(
            BlockPos surface,
            PlacementBlockWorld world,
            Predicate<BlockPos> existingRoadPosition,
            Map<GroundKey, Ground> cache
    ) {
        return groundBelow(surface, world, existingRoadPosition, cache, false);
    }

    private static Ground groundBelow(BlockPos surface, PlacementBlockWorld world,
            Predicate<BlockPos> existingRoadPosition, Map<GroundKey, Ground> cache, boolean fullDepth) {
        GroundKey key = new GroundKey(surface.getX(), surface.getY(), surface.getZ(), fullDepth);
        Ground cached = cache.get(key);
        if (cached != null) {
            return cached;
        }
        int minimumY = fullDepth ? world.minimumBuildHeight()
                : Math.max(world.minimumBuildHeight(), surface.getY() - MAXIMUM_GROUND_SCAN_DEPTH);
        boolean fluidEncountered = false;
        for (int y = surface.getY() - 1; y >= minimumY; y--) {
            BlockPos position = new BlockPos(surface.getX(), y, surface.getZ());
            BlockState state = world.blockState(position);
            BlockChangeLayer pier = null;
            if (state.is(Blocks.STONE_BRICKS) && world instanceof MaterializationRebuildWorld materialized
                    && materialized.roadPierAt(position) != null) {
                pier = materialized.retainedChange(position);
                state = pier.beforeState();
            }
            // Junction planning also reserves positions for approaches that have not been built yet.
            // Treat the current terrain there as terrain when calculating clearance over a lower road.
            var materialized = world instanceof MaterializationRebuildWorld view ? view : null;
            boolean existingRoad = existingRoadPosition.test(position)
                    && (materialized == null || materialized.isMaterializedRoadPosition(position));
            if (pier == null && existingRoad && !state.isAir() && state.getFluidState().isEmpty()) {
                // The ledger also owns excavated AIR. It must neither become a
                // foundation nor make us ignore a lower road during rebuilding.
                boolean ownSupport = existingRoadPosition.test(surface)
                        && (materialized == null || materialized.isMaterializedRoadPosition(surface))
                        && !world.blockState(surface).isAir()
                        && (surface.getY() - y <= DECK_THICKNESS
                        || materialized != null && materialized.sharesRoadMaterialization(surface, position));
                // Legacy ownership alone cannot distinguish dirt pavement from buried fill.
                boolean unclassifiedFill = state.is(Blocks.DIRT)
                        && (materialized == null || !materialized.hasKnownRoadSurface(position));
                if (ownSupport || unclassifiedFill) continue;
                boolean railing = state.is(Blocks.IRON_BARS) || state.is(Blocks.IRON_TRAPDOOR);
                boolean support = state.is(Blocks.POLISHED_ANDESITE) || state.is(Blocks.SMOOTH_STONE)
                        || state.is(Blocks.COBBLESTONE) || state.is(Blocks.GRAY_CONCRETE);
                boolean quayStructure = materialized != null && (railing || support)
                        && materialized.isBelowOrBesideQuay(position);
                boolean roadSurface = !quayStructure
                        && (materialized == null || !materialized.isSolidBaseFoundation(position));
                boolean solid = !quayStructure || !railing;
                Ground ground = new Ground(position, solid, fluidEncountered, roadSurface);
                cache.put(key, ground);
                return ground;
            }
            if (!state.getFluidState().isEmpty()) {
                fluidEncountered = true;
                continue;
            }
            if (!isSolidTerrain(state) || isRoadDecoration(world, position)) {
                continue;
            }
            Ground ground = new Ground(position, true, fluidEncountered, false);
            cache.put(key, ground);
            return ground;
        }
        Ground ground = new Ground(
                new BlockPos(surface.getX(), minimumY, surface.getZ()),
                false,
                fluidEncountered,
                false
        );
        cache.put(key, ground);
        return ground;
    }

    private static boolean isRoadDecoration(PlacementBlockWorld world, BlockPos position) {
        return world instanceof MaterializationRebuildWorld materialized && materialized.isRoadDecoration(position);
    }

    static boolean isVegetation(BlockState state) {
        return !state.isAir()
                && state.getFluidState().isEmpty()
                && (state.canBeReplaced()
                || state.is(BlockTags.LOGS)
                || BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath().endsWith("_log")
                || state.is(BlockTags.LEAVES)
                || state.getBlock() instanceof LeavesBlock);
    }

    private static boolean isSolidTerrain(BlockState state) {
        return !state.isAir()
                && state.getFluidState().isEmpty()
                && !isVegetation(state)
                && state.blocksMotion();
    }

    private static boolean isEdge(
            BlockPos position,
            Set<HorizontalColumn> footprint
    ) {
        for (int[] direction : CARDINAL_DIRECTIONS) {
            if (!footprint.contains(new HorizontalColumn(
                    position.getX() + direction[0],
                    position.getZ() + direction[1]
            ))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isSideEdge(
            BlockPos position,
            Set<HorizontalColumn> footprint,
            List<StructureSpan> spans
    ) {
        for (int[] direction : CARDINAL_DIRECTIONS) {
            if (!footprint.contains(new HorizontalColumn(
                    position.getX() + direction[0],
                    position.getZ() + direction[1]
            )) && !isEndDirection(position, direction, spans)) {
                return true;
            }
        }
        return false;
    }

        private static boolean isEndDirection(
            BlockPos position,
            int[] direction,
            List<StructureSpan> spans
    ) {
        if (spans.isEmpty()) {
            return false;
        }
        double x = position.getX() + 0.5;
        double z = position.getZ() + 0.5;
        for (StructureSpan span : spans) {
            double radius = span.roadWidth() / 2.0 + 1.0;
            PathSample start = span.geometry().sample(0.0);
            if (horizontalDistanceSquared(x, z, start.position())
                    <= radius * radius
                    && horizontalDot(direction, start.tangent()) < -0.5) {
                return true;
            }
            PathSample end = span.geometry().sample(span.geometry().length());
            if (horizontalDistanceSquared(x, z, end.position())
                    <= radius * radius
                    && horizontalDot(direction, end.tangent()) > 0.5) {
                return true;
            }
        }
        return false;
    }

    private static double horizontalDistanceSquared(
            double x,
            double z,
            RoadPoint point
    ) {
        double xOffset = x - point.x();
        double zOffset = z - point.z();
        return xOffset * xOffset + zOffset * zOffset;
    }

    private static double horizontalDot(int[] direction, RoadVector vector) {
        return direction[0] * vector.x() + direction[1] * vector.z();
    }

    private static boolean put(
            Map<BlockPos, PlannedBlock> targets,
            Set<BlockPos> surfacePositions,
            BlockPos position,
            BlockState state,
            int maximumAffectedBlocks
    ) {
        if (surfacePositions.contains(position)) {
            return true;
        }
        if (!targets.containsKey(position)
                && targets.size() >= maximumAffectedBlocks) {
            return false;
        }
        targets.put(position, new PlannedBlock(position, state));
        return true;
    }

    private static int floorToInt(double value) {
        double floor = Math.floor(value);
        if (!Double.isFinite(floor)
                || floor < Integer.MIN_VALUE
                || floor > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(
                    "structure coordinate is out of range"
            );
        }
        return (int) floor;
    }

    private static BlockPlanResult.Failure failure() {
        return new BlockPlanResult.Failure(
                BlockPlanFailureCode.BLOCK_LIMIT_EXCEEDED
        );
    }

    public record StructureSpan(
            ReferenceGeometry geometry,
            int roadWidth,
            List<RoadSurfaceBand> surfaceBands,
            RoadStructureSettings structure,
            RoadId roadId,
            List<LaneComponent> lanes
    ) {
        public static StructureSpan forSegment(RoadSegment segment) {
            var preset = segment.presetSnapshot();
            return new StructureSpan(segment.referenceGeometry(), preset.surfaceBlockWidth(),
                    preset.surfaceBands(), preset.structure(), segment.roadId(), preset.lanes());
        }

        public StructureSpan(ReferenceGeometry geometry, int roadWidth, List<RoadSurfaceBand> surfaceBands,
                RoadStructureSettings structure, RoadId roadId) {
            this(geometry, roadWidth, surfaceBands, structure, roadId, List.of());
        }

        public StructureSpan(ReferenceGeometry geometry, int roadWidth, List<RoadSurfaceBand> surfaceBands,
                boolean sunkenRoad) {
            this(geometry, roadWidth, surfaceBands, sunkenRoad, null);
        }

        public StructureSpan(ReferenceGeometry geometry, int roadWidth, List<RoadSurfaceBand> surfaceBands,
                boolean sunkenRoad, RoadId roadId) {
            this(geometry, roadWidth, surfaceBands, RoadStructureSettings.legacy(sunkenRoad), roadId);
        }

        public boolean sunkenRoad() {
            return structure.sunkenRoad();
        }

        public StructureSpan(ReferenceGeometry geometry, int roadWidth, List<RoadSurfaceBand> surfaceBands) {
            this(geometry, roadWidth, surfaceBands, false);
        }

        public StructureSpan(ReferenceGeometry geometry, int roadWidth) {
            this(geometry, roadWidth, List.of());
        }

        public StructureSpan {
            Objects.requireNonNull(structure, "structure");
            surfaceBands = List.copyOf(Objects.requireNonNull(surfaceBands, "surfaceBands"));
            lanes = List.copyOf(lanes);
            if (!surfaceBands.isEmpty()
                    && surfaceBands.stream().mapToInt(RoadSurfaceBand::width).sum() != roadWidth) {
                throw new IllegalArgumentException("surface bands must match road width");
            }
            Objects.requireNonNull(geometry, "geometry");
            if (roadWidth < 1) {
                throw new IllegalArgumentException(
                        "roadWidth must be positive"
                );
            }
        }
    }

    private record HorizontalColumn(int x, int z) {
    }

    private record PierSite(
            int outwardDirection,
            boolean active
    ) {
    }

    private record EmbankmentCandidate(BlockPos top, BlockPos origin, RoadStructureProfile.Location source,
            int lowestTopY) {
        int topY() { return top.getY(); }
        int clearanceY() { return origin.getY() + CUT_WALL_HEIGHT; }
    }

    record GroundKey(int x, int surfaceY, int z, boolean fullDepth) {
    }

    record Ground(
            BlockPos position,
            boolean solid,
             boolean fluidEncountered,
             boolean roadSurface
    ) {
    }
}
