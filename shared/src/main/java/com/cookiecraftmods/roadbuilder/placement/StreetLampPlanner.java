package com.cookiecraftmods.roadbuilder.placement;

import com.cookiecraftmods.roadbuilder.geometry.PathSample;
import com.cookiecraftmods.roadbuilder.geometry.RoadVector;
import com.cookiecraftmods.roadbuilder.network.RoadDecorationSpacing;
import com.cookiecraftmods.roadbuilder.network.RoadPresetSnapshot;
import com.cookiecraftmods.roadbuilder.network.RoadSegment;
import com.cookiecraftmods.roadbuilder.network.RoadStructureSettings;
import com.cookiecraftmods.roadbuilder.persistence.RoadSchematic;
import com.cookiecraftmods.roadbuilder.preset.RoadSurfaceBand;
import com.cookiecraftmods.roadbuilder.preset.RoadSurfaceRole;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class StreetLampPlanner {
    private static final double STAGGERED_ROW_DISTANCE = 8 * Math.sqrt(2);
    private static final List<Rotation> ROTATIONS = List.of(
            Rotation.NONE, Rotation.CLOCKWISE_90, Rotation.CLOCKWISE_180, Rotation.COUNTERCLOCKWISE_90);

    private final RoadDecorationPlacement placement;
    private final RoadStructurePlanner structures;

    StreetLampPlanner(RoadDecorationPlacement placement, RoadStructurePlanner structures) {
        this.placement = placement;
        this.structures = structures;
    }

    List<RoadDecoration> plan(List<RoadSegment> segments) {
        List<RoadDecoration> lamps = new ArrayList<>();
        Map<RowEndpoint, RoadDecorationStations.Spacing> continuingRows = new HashMap<>();
        for (RoadSegment segment : segments) {
            RoadPresetSnapshot preset = segment.presetSnapshot();
            var type = preset.structure().type();
            List<LampRow> rows = rows(preset);
            boolean narrow = rows.size() == 2 && rows.get(0).side() == 1
                    && rows.get(0).mountOffset() - rows.get(1).mountOffset() <= STAGGERED_ROW_DISTANCE;
            for (LampRow row : rows) {
                boolean hasTrees = row.band() != null && MedianTreePlanner.hasTrees(row.band());
                boolean viaduct = type == RoadStructureSettings.Type.VIADUCT;
                if (hasTrees) {
                    planRow(lamps, continuingRows, segment, row, narrow, true, !viaduct);
                }
                if (!hasTrees || viaduct) {
                    planRow(lamps, continuingRows, segment, row, narrow, false, true);
                }
            }
        }
        return List.copyOf(lamps);
    }

    private void planRow(List<RoadDecoration> lamps, Map<RowEndpoint, RoadDecorationStations.Spacing> continuingRows,
            RoadSegment segment, LampRow row, boolean narrow, boolean interleavesTrees, boolean placeLamps) {
        var decorationSpacing = segment.presetSnapshot().structure().decorationSpacing();
        int interval = decorationSpacing.lamps();
        int first = interleavesTrees ? Math.min(interval, decorationSpacing.trees() / 2) : interval;
        if (narrow && row.side() == -1) {
            // Opposing arms need separate columns when the road is narrow.
            first = interleavesTrees ? first + Math.min(3, interval / 2) : (interval + 1) / 2;
        }
        double measuredOffset = interleavesTrees ? row.offset() : 0.0;
        var start = new RowEndpoint(new RoadDecorationStations.Endpoint(
                segment.roadId(), segment.startNodeId(), row.offset()), decorationSpacing, interleavesTrees);
        var end = new RowEndpoint(new RoadDecorationStations.Endpoint(
                segment.roadId(), segment.endNodeId(), row.offset()), decorationSpacing, interleavesTrees);
        var spacing = continuingRows.getOrDefault(start, new RoadDecorationStations.Spacing(first, 0));
        var type = segment.presetSnapshot().structure().type();
        continuingRows.put(end, RoadDecorationStations.visit(segment.referenceGeometry(), measuredOffset,
                interval, spacing, (sample, station) -> {
                    if (placeLamps && segment.presetSnapshot().structure().streetLamps() && type != RoadStructureSettings.Type.TUNNEL) {
                        PathSample site = sample.offsetLaterally(row.mountOffset() - measuredOffset);
                        RoadDecoration lamp = lampAt(site, row, type);
                        if (lamp != null) {
                            lamps.add(lamp);
                        }
                    }
                }));
    }

    private static List<LampRow> rows(RoadPresetSnapshot preset) {
        List<LampRow> center = new ArrayList<>();
        LampRow left = null;
        LampRow preferred = null;
        boolean seenPavement = false;
        int leftRailingInset = 0;
        int rightRailingInset = 0;
        int column = 0;
        for (RoadSurfaceBand band : preset.surfaceBands()) {
            if (band.role() == RoadSurfaceRole.RAILING) {
                if (leftRailingInset == 0 && column <= RoadStructurePlanner.MAXIMUM_PRESET_RAILING_EDGE_DISTANCE) {
                    leftRailingInset = column + 1;
                }
                int remaining = preset.surfaceBlockWidth() - column - band.width();
                if (remaining <= RoadStructurePlanner.MAXIMUM_PRESET_RAILING_EDGE_DISTANCE) {
                    rightRailingInset = remaining + 1;
                }
            }
            if (band.role() == RoadSurfaceRole.PAVEMENT) {
                if (!seenPavement) {
                    left = preferred;
                    seenPavement = true;
                } else if (preferred != null) {
                    center.add(preferred);
                }
                preferred = null;
            } else if (medianPriority(band) > 0) {
                double offset = (preset.surfaceBlockWidth() - band.width()) / 2.0 - column;
                if (preferred == null || medianPriority(band) > medianPriority(preferred.band())
                        || (medianPriority(band) == medianPriority(preferred.band())
                        && band.width() > preferred.band().width())) {
                    preferred = new LampRow(offset, band, 0);
                }
            }
            column += band.width();
        }
        if (!center.isEmpty()) {
            return center;
        }
        double outside = (preset.surfaceBlockWidth() + 1) / 2.0;
        return List.of(
                left == null ? new LampRow(outside, null, 1, leftRailingInset)
                        : new LampRow(left.offset(), left.band(), 1),
                preferred == null ? new LampRow(-outside, null, -1, rightRailingInset)
                        : new LampRow(preferred.offset(), preferred.band(), -1));
    }

    private static int medianPriority(RoadSurfaceBand band) {
        return switch (band.role()) {
            case GRASS_MEDIAN -> 2;
            case CONCRETE_MEDIAN -> band.width() >= 2 ? 1 : 0;
            default -> 0;
        };
    }

    private RoadDecoration lampAt(PathSample site, LampRow row, RoadStructureSettings.Type type) {
        RoadVector left = site.tangent().horizontalLeftUnit();
        RoadVector arm = row.side() == 1 ? left.scale(-1) : left;
        int octant = Math.floorMod((int) Math.round(Math.atan2(arm.z(), arm.x()) / (Math.PI / 4)), 8);
        boolean diagonal = octant % 2 != 0;
        List<PlannedBlock> template = Templates.blocks(row.band() != null, diagonal);
        if (template.isEmpty()) {
            return null;
        }
        Rotation rotation = ROTATIONS.get(octant / 2);
        if (row.band() != null) {
            return medianLamp(site, row, type, template, rotation);
        }

        RoadVector outward = left.scale(row.side());
        double presetRailingInset = row.presetRailingInset();
        if (presetRailingInset > 0) {
            BlockPos column = RoadDecorationPlacement.approximateGround(
                    site.position().add(outward.scale(-presetRailingInset)));
            RoadDecoration lamp = railingLamp(nearbyGround(column), template, rotation);
            if (lamp != null) {
                return lamp;
            }
        }

        // The outside of a diagonal raster can extend past the ideal edge.
        // Try the first adjoining column with terrain or a planned railing.
        BlockPos previous = null;
        for (double distance = 0.0; distance <= 1.5; distance += 0.5) {
            BlockPos column = RoadDecorationPlacement.approximateGround(site.position().add(outward.scale(distance)));
            if (column.equals(previous)) {
                continue;
            }
            previous = column;
            RoadDecoration lamp = roadsideLamp(column, template, rotation, false);
            if (lamp != null) {
                return lamp;
            }
        }
        // A road can occupy the full shelf or deck. Use its outermost supported surface.
        for (double inset = 0.5; inset <= 1.5; inset += 0.5) {
            BlockPos column = RoadDecorationPlacement.approximateGround(site.position().add(outward.scale(-inset)));
            RoadDecoration lamp = roadsideLamp(column, template, rotation, true);
            if (lamp != null) {
                return lamp;
            }
        }
        return null;
    }

    private RoadDecoration medianLamp(PathSample site, LampRow row, RoadStructureSettings.Type type,
            List<PlannedBlock> template, Rotation rotation) {
        int columns = row.side() == 0 ? 1 : row.band().width();
        for (int column = 0; column < columns; column++) {
            var position = site.offsetLaterally(-column * row.side()).position();
            BlockPos estimated = RoadDecorationPlacement.approximateGround(position);
            for (BlockPos ground : List.of(estimated, estimated.above(), estimated.below())) {
                if (placement.isSurface(ground) && canSupportLamp(ground)
                        && (type == RoadStructureSettings.Type.VIADUCT
                        || RoadStructurePlanner.matchesBandMaterial(placement.resultingState(ground), row.band()))) {
                    RoadDecoration lamp = placement.place(ground, template, rotation, Set.of());
                    if (lamp != null) {
                        return lamp;
                    }
                }
            }
        }
        return null;
    }

    private RoadDecoration roadsideLamp(BlockPos column, List<PlannedBlock> template, Rotation rotation,
            boolean roadSurface) {
        List<BlockPos> nearby = nearbyGround(column);
        RoadDecoration onRailing = railingLamp(nearby, template, rotation);
        if (onRailing != null) {
            return onRailing;
        }
        if (!roadSurface && nearby.stream().anyMatch(placement::isSurface)) {
            return null;
        }
        for (BlockPos ground : nearby) {
            if (roadSurface == placement.isSurface(ground) && canSupportLamp(ground)) {
                RoadDecoration lamp = placement.place(ground, template, rotation, Set.of());
                if (lamp != null) {
                    return lamp;
                }
            }
        }
        return null;
    }

    private static List<BlockPos> nearbyGround(BlockPos column) {
        return List.of(column, column.above(), column.below(), column.above(2), column.below(2));
    }

    private RoadDecoration railingLamp(List<BlockPos> nearby, List<PlannedBlock> template, Rotation rotation) {
        for (BlockPos ground : nearby) {
            BlockPos railing = ground.above();
            BlockPos cap = railing.above();
            if (canSupportLamp(ground) && structures.isBarrier(placement.plannedState(railing))) {
                Set<BlockPos> replaceable = structures.isBarrierCap(placement.plannedState(cap))
                        ? Set.of(railing, cap) : Set.of(railing);
                RoadDecoration lamp = placement.place(ground, template, rotation, replaceable);
                if (lamp != null) {
                    return lamp;
                }
            }
        }
        return null;
    }

    private boolean canSupportLamp(BlockPos ground) {
        BlockState state = placement.resultingState(ground);
        return state.getFluidState().isEmpty()
                && state.isFaceSturdy(EmptyBlockGetter.INSTANCE, ground, Direction.UP);
    }

    private record LampRow(double offset, RoadSurfaceBand band, int side, double presetRailingInset) {
        LampRow(double offset, RoadSurfaceBand band, int side) {
            this(offset, band, side, 0);
        }
        double mountOffset() {
            return band == null ? offset : offset + side * (band.width() - 1) / 2.0;
        }
    }

    private record RowEndpoint(RoadDecorationStations.Endpoint endpoint, RoadDecorationSpacing spacing,
            boolean interleavesTrees) {}

    static List<List<PlannedBlock>> lampTemplates() {
        return List.of(Templates.SINGLE, Templates.SINGLE_DIAGONAL, Templates.DOUBLE, Templates.DOUBLE_DIAGONAL);
    }

    private static final class Templates {
        private static final List<PlannedBlock> SINGLE = load("stree-lamp-single.schem");
        private static final List<PlannedBlock> SINGLE_DIAGONAL = load("stree-lamp-single-45deg.schem");
        private static final List<PlannedBlock> DOUBLE = load("stree-lamp-double.schem");
        private static final List<PlannedBlock> DOUBLE_DIAGONAL = load("stree-lamp-double-45deg.schem");

        private static List<PlannedBlock> load(String file) {
            return RoadSchematic.load(file)
                    .map(schematic -> schematic.anchoredAt(schematic.blocks().get(0).position()))
                    .orElse(List.of());
        }

        private static List<PlannedBlock> blocks(boolean doubleArm, boolean diagonal) {
            if (doubleArm) {
                return diagonal ? DOUBLE_DIAGONAL : DOUBLE;
            }
            return diagonal ? SINGLE_DIAGONAL : SINGLE;
        }
    }
}
