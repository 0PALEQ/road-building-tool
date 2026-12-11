package com.cookiecraftmods.roadbuilder.client.render;

import com.cookiecraftmods.roadbuilder.client.tool.RawRoadPreview;
import com.cookiecraftmods.roadbuilder.client.tool.StraightRoadToolController;
import com.cookiecraftmods.roadbuilder.client.tool.RoadSnapGuide;
import com.cookiecraftmods.roadbuilder.client.tool.RoadNodeMarker;
import com.cookiecraftmods.roadbuilder.geometry.ReferenceGeometry;
import com.cookiecraftmods.roadbuilder.geometry.RoadPoint;
import com.cookiecraftmods.roadbuilder.network.RoadNode;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;

public final class StraightRoadPreviewRenderer {
    private final Map<ReferenceGeometry, List<RawRoadPreview.CrossSection>> highlightSections = new WeakHashMap<>();

    public void render(RoadWorldRenderFrame context, StraightRoadToolController tool) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(tool, "tool");
        MultiBufferSource consumers = context.consumers();
        if (consumers == null) {
            return;
        }

        PoseStack matrices = context.matrixStack();
        Vec3 cameraPosition = context.cameraPosition();
        matrices.pushPose();
        matrices.translate(-cameraPosition.x, -cameraPosition.y, -cameraPosition.z);
        try {
            float previewRed = tool.previewInvalid() || tool.placementPending() ? 0.95F : 0.15F;
            float previewGreen = tool.previewInvalid() ? 0.15F : tool.placementPending() ? 0.62F : 0.72F;
            float previewBlue = tool.previewInvalid() ? 0.15F : tool.placementPending() ? 0.12F : 0.95F;
            tool.rawPreviews().forEach(preview -> {
                VertexConsumer fill = RoadWorldRendering.fill(consumers);
                List<RawRoadPreview.CrossSection> sections =
                        preview.crossSections();
                for (int index = 0; index < sections.size() - 1; index++) {
                    renderStripQuad(
                            matrices,
                            fill,
                            sections.get(index),
                            sections.get(index + 1),
                            previewRed,
                            previewGreen,
                            previewBlue,
                            0.28F,
                            1.02
                    );
                }
                VertexConsumer edgeLines = RoadWorldRendering.lines(consumers);
                for (int index = 0; index < sections.size() - 1; index++) {
                    renderPreviewEdge(
                            matrices,
                            edgeLines,
                            sections.get(index),
                            sections.get(index + 1),
                            previewRed,
                            previewGreen,
                            previewBlue
                    );
                }
            });
            VertexConsumer lines = RoadWorldRendering.lines(consumers);
            tool.snapGuides().forEach(guide ->
                    renderSnapGuide(matrices, lines, guide));

            for (BlockPos conflict : tool.removalConflictSamples()) {
                RoadWorldRendering.filledBox(
                        matrices,
                        consumers,
                        surfaceOverlay(conflict),
                        0.95F,
                        0.12F,
                        0.12F,
                        0.55F
                );
            }

            VertexConsumer nodeFill = RoadWorldRendering.fill(consumers);
            tool.segmentHighlightGeometries().forEach(geometry ->
                    renderSegmentHighlight(matrices, nodeFill, geometry, 0.95F, 0.25F, 0.12F));
            tool.segmentOffsetPreview().ifPresent(geometry ->
                    renderSegmentHighlight(matrices, nodeFill, geometry, 0.12F, 0.75F, 0.95F));

            var nodeMarkers = tool.visibleNodeMarkers(cameraPosition);
            for (RoadNodeMarker marker : nodeMarkers) {
                renderNodeMarkerFill(matrices, nodeFill, marker);
            }
            VertexConsumer markerLines = RoadWorldRendering.lines(consumers);
            for (RoadNodeMarker marker : nodeMarkers) {
                renderNodeMarkerOutline(matrices, markerLines, marker);
            }
            for (var port : tool.visibleLanePorts()) {
                var point = port.position();
                boolean snapped = tool.isSnappedToLanePort(port);
                double radius = snapped ? 0.75 : 0.65;
                RoadWorldRendering.lineBox(matrices, markerLines,
                        new AABB(point.x() - radius, point.y() + 1.02, point.z() - radius,
                                point.x() + radius, point.y() + 1.08, point.z() + radius),
                        0.1F, 0.95F, snapped ? 1.0F : 0.3F, 1.0F);
            }
            tool.startBlock().ifPresent(position -> RoadWorldRendering.lineBox(
                    matrices,
                    markerLines,
                    new AABB(position).inflate(0.004),
                    0.1F,
                    0.9F,
                    1.0F,
                    1.0F
            ));
            tool.cursorBlock().ifPresent(position -> RoadWorldRendering.lineBox(
                    matrices,
                    markerLines,
                    new AABB(position).inflate(0.008),
                    1.0F,
                    0.85F,
                    0.15F,
                    1.0F
            ));
        } finally {
            matrices.popPose();
        }
    }

    private static void renderNodeMarkerFill(
            PoseStack matrices,
            VertexConsumer fill,
            RoadNodeMarker marker
    ) {
        RoadNode node = marker.node();
        final int segmentCount = 32;
        final double radius = marker.radius();
        final double y = node.position().y() + 1.068;
        for (int index = 0; index < segmentCount; index++) {
            filledVertex(
                    matrices,
                    fill,
                    node.position().x(),
                    y,
                    node.position().z(),
                    marker.junction()
            );
            circleVertex(
                    matrices,
                    fill,
                    node,
                    radius,
                    y,
                    index,
                    marker.junction()
            );
            circleVertex(
                    matrices,
                    fill,
                    node,
                    radius,
                    y,
                    index + 1,
                    marker.junction()
            );
        }
    }

    private static void circleVertex(
            PoseStack matrices,
            VertexConsumer fill,
            RoadNode node,
            double radius,
            double y,
            int index,
            boolean junction
    ) {
        final int segmentCount = 32;
        double angle = Math.PI * 2.0 * index / segmentCount;
        filledVertex(
                matrices,
                fill,
                node.position().x() + Math.cos(angle) * radius,
                y,
                node.position().z() + Math.sin(angle) * radius,
                junction
        );
    }

    private static void renderNodeMarkerOutline(
            PoseStack matrices,
            VertexConsumer lines,
            RoadNodeMarker marker
    ) {
        RoadNode node = marker.node();
        final int segmentCount = 24;
        final double radius = marker.radius();
        final double y = node.position().y() + 1.075;
        for (int index = 0; index < segmentCount; index++) {
            double startAngle = Math.PI * 2.0 * index / segmentCount;
            double endAngle = Math.PI * 2.0 * (index + 1) / segmentCount;
            line(
                    matrices,
                    lines,
                    node.position().x() + Math.cos(startAngle) * radius,
                    y,
                    node.position().z() + Math.sin(startAngle) * radius,
                    node.position().x() + Math.cos(endAngle) * radius,
                    y,
                    node.position().z() + Math.sin(endAngle) * radius,
                    marker.junction() ? 1.0F : 0.12F,
                    marker.junction() ? 0.72F : 0.82F,
                    marker.junction() ? 0.16F : 1.0F,
                    0.72F
            );
        }
    }

    static void renderStripQuad(
            PoseStack matrices,
            VertexConsumer fill,
            RawRoadPreview.CrossSection first,
            RawRoadPreview.CrossSection second,
            float red,
            float green,
            float blue,
            float alpha,
            double height
    ) {
        previewVertex(matrices, fill, first.left(), red, green, blue, alpha, height);
        previewVertex(matrices, fill, first.right(), red, green, blue, alpha, height);
        previewVertex(matrices, fill, second.left(), red, green, blue, alpha, height);
        previewVertex(matrices, fill, first.right(), red, green, blue, alpha, height);
        previewVertex(matrices, fill, second.right(), red, green, blue, alpha, height);
        previewVertex(matrices, fill, second.left(), red, green, blue, alpha, height);
    }

    private static void previewVertex(
            PoseStack matrices,
            VertexConsumer fill,
            RoadPoint point,
            float red,
            float green,
            float blue,
            float alpha,
            double height
    ) {
        RoadVertices.color(
                fill, matrices.last(), (float) point.x(), (float) (point.y() + height), (float) point.z(),
                red, green, blue, alpha
        );
    }

    private static void renderPreviewEdge(
            PoseStack matrices,
            VertexConsumer lines,
            RawRoadPreview.CrossSection first,
            RawRoadPreview.CrossSection second,
            float red,
            float green,
            float blue
    ) {
        line(
                matrices,
                lines,
                first.left().x(),
                first.left().y() + 1.02,
                first.left().z(),
                second.left().x(),
                second.left().y() + 1.02,
                second.left().z(),
                red,
                green,
                blue,
                0.9F
        );
        line(
                matrices,
                lines,
                first.right().x(),
                first.right().y() + 1.02,
                first.right().z(),
                second.right().x(),
                second.right().y() + 1.02,
                second.right().z(),
                red,
                green,
                blue,
                0.9F
        );
    }

    private static void filledVertex(
            PoseStack matrices,
            VertexConsumer fill,
            double x,
            double y,
            double z,
            boolean junction
    ) {
        RoadVertices.color(
                fill, matrices.last(), (float) x, (float) y, (float) z,
                junction ? 1.0F : 0.12F, junction ? 0.72F : 0.82F, junction ? 0.16F : 1.0F, 0.08F
        );
    }

    private static void renderSnapGuide(
            PoseStack matrices,
            VertexConsumer lines,
            RoadSnapGuide guide
    ) {
        double deltaX = guide.end().x() - guide.start().x();
        double deltaY = guide.end().y() - guide.start().y();
        double deltaZ = guide.end().z() - guide.start().z();
        double length = Math.hypot(deltaX, deltaZ);
        double dashPeriod = 1.35;
        double dashLength = 0.78;
        float red = guide.kind() == RoadSnapGuide.Kind.LANE_CONTINUATION
                ? 0.20F : 1.0F;
        float green = guide.kind() == RoadSnapGuide.Kind.LANE_CONTINUATION
                ? 0.92F : 0.78F;
        float blue = guide.kind() == RoadSnapGuide.Kind.LANE_CONTINUATION
                ? 1.0F : 0.18F;
        for (double distance = 0.0;
                distance < length;
                distance += dashPeriod) {
            double startAmount = distance / length;
            double endAmount = Math.min(
                    length,
                    distance + dashLength
            ) / length;
            line(
                    matrices,
                    lines,
                    guide.start().x() + deltaX * startAmount,
                    guide.start().y() + deltaY * startAmount + 1.085,
                    guide.start().z() + deltaZ * startAmount,
                    guide.start().x() + deltaX * endAmount,
                    guide.start().y() + deltaY * endAmount + 1.085,
                    guide.start().z() + deltaZ * endAmount,
                    red,
                    green,
                    blue,
                    0.95F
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
                1.0F,
                0.12F,
                0.12F,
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
            float blue,
            float alpha
    ) {
        RoadVertices.line(lines, matrices.last(), (float) startX, (float) startY, (float) startZ, red, green, blue, alpha);
        RoadVertices.line(lines, matrices.last(), (float) endX, (float) endY, (float) endZ, red, green, blue, alpha);
    }

    private static AABB surfaceOverlay(BlockPos position) {
        return new AABB(
                position.getX() + 0.02,
                position.getY() + 1.003,
                position.getZ() + 0.02,
                position.getX() + 0.98,
                position.getY() + 1.035,
                position.getZ() + 0.98
        );
    }

    private void renderSegmentHighlight(
            PoseStack matrices,
            VertexConsumer fill,
            ReferenceGeometry geometry,
            float red,
            float green,
            float blue
    ) {
        // A narrow strip follows the centerline without submitting a cube at every sample.
        var sections = highlightSections.computeIfAbsent(geometry,
                path -> new RawRoadPreview(path, 0.32).crossSections());
        for (int i = 1; i < sections.size(); i++) {
            renderStripQuad(matrices, fill, sections.get(i - 1), sections.get(i),
                    red, green, blue, 0.72F, 1.10);
        }
    }
}
