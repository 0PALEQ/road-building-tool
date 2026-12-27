package com.cookiecraftmods.roadbuilder.client.tool;

import com.cookiecraftmods.roadbuilder.client.mode.RoadBuilderModeExitReason;
import com.cookiecraftmods.roadbuilder.client.ui.RoadBuilderToolGroup;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoadToolSelectionTest {
    @Test
    void reopeningRestoresFreehandEvenAfterUsingCrosswalks() {
        var controller = new StraightRoadToolController();
        controller.selectGroup(null, RoadBuilderToolGroup.ROADS);
        assertEquals(RoadBuilderTool.STRAIGHT_ROAD, controller.activeTool());

        controller.activateRoadTool(RoadBuilderTool.FREEHAND_DRAW);
        controller.activateCrosswalkTool();
        controller.onModeExited(RoadBuilderModeExitReason.USER_TOGGLED);
        controller.selectGroup(null, RoadBuilderToolGroup.ROADS);

        assertEquals(RoadBuilderToolGroup.ROADS, controller.selectedGroup());
        assertEquals(RoadBuilderTool.FREEHAND_DRAW, controller.activeTool());
        assertEquals(RoadBuilderTool.FREEHAND_DRAW, controller.keyboardFocusedRoadTool().orElseThrow());
    }

    @Test
    void returningToRoadsKeepsTheLastChosenTool() {
        var controller = new StraightRoadToolController();
        controller.activateRoadTool(RoadBuilderTool.SIMPLE_CURVE);
        controller.activateRoadTool(RoadBuilderTool.FREEHAND_DRAW);
        controller.activateCrosswalkTool();

        controller.selectGroup(null, RoadBuilderToolGroup.ROADS);
        assertEquals(RoadBuilderTool.FREEHAND_DRAW, controller.activeTool());
    }

    @Test
    void cancellingAnotherToolReturnsToTheMostRecentRoadSelection() {
        var controller = new StraightRoadToolController();
        controller.activateRoadTool(RoadBuilderTool.FREEHAND_DRAW);
        controller.activateRoadTool(RoadBuilderTool.REPLACE);
        controller.activateCrosswalkTool();

        assertTrue(controller.cancelInteractiveStep());
        assertEquals(RoadBuilderTool.REPLACE, controller.activeTool());
        assertEquals(RoadBuilderTool.REPLACE, controller.keyboardFocusedRoadTool().orElseThrow());
    }
}
