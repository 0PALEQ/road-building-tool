package com.cookiecraftmods.roadbuilder.placement;

import com.cookiecraftmods.roadbuilder.geometry.PathSample;
import com.cookiecraftmods.roadbuilder.geometry.ReferenceGeometry;
import com.cookiecraftmods.roadbuilder.network.RoadSegment;
import com.cookiecraftmods.roadbuilder.network.RoadStructureSettings;
import com.cookiecraftmods.roadbuilder.network.RoadStructureSettings.Type;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** Chooses one construction type per cross-section before any blocks are planned. */
public final class RoadConstructionTypePlanner {
    private final int minimumTypeLength;

    public RoadConstructionTypePlanner() {
        this(ConstructionLimits.DEFAULT_MINIMUM_ROAD_TYPE_LENGTH);
    }

    public RoadConstructionTypePlanner(int minimumTypeLength) {
        if (minimumTypeLength < ConstructionLimits.MINIMUM_CONFIGURABLE_ROAD_TYPE_LENGTH) {
            throw new IllegalArgumentException("minimum road type length is shorter than a buildable segment");
        }
        this.minimumTypeLength = minimumTypeLength;
    }

    public Plan plan(ReferenceGeometry geometry, int width, RoadStructureSettings settings,
            PlacementBlockWorld world, Predicate<BlockPos> existingRoad) {
        return plan(List.of(geometry), width, settings, world, existingRoad);
    }

    public List<Plan> planConnected(List<ReferenceGeometry> geometries, int width, RoadStructureSettings settings,
            PlacementBlockWorld world, Predicate<BlockPos> existingRoad) {
        Plan continuous = plan(geometries, width, settings, world, existingRoad);
        double length = geometries.stream().mapToDouble(ReferenceGeometry::length).sum();
        List<Double> ends = new ArrayList<>(geometries.size());
        double travelled = 0;
        for (ReferenceGeometry geometry : geometries) {
            travelled += geometry.length();
            ends.add(travelled);
        }
        List<Double> cuts = new ArrayList<>(continuous.cuts().stream().map(cut -> cut * length).toList());
        int nextEnd = 0;
        for (int index = 0; index < cuts.size(); index++) {
            double distance = cuts.get(index);
            while (ends.get(nextEnd) < distance && nextEnd + 1 < ends.size()) {
                nextEnd++;
            }
            // Reuse an existing junction rather than introducing a tiny child beside it.
            double before = nextEnd == 0 ? 0 : ends.get(nextEnd - 1);
            double after = ends.get(nextEnd);
            double nearest = distance - before <= after - distance ? before : after;
            if (nearest > 0 && nearest < length - 1e-9
                    && Math.abs(nearest - distance) < RoadSegment.MINIMUM_BUILD_LENGTH) {
                cuts.set(index, nearest);
            }
        }
        List<Plan> plans = new ArrayList<>(geometries.size());
        double start = 0.0;
        int nextCut = 0;
        for (double end : ends) {
            while (nextCut < cuts.size() && cuts.get(nextCut) <= start + 1e-9) {
                nextCut++;
            }
            List<Double> localCuts = new ArrayList<>();
            List<Type> localTypes = new ArrayList<>();
            localTypes.add(continuous.types().get(nextCut));
            while (nextCut < cuts.size() && cuts.get(nextCut) < end - 1e-9) {
                localCuts.add((cuts.get(nextCut) - start) / (end - start));
                localTypes.add(continuous.types().get(++nextCut));
            }
            plans.add(new Plan(localCuts, localTypes));
            start = end;
        }
        return plans;
    }

    private Plan plan(List<ReferenceGeometry> geometries, int width, RoadStructureSettings settings,
            PlacementBlockWorld world, Predicate<BlockPos> existingRoad) {
        double length = geometries.stream().mapToDouble(ReferenceGeometry::length).sum();
        int count = Math.max(1, (int) Math.ceil(length));
        double step = length / count;
        int minimum = Math.min(count, (int) Math.ceil(minimumTypeLength / step - 1e-9));
        Type[] samples = new Type[count];
        boolean[] bridgeRequired = new boolean[count];
        Map<RoadStructurePlanner.GroundKey, RoadStructurePlanner.Ground> groundCache = new HashMap<>();
        int geometryIndex = 0;
        double geometryStart = 0.0;
        for (int index = 0; index < count; index++) {
            double distance = (index + 0.5) * step;
            ReferenceGeometry geometry = geometries.get(geometryIndex);
            while (distance > geometryStart + geometry.length() && geometryIndex + 1 < geometries.size()) {
                geometryStart += geometry.length();
                geometry = geometries.get(++geometryIndex);
            }
            PathSample sample = geometry.sample(distance - geometryStart);
            Section section = classify(sample, width, settings, world, existingRoad, groundCache);
            samples[index] = section.type();
            bridgeRequired[index] = section.bridgeRequired();
        }
        for (Run run : runs(samples)) {
            if (run.type() == Type.VIADUCT && run.length() < minimum
                    && hasRequiredBridge(bridgeRequired, run)) {
                int start = Math.max(0, Math.min(count - minimum, run.start() - (minimum - run.length()) / 2));
                Arrays.fill(samples, start, start + minimum, Type.VIADUCT);
            }
        }
        mergeIsolatedRuns(samples, minimum);
        removeShortRuns(samples, minimum);
        List<Run> resolved = runs(samples);
        return new Plan(resolved.stream().skip(1).map(run -> run.start() / (double) count).toList(),
                resolved.stream().map(Run::type).toList());
    }

