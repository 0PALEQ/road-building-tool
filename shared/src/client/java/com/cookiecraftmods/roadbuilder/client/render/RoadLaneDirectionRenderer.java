package com.cookiecraftmods.roadbuilder.client.render;

import com.cookiecraftmods.roadbuilder.client.networking.RoadBuilderClientNetworking;
import com.cookiecraftmods.roadbuilder.client.tool.RawRoadPreview.CrossSection;
import com.cookiecraftmods.roadbuilder.client.tool.RoadSnapSettings;
import com.cookiecraftmods.roadbuilder.geometry.PathSample;
import com.cookiecraftmods.roadbuilder.geometry.OffsetGeometry;
import com.cookiecraftmods.roadbuilder.geometry.QuadraticBezierGeometry;
import com.cookiecraftmods.roadbuilder.geometry.CubicBezierGeometry;
import com.cookiecraftmods.roadbuilder.geometry.MultiCurveGeometry;
import com.cookiecraftmods.roadbuilder.geometry.RoundaboutGeometry;
import com.cookiecraftmods.roadbuilder.geometry.StraightGeometry;
import com.cookiecraftmods.roadbuilder.geometry.RoadPoint;
import com.cookiecraftmods.roadbuilder.network.LaneConnector;
import com.cookiecraftmods.roadbuilder.network.LaneConnectorGeometryPlanner;
import com.cookiecraftmods.roadbuilder.network.LaneConnectorId;
import com.cookiecraftmods.roadbuilder.network.LaneConnectorMovement;
import com.cookiecraftmods.roadbuilder.network.RoadLane;
import com.cookiecraftmods.roadbuilder.network.RoadLaneGraph;
import com.cookiecraftmods.roadbuilder.geometry.ReferenceGeometry;
import com.cookiecraftmods.roadbuilder.preset.LaneTravelDirection;
import com.cookiecraftmods.roadbuilder.preset.LaneType;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Map;
import java.util.List;
import java.util.IdentityHashMap;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class RoadLaneDirectionRenderer {
    private static final double CURVE_SAMPLE_SPACING = 1.5;
    private static final double STRAIGHT_SAMPLE_SPACING = 8.0;
    private static final double ARROW_SPACING = 8.0;
    private static final double HALF_PATH_WIDTH = 0.46;
    private static final double CONNECTION_POINT_RADIUS = 0.48;
    private static final int CONNECTION_POINT_SEGMENTS = 24;
    private double maximumRenderDistance;
    private double maximumRenderDistanceSquared;
    private RoadLaneGraph cachedGraph;
    private final Map<ReferenceGeometry, AABB> pathBounds = new IdentityHashMap<>();
    private final Map<ReferenceGeometry, PreparedPath> preparedPaths = new IdentityHashMap<>();
    private RoadLaneGraph.ConnectionPoint previewStart;
    private RoadLaneGraph.ConnectionPoint previewEnd;
    private ReferenceGeometry connectorPreview;

    public RoadLaneDirectionRenderer() {
        this(RoadSnapSettings.DEFAULT_GUIDELINE_RANGE);
    }

    public RoadLaneDirectionRenderer(double maximumRenderDistance) {
        setMaximumRenderDistance(maximumRenderDistance);
    }

    public void setMaximumRenderDistance(double maximumRenderDistance) {
        if (!Double.isFinite(maximumRenderDistance)
                || maximumRenderDistance < RoadSnapSettings.MIN_GUIDELINE_RANGE
                || maximumRenderDistance > RoadSnapSettings.MAX_GUIDELINE_RANGE) {
            throw new IllegalArgumentException(
                    "maximum render distance must be between 1 and 4096"
            );
        }
        this.maximumRenderDistance = maximumRenderDistance;
        maximumRenderDistanceSquared = maximumRenderDistance
                * maximumRenderDistance;
    }

    public void render(RoadWorldRenderFrame context, Minecraft client) {
        render(
                context,
                client,
                Optional.empty(),
                Optional.empty(),
                false
        );
    }

    public void render(
            RoadWorldRenderFrame context,
            Minecraft client,
            Optional<RoadLaneGraph.ConnectionPoint> selectedPoint,
            Optional<RoadLaneGraph.ConnectionPoint> hoveredPoint
    ) {
        render(context, client, selectedPoint, hoveredPoint, true);
    }

    private void render(
            RoadWorldRenderFrame context,
            Minecraft client,
            Optional<RoadLaneGraph.ConnectionPoint> selectedPoint,
            Optional<RoadLaneGraph.ConnectionPoint> hoveredPoint,
            boolean renderConnectionPoints
    ) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(client, "client");
        Objects.requireNonNull(selectedPoint, "selectedPoint");
        Objects.requireNonNull(hoveredPoint, "hoveredPoint");
        if (client.level == null || context.consumers() == null) {
            return;
        }
        var snapshot = RoadBuilderClientNetworking
                .roadGraph(client.level.dimension())
                .orElse(null);
        if (snapshot == null || snapshot.lanes().isEmpty()) {
            cachedGraph = null;
            clearGeometryCache();
            return;
        }
        if (cachedGraph == null || cachedGraph.snapshot() != snapshot) {
            cachedGraph = RoadLaneGraph.from(snapshot);
            clearGeometryCache();
            cachedGraph.lanePaths().values().forEach(path -> pathBounds.put(
                    path.lane().geometry(), geometryBounds(path.lane().geometry())));
            cachedGraph.connectorPaths().values().forEach(path -> path.geometry().ifPresent(
                    geometry -> pathBounds.put(geometry, geometryBounds(geometry))));
        }

        PoseStack matrices = context.matrixStack();
        var consumers = context.consumers();
        Vec3 camera = context.cameraPosition();
        matrices.pushPose();
        matrices.translate(-camera.x, -camera.y, -camera.z);
        try {
            VertexConsumer fill = RoadWorldRendering.fill(consumers);
            for (RoadLaneGraph.LanePath lane :
                    cachedGraph.lanePaths().values()) {
                renderPath(matrices, fill, camera, lane);
            }
            cachedGraph.connectorPaths().values().forEach(path ->
                    path.geometry().ifPresent(geometry -> renderPath(
                            matrices,
                            fill,
                            camera,
                            geometry,
                            0.18F,
                            0.95F,
                            0.45F,
                            0.28F
                    )));
            ReferenceGeometry preview = renderConnectionPoints
                    ? connectorPreview(selectedPoint.orElse(null), hoveredPoint.orElse(null)) : null;
            if (preview != null) {
                renderPath(matrices, fill, camera, preview, 0.12F, 1.0F, 0.20F, 0.72F);
            }
            VertexConsumer lines = RoadWorldRendering.lines(consumers);
            for (RoadLaneGraph.LanePath lane :
                    cachedGraph.lanePaths().values()) {
                renderArrows(matrices, lines, camera, lane);
            }
            cachedGraph.connectorPaths().values().forEach(path ->
                    path.geometry().ifPresent(geometry -> renderArrows(
                            matrices,
                            lines,
                            camera,
                            geometry,
                            LaneTravelDirection.FORWARD
                    )));
            if (renderConnectionPoints) {
                renderConnectionPoints(
                        matrices,
                        lines,
                        camera,
                        selectedPoint.orElse(null),
                        hoveredPoint.orElse(null)
                );
                if (preview != null) {
                    renderArrows(matrices, lines, camera, preview, LaneTravelDirection.FORWARD);
                }
            }
        } finally {
            matrices.popPose();
        }
    }

    private void clearGeometryCache() {
        pathBounds.clear();
        preparedPaths.clear();
        previewStart = null;
        previewEnd = null;
        connectorPreview = null;
    }

    private void renderPath(
            PoseStack matrices,
            VertexConsumer fill,
            Vec3 camera,
            RoadLaneGraph.LanePath path
    ) {
        RoadLane lane = path.lane();
        boolean bus = lane.component().type() == LaneType.BUS;
        renderPath(
                matrices,
                fill,
                camera,
                lane.geometry(),
                path.startDistance(),
                path.endDistance(),
                bus ? 1.0F : 0.12F,
                bus ? 0.58F : 0.78F,
                bus ? 0.12F : 1.0F,
                0.20F
        );
    }

    private void renderPath(
            PoseStack matrices,
            VertexConsumer fill,
            Vec3 camera,
            ReferenceGeometry geometry,
            float red,
            float green,
            float blue,
            float alpha
    ) {
        renderPath(
                matrices,
                fill,
                camera,
                geometry,
                0.0,
                geometry.length(),
                red,
                green,
                blue,
                alpha
        );
    }

    private void renderPath(
            PoseStack matrices,
            VertexConsumer fill,
            Vec3 camera,
            ReferenceGeometry geometry,
            double startDistance,
            double endDistance,
            float red,
            float green,
            float blue,
            float alpha
    ) {
        if (!withinPathBounds(camera, geometry) || endDistance - startDistance <= 1.0e-9) {
            return;
        }
        var sections = preparePath(geometry, startDistance, endDistance).sections();
        for (int i = 1; i < sections.size(); i++) {
            LaneSection first = sections.get(i - 1);
            LaneSection second = sections.get(i);
            if (spanInRange(camera, first.center(), second.center(), maximumRenderDistanceSquared)) {
                StraightRoadPreviewRenderer.renderStripQuad(matrices, fill,
                        first.edges(), second.edges(), red, green, blue, alpha, 1.065);
            }
        }
    }

    private boolean withinPathBounds(Vec3 camera, ReferenceGeometry geometry) {
        AABB bounds = pathBounds.get(geometry);
        double range = maximumRenderDistance;
        return bounds == null || camera.x >= bounds.minX - range && camera.x <= bounds.maxX + range
                && camera.y >= bounds.minY - range && camera.y <= bounds.maxY + range
                && camera.z >= bounds.minZ - range && camera.z <= bounds.maxZ + range;
    }

    static boolean spanInRange(Vec3 camera, RoadPoint start, RoadPoint end, double rangeSquared) {
        double dx = end.x() - start.x();
        double dy = end.y() - start.y();
        double dz = end.z() - start.z();
        double lengthSquared = dx * dx + dy * dy + dz * dz;
        double fraction = lengthSquared == 0 ? 0
                : ((camera.x - start.x()) * dx + (camera.y - start.y()) * dy
                + (camera.z - start.z()) * dz) / lengthSquared;
        fraction = Math.max(0, Math.min(1, fraction));
        return distanceSquared(camera, start.x() + dx * fraction, start.y() + dy * fraction,
                start.z() + dz * fraction) <= rangeSquared;
    }

    private boolean inRenderRange(Vec3 camera, RoadPoint point) {
        return distanceSquared(camera, point.x(), point.y(), point.z()) <= maximumRenderDistanceSquared;
    }

    private PreparedPath preparePath(ReferenceGeometry geometry, double start, double end) {
        PreparedPath cached = preparedPaths.get(geometry);
        if (cached != null && cached.start() == start && cached.end() == end) {
            return cached;
        }
        double length = end - start;
        int arrowCount = Math.min(1_024, Math.max(1, (int) Math.ceil(length / ARROW_SPACING)));
        List<PathSample> arrows = new ArrayList<>(arrowCount);
        for (int i = 0; i < arrowCount; i++) {
            double distance = Math.min(end, start + Math.min(4.0, length / 2.0) + i * length / arrowCount);
            arrows.add(geometry.sample(distance));
        }
        PreparedPath prepared = new PreparedPath(start, end, sampleSections(geometry, start, end), arrows);
        preparedPaths.put(geometry, prepared);
        return prepared;
    }

    static List<LaneSection> sampleSections(ReferenceGeometry geometry, double start, double end) {
        ReferenceGeometry reference = geometry;
        while (reference instanceof OffsetGeometry offset) {
            reference = offset.reference();
        }
        double spacing = reference instanceof StraightGeometry ? STRAIGHT_SAMPLE_SPACING : CURVE_SAMPLE_SPACING;
        int count = Math.min(1_024, Math.max(1, (int) Math.ceil((end - start) / spacing)));
        List<LaneSection> sections = new ArrayList<>(count + 1);
        double acrossX = 0.0;
        double acrossZ = -HALF_PATH_WIDTH;
        for (int i = 0; i <= count; i++) {
            PathSample sample = geometry.sample(pathSampleDistance(start, end, i, count));
            RoadPoint center = sample.position();
            Direction direction = horizontalDirection(sample, LaneTravelDirection.FORWARD);
            if (direction != null) {
                acrossX = direction.z() * HALF_PATH_WIDTH;
                acrossZ = -direction.x() * HALF_PATH_WIDTH;
            }
            sections.add(new LaneSection(center, new CrossSection(
                    new RoadPoint(center.x() + acrossX, center.y(), center.z() + acrossZ),
                    new RoadPoint(center.x() - acrossX, center.y(), center.z() - acrossZ))));
        }
        return sections;
    }

    record LaneSection(RoadPoint center, CrossSection edges) {
    }

    private record PreparedPath(double start, double end, List<LaneSection> sections, List<PathSample> arrows) {
    }

    static AABB geometryBounds(ReferenceGeometry geometry) {
        if (geometry instanceof OffsetGeometry offset) {
            return geometryBounds(offset.reference()).inflate(Math.abs(offset.lateralOffset()));
        }
        List<RoadPoint> points;
        if (geometry instanceof QuadraticBezierGeometry curve) {
            points = curve.controlPoints();
        } else if (geometry instanceof CubicBezierGeometry curve) {
            points = List.of(curve.start(), curve.startControl(), curve.endControl(), curve.end());
        } else if (geometry instanceof MultiCurveGeometry curve) {
            return curve.spans().stream().map(RoadLaneDirectionRenderer::geometryBounds)
                    .reduce(AABB::minmax).orElseThrow();
        } else if (geometry instanceof RoundaboutGeometry ring) {
            var center = ring.center();
            return new AABB(center.x(), center.y(), center.z(), center.x(), center.y(), center.z())
                    .inflate(ring.radius() + 1.0);
        } else {
            points = List.of(geometry.start(), geometry.end());
        }
        var first = points.get(0);
        AABB result = new AABB(first.x(), first.y(), first.z(), first.x(), first.y(), first.z());
        for (var point : points) {
            result = result.minmax(new AABB(point.x(), point.y(), point.z(), point.x(), point.y(), point.z()));
        }
        // Unknown/freehand geometry may bow outside its endpoint box.
        return result.inflate(geometry instanceof StraightGeometry
                || points.size() > 2 ? 1.0 : geometry.length() + 1.0);
    }

    static double pathSampleDistance(
            double length,
            int index,
            int sampleCount
    ) {
        return pathSampleDistance(0.0, length, index, sampleCount);
    }

    static double pathSampleDistance(
            double startDistance,
            double endDistance,
            int index,
            int sampleCount
    ) {
        if (index == sampleCount) {
            return endDistance;
        }
        return Math.min(
                endDistance,
                startDistance
                        + (endDistance - startDistance)
                        * index / sampleCount
        );
    }

    private void renderArrows(
            PoseStack matrices,
            VertexConsumer lines,
            Vec3 camera,
            RoadLaneGraph.LanePath path
    ) {
        renderArrows(
                matrices,
                lines,
                camera,
                path.lane().geometry(),
                path.startDistance(),
                path.endDistance(),
                LaneTravelDirection.FORWARD
        );
    }

    private void renderArrows(
            PoseStack matrices,
            VertexConsumer lines,
            Vec3 camera,
            ReferenceGeometry geometry,
            LaneTravelDirection travelDirection
    ) {
        renderArrows(
                matrices,
                lines,
                camera,
                geometry,
                0.0,
                geometry.length(),
                travelDirection
        );
    }

    private void renderArrows(
            PoseStack matrices,
            VertexConsumer lines,
            Vec3 camera,
            ReferenceGeometry geometry,
            double startDistance,
            double endDistance,
            LaneTravelDirection travelDirection
    ) {
        if (!withinPathBounds(camera, geometry) || endDistance - startDistance <= 1.0e-9) {
            return;
        }
        for (PathSample sample : preparePath(geometry, startDistance, endDistance).arrows()) {
            var point = sample.position();
            if (!inRenderRange(camera, point)) {
                continue;
            }
            Direction direction = horizontalDirection(
                    sample,
                    travelDirection
            );
            if (direction == null) {
                continue;
            }
            double forwardX = direction.x();
            double forwardZ = direction.z();
            double leftX = -forwardZ;
            double leftZ = forwardX;
            double y = point.y() + 1.10;
            double tipX = point.x() + forwardX * 0.70;
            double tipZ = point.z() + forwardZ * 0.70;
            double tailX = point.x() - forwardX * 0.55;
            double tailZ = point.z() - forwardZ * 0.55;
            line(matrices, lines, tailX, y, tailZ, tipX, y, tipZ);
            line(
                    matrices, lines,
                    tailX + leftX * 0.42, y, tailZ + leftZ * 0.42,
                    tipX, y, tipZ
            );
            line(
                    matrices, lines,
                    tailX - leftX * 0.42, y, tailZ - leftZ * 0.42,
                    tipX, y, tipZ
            );
        }
    }

    private void renderConnectionPoints(
            PoseStack matrices,
            VertexConsumer lines,
            Vec3 camera,
            RoadLaneGraph.ConnectionPoint selected,
            RoadLaneGraph.ConnectionPoint hovered
    ) {
        for (RoadLaneGraph.ConnectionPoint point
                : cachedGraph.connectionPoints()) {
            boolean isSelected = point.equals(selected);
            boolean isHovered = point.equals(hovered);
            float red = isSelected ? 1.0F : isHovered ? 1.0F : 0.94F;
            float green = isSelected ? 0.35F : isHovered ? 0.85F : 1.0F;
            float blue = isSelected ? 0.05F : isHovered ? 0.20F : 1.0F;
            renderCircle(
                    matrices,
                    lines,
                    camera,
                    point.position(),
                    red,
                    green,
                    blue
            );
        }
    }

    private ReferenceGeometry connectorPreview(
            RoadLaneGraph.ConnectionPoint selected,
            RoadLaneGraph.ConnectionPoint hovered
    ) {
        if (Objects.equals(previewStart, selected) && Objects.equals(previewEnd, hovered)) {
            return connectorPreview;
        }
        preparedPaths.remove(connectorPreview);
        previewStart = selected;
        previewEnd = hovered;
        connectorPreview = null;
        if (cachedGraph.canConnect(selected, hovered)) {
            try {
                connectorPreview = new LaneConnectorGeometryPlanner().plan(
                        new LaneConnector(new LaneConnectorId(new UUID(0L, 0L)), selected.laneId(),
                                hovered.laneId(), LaneConnectorMovement.AUTOMATIC),
                        cachedGraph.snapshot());
            } catch (IllegalArgumentException ignored) {
                // The server performs the authoritative topology validation.
            }
        }
        return connectorPreview;
    }

    private void renderCircle(
            PoseStack matrices,
            VertexConsumer lines,
            Vec3 camera,
            RoadPoint point,
            float red,
            float green,
            float blue
    ) {
        if (distanceSquared(camera, point.x(), point.y(), point.z())
                > maximumRenderDistanceSquared) {
            return;
        }
        double y = point.y() + 1.16;
        for (int index = 0; index < CONNECTION_POINT_SEGMENTS; index++) {
            double startAngle = Math.PI * 2.0 * index
                    / CONNECTION_POINT_SEGMENTS;
            double endAngle = Math.PI * 2.0 * (index + 1)
                    / CONNECTION_POINT_SEGMENTS;
            line(
                    matrices,
                    lines,
                    point.x() + Math.cos(startAngle)
                            * CONNECTION_POINT_RADIUS,
                    y,
                    point.z() + Math.sin(startAngle)
                            * CONNECTION_POINT_RADIUS,
                    point.x() + Math.cos(endAngle)
                            * CONNECTION_POINT_RADIUS,
                    y,
                    point.z() + Math.sin(endAngle)
                            * CONNECTION_POINT_RADIUS,
                    red,
                    green,
                    blue
            );
        }
    }

    private static void line(
            PoseStack matrices,
            VertexConsumer lines,
            double startX,
            double startY,
            double startZ,
            double endX,
            double endY,
            double endZ
    ) {
        line(
                matrices,
                lines,
                startX,
                startY,
                startZ,
                endX,
                endY,
                endZ,
                0.94F,
                1.0F,
                1.0F
        );
    }

    private static void line(
            PoseStack matrices,
            VertexConsumer lines,
            double startX,
            double startY,
            double startZ,
            double endX,
            double endY,
            double endZ,
            float red,
            float green,
            float blue
    ) {
        RoadVertices.line(
                lines, matrices.last(), (float) startX, (float) startY, (float) startZ,
                red, green, blue, 1.0F
        );
        RoadVertices.line(
                lines, matrices.last(), (float) endX, (float) endY, (float) endZ,
                red, green, blue, 1.0F
        );
    }

    private static double distanceSquared(
            Vec3 camera,
            double x,
            double y,
            double z
    ) {
        double deltaX = camera.x - x;
        double deltaY = camera.y - y;
        double deltaZ = camera.z - z;
        return deltaX * deltaX + deltaY * deltaY + deltaZ * deltaZ;
    }

    static Direction horizontalDirection(
            PathSample sample,
            LaneTravelDirection travelDirection
    ) {
        Objects.requireNonNull(sample, "sample");
        Objects.requireNonNull(travelDirection, "travelDirection");
        double length = Math.hypot(
                sample.tangent().x(),
                sample.tangent().z()
        );
        if (length < 1.0e-9) {
            return null;
        }
        double sign = travelDirection == LaneTravelDirection.FORWARD
                ? 1.0
                : -1.0;
        return new Direction(
                sample.tangent().x() / length * sign,
                sample.tangent().z() / length * sign
        );
    }

    record Direction(double x, double z) {
    }
}
