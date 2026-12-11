package com.cookiecraftmods.roadbuilder.placement;

import com.cookiecraftmods.roadbuilder.geometry.RoadPoint;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class ChordIndex {
    private static final double CELL_SIZE = 16;
    private final Map<Cell, List<Integer>> cells = new HashMap<>();

    ChordIndex(List<RoadPoint> points, double radius) {
        this(points, radius, CellBounds.ALL);
    }

    ChordIndex(List<RoadPoint> points, double radius, CellBounds queryBounds) {
        for (int i = 0; i + 1 < points.size(); i++) {
            RoadPoint a = points.get(i), b = points.get(i + 1);
            int minX = Math.max(queryBounds.minX(), cell(Math.min(a.x(), b.x()) - radius));
            int maxX = Math.min(queryBounds.maxX(), cell(Math.max(a.x(), b.x()) + radius));
            int minZ = Math.max(queryBounds.minZ(), cell(Math.min(a.z(), b.z()) - radius));
            int maxZ = Math.min(queryBounds.maxZ(), cell(Math.max(a.z(), b.z()) + radius));
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    cells.computeIfAbsent(new Cell(x, z), ignored -> new ArrayList<>()).add(i);
                }
            }
        }
    }

    boolean isEmpty() {
        return cells.isEmpty();
    }

    List<Integer> candidates(RoadPoint point) {
        return cells.getOrDefault(new Cell(cell(point.x()), cell(point.z())), List.of());
    }

    private static int cell(double coordinate) {
        return (int) Math.floor(coordinate / CELL_SIZE);
    }

    record CellBounds(int minX, int maxX, int minZ, int maxZ) {
        private static final CellBounds ALL = new CellBounds(
                Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE);

        static CellBounds covering(List<RoadPoint> points) {
            int minX = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE;
            int minZ = Integer.MAX_VALUE;
            int maxZ = Integer.MIN_VALUE;
            for (RoadPoint point : points) {
                int x = cell(point.x());
                int z = cell(point.z());
                minX = Math.min(minX, x);
                maxX = Math.max(maxX, x);
                minZ = Math.min(minZ, z);
                maxZ = Math.max(maxZ, z);
            }
            return new CellBounds(minX, maxX, minZ, maxZ);
        }
    }

    private record Cell(int x, int z) {}
}