    private static Section classify(PathSample sample, int width, RoadStructureSettings settings,
            PlacementBlockWorld world, Predicate<BlockPos> existingRoad,
            Map<RoadStructurePlanner.GroundKey, RoadStructurePlanner.Ground> groundCache) {
        int high = 0;
        int elevated = 0;
        for (int column = 0; column < width; column++) {
            var point = sample.offsetLaterally(column - (width - 1) / 2.0).position();
            BlockPos surface = BlockPos.containing(point.x(), point.y() + 0.5, point.z());
            var ground = RoadStructurePlanner.groundBelow(surface, world, existingRoad, groundCache);
            int gap = surface.getY() - ground.position().getY();
            if (ground.fluidEncountered() || gap > 1 && (!ground.solid() || existingRoad.test(ground.position()))) {
                return new Section(Type.VIADUCT, true);
            }
            if (gap > RoadStructurePlanner.MAXIMUM_TERRAIN_FILL_HEIGHT) {
                elevated++;
            }
            if (gap > RoadStructurePlanner.MAXIMUM_SOLID_BASE_HEIGHT) {
                high++;
            }
        }
        if (!settings.sunkenRoad() && RoadTunnelPlanner.covered(sample, width, world, existingRoad, null)) {
            return new Section(Type.TUNNEL, false);
        }
        if (high * 2 > width) {
            return new Section(Type.VIADUCT, false);
        }
        return new Section(elevated * 2 > width ? Type.SOLID_BASE : Type.BASIC, false);
    }

    private static boolean hasRequiredBridge(boolean[] bridgeRequired, Run run) {
        for (int index = run.start(); index < run.end(); index++) {
            if (bridgeRequired[index]) {
                return true;
            }
        }
        return false;
    }

    private static void mergeIsolatedRuns(Type[] samples, int minimum) {
        List<Run> original = runs(samples);
        int[] support = new int[original.size()];
        for (int index = 1; index + 1 < original.size(); index++) {
            Run before = original.get(index - 1);
            Run after = original.get(index + 1);
            if (original.get(index).length() < minimum && before.type() == after.type()) {
                support[index] = before.length() + after.length();
            }
        }
        for (int index = 1; index + 1 < original.size(); index++) {
            // Adjacent candidates would swap types. Prefer the longer surrounding stretches.
            if (support[index] > support[index - 1] && support[index] > support[index + 1]) {
                Run run = original.get(index);
                Arrays.fill(samples, run.start(), run.end(), original.get(index - 1).type());
            }
        }
    }

    private static void removeShortRuns(Type[] samples, int minimum) {
        List<Run> stable = runs(samples).stream().filter(run -> run.length() >= minimum).toList();
        if (stable.isEmpty()) {
            Map<Type, Integer> counts = new EnumMap<>(Type.class);
            for (Type sample : samples) {
                counts.merge(sample, 1, Integer::sum);
            }
            Type dominant = Type.BASIC;
            for (Type type : List.of(Type.BASIC, Type.SOLID_BASE, Type.VIADUCT, Type.TUNNEL)) {
                if (counts.getOrDefault(type, 0) > counts.getOrDefault(dominant, 0)) {
                    dominant = type;
                }
            }
            Arrays.fill(samples, dominant);
            return;
        }
        Run previous = stable.get(0);
        Arrays.fill(samples, 0, previous.start(), previous.type());
        for (int index = 1; index < stable.size(); index++) {
            Run next = stable.get(index);
            int boundary = (previous.end() + next.start()) / 2;
            Arrays.fill(samples, previous.end(), boundary, previous.type());
            Arrays.fill(samples, boundary, next.start(), next.type());
            previous = next;
        }
        Arrays.fill(samples, previous.end(), samples.length, previous.type());
    }

    private static List<Run> runs(Type[] samples) {
        List<Run> result = new ArrayList<>();
        int start = 0;
        for (int index = 1; index <= samples.length; index++) {
            if (index == samples.length || samples[index] != samples[start]) {
                result.add(new Run(start, index, samples[start]));
                start = index;
            }
        }
        return result;
    }

    public record Plan(List<Double> cuts, List<Type> types) {}

    private record Section(Type type, boolean bridgeRequired) {}

    private record Run(int start, int end, Type type) {
        int length() {
            return end - start;
        }
    }
}
