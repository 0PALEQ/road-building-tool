package com.cookiecraftmods.roadbuilder.client.tool;

import com.cookiecraftmods.roadbuilder.client.ui.RoadBuilderToolbarLayout;
import com.cookiecraftmods.roadbuilder.network.RoadStructureSettings.QuaySide;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoadTypeWorkflowTest {
    @Test
    void hoverOpensMenuAndQuaySwitchesCanBeToggledInEitherOrder() {
        var tool = new StraightRoadToolController();
        var layout = RoadBuilderToolbarLayout.create(400, 240);
        var selector = layout.structureTypeButton(false);
        var options = tool.structureOptions();
        var quay = layout.structureOption(false, options.indexOf(RoadTypeChoice.QUAY), options.size());
        assertFalse(tool.updateStructureMenu(layout, quay.x(), quay.y()));
        assertTrue(tool.updateStructureMenu(layout, selector.x(), selector.y()));
        assertTrue(tool.updateStructureMenu(layout, quay.x(), quay.y()));
        assertTrue(tool.handleStructureClick(layout, quay.x(), quay.y()));
        assertEquals(RoadTypeChoice.QUAY, tool.roadType());
        assertEquals(QuaySide.NONE, tool.quaySide());
        for (boolean firstLeft : new boolean[]{true, false}) {
            var first = layout.quayButton(firstLeft);
            var second = layout.quayButton(!firstLeft);
            assertTrue(tool.handleStructureClick(layout, first.x(), first.y()));
            assertEquals(firstLeft ? QuaySide.LEFT : QuaySide.RIGHT, tool.quaySide());
            assertTrue(tool.handleStructureClick(layout, second.x(), second.y()));
            assertEquals(QuaySide.BOTH, tool.quaySide());
            assertTrue(tool.handleStructureClick(layout, first.x(), first.y()));
            assertEquals(firstLeft ? QuaySide.RIGHT : QuaySide.LEFT, tool.quaySide());
            assertTrue(tool.handleStructureClick(layout, second.x(), second.y()));
            assertEquals(QuaySide.NONE, tool.quaySide());
        }
        var trigger = layout.structureTypeButton(true);
        assertTrue(tool.updateStructureMenu(layout, trigger.x(), trigger.y()));
        assertFalse(tool.updateStructureMenu(layout, trigger.right(), trigger.y()));
        assertTrue(tool.updateStructureMenu(layout, trigger.x(), trigger.y()));
        var auto = layout.structureOption(true, 0, options.size());
        assertTrue(tool.handleStructureClick(layout, auto.x(), auto.y()));
        assertEquals(RoadTypeChoice.AUTOMATIC, tool.roadType());
    }
}
