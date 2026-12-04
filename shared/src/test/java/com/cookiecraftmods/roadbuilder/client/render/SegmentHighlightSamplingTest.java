package com.cookiecraftmods.roadbuilder.client.render;

import com.cookiecraftmods.roadbuilder.client.tool.RawRoadPreview;
import com.cookiecraftmods.roadbuilder.geometry.RoadPoint;
import com.cookiecraftmods.roadbuilder.geometry.StraightGeometry;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SegmentHighlightSamplingTest {
    @Test
    void longStraightHighlightUsesOneStripAndKeepsBothEndpoints() {
        StraightGeometry geometry = new StraightGeometry(
                new RoadPoint(0.0, 0.0, 0.0),
                new RoadPoint(56.04462507680822, 0.0, 0.0)
        );

        var sections = new RawRoadPreview(geometry, 0.32).crossSections();

        assertEquals(2, sections.size());
        assertEquals(geometry.start().x(), sections.get(0).left().x());
        assertEquals(geometry.end().x(), sections.get(1).right().x());
    }
}
