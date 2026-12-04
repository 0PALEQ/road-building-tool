package com.cookiecraftmods.roadbuilder.client.tool;

import com.cookiecraftmods.roadbuilder.geometry.ParallelRoadGeometry;
import com.cookiecraftmods.roadbuilder.geometry.ReferenceGeometry;
import com.cookiecraftmods.roadbuilder.geometry.RoadPoint;
import com.cookiecraftmods.roadbuilder.geometry.RoadVector;
import com.cookiecraftmods.roadbuilder.network.RoadGraphSnapshot;
import com.cookiecraftmods.roadbuilder.network.RoadSegment;
import com.cookiecraftmods.roadbuilder.network.RoadSegmentOffset;
import net.minecraft.client.Minecraft;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

final class RoadSegmentDrag {
    final RoadGraphSnapshot graph;
    private final RoadSegmentHoverSelector selector;
    private final Set<RoadSegment> segments = new LinkedHashSet<>();
    private final RoadSegmentHoverSelector.Hit offsetTarget;
    private final RoadPoint offsetOrigin;
    private double lastX = Double.NaN;
    private double lastY;
    int offset;
    ReferenceGeometry preview;

    RoadSegmentDrag(RoadGraphSnapshot graph, RoadSegmentHoverSelector selector,
                    RoadSegmentHoverSelector.Hit offsetTarget, CursorRay pressRay) {
        this.graph = graph;
        this.selector = selector;
        this.offsetTarget = offsetTarget;
        if (offsetTarget == null) {
            offsetOrigin = null;
        } else {
            segments.add(offsetTarget.segment());
            offsetOrigin = pointOnPlane(pressRay, offsetTarget.sample().position().y());
        }
    }

    boolean offsetsRoad() {
        return offsetTarget != null;
    }

    List<RoadSegment> selection() {
        return List.copyOf(segments);
    }

    void update(Minecraft client, double x, double y) {
        if (x == lastX && y == lastY) {
            return;
        }
        if (offsetsRoad()) {
            updateOffset(CursorRaycaster.ray(client, x, y).orElse(null));
        } else {
            int steps = Double.isNaN(lastX) ? 1
                    : Math.min(12, Math.max(1, (int) Math.ceil(Math.hypot(x - lastX, y - lastY) / 8)));
            for (int step = 1; step <= steps; step++) {
                double weight = (double) step / steps;
                double sampleX = step == steps ? x : lastX + (x - lastX) * weight;
                double sampleY = step == steps ? y : lastY + (y - lastY) * weight;
                CursorRaycaster.ray(client, sampleX, sampleY)
                        .flatMap(selector::select)
                        .ifPresent(segments::add);
            }
        }
        lastX = x;
        lastY = y;
    }

    private void updateOffset(CursorRay ray) {
        RoadPoint cursor = pointOnPlane(ray, offsetTarget.sample().position().y());
        if (offsetOrigin == null || cursor == null) {
            offset = 0;
            preview = null;
            return;
        }
        RoadVector across = offsetTarget.sample().tangent().horizontalLeftUnit();
        double distance = offsetOrigin.vectorTo(cursor).dot(across);
        int nextOffset = (int) Math.round(Math.max(-ParallelRoadGeometry.MAXIMUM_OFFSET,
                Math.min(ParallelRoadGeometry.MAXIMUM_OFFSET, distance)));
        if (nextOffset == offset) {
            return;
        }
        offset = nextOffset;
        preview = null;
        if (offset != 0) {
            try {
                preview = RoadSegmentOffset.geometry(offsetTarget.segment(), graph.segments().values(), offset);
            } catch (IllegalArgumentException invalid) {
                // Tight curves may have no buildable geometry at the requested offset.
            }
        }
    }

    private static RoadPoint pointOnPlane(CursorRay ray, double y) {
        if (ray == null || Math.abs(ray.direction().y()) < 1e-8) {
            return null;
        }
        double distance = (y - ray.origin().y()) / ray.direction().y();
        return distance < 0 || distance > ray.maximumDistance()
                ? null : ray.origin().add(ray.direction().scale(distance));
    }
}
