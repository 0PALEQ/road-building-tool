package com.cookiecraftmods.roadbuilder.placement;

import net.minecraft.core.BlockPos;

import java.util.List;

record RoadDecoration(BlockPos ground, List<PlannedBlock> blocks) {}
