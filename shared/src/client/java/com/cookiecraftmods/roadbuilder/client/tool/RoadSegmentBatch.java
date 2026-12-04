package com.cookiecraftmods.roadbuilder.client.tool;

import com.cookiecraftmods.roadbuilder.network.RoadGraphSnapshot;
import com.cookiecraftmods.roadbuilder.network.RoadSegment;
import com.cookiecraftmods.roadbuilder.network.RoadStructureSettings;
import com.cookiecraftmods.roadbuilder.networking.RemovalResultSummary;
import com.cookiecraftmods.roadbuilder.preset.RoadPresetCatalogEntry;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

final class RoadSegmentBatch {
    enum Stage { REPLACE, PREVIEW, CONFIRM, REMOVE }

    final ResourceLocation dimension;
    final List<RoadSegment> selection;
    final RoadPresetCatalogEntry preset;
    final RoadStructureSettings structure;
    final boolean preserveStructure;
    Stage stage;
    long revision;
    int index;
    UUID request;
    UUID removalJob;
    int delay;
    int waitTicks;
    private int rateLimitRetries;
    long conflicts;
    private final Set<BlockPos> conflictSamples = new LinkedHashSet<>();

    RoadSegmentBatch(RoadGraphSnapshot graph, List<RoadSegment> selection, Stage stage,
            RoadPresetCatalogEntry preset, RoadStructureSettings structure, boolean preserveStructure) {
        dimension = graph.dimension().location();
        revision = graph.revision();
        this.selection = List.copyOf(selection);
        this.stage = stage;
        this.preset = preset;
        this.structure = structure;
        this.preserveStructure = preserveStructure;
    }

    RoadSegment current() {
        return selection.get(index);
    }

    boolean advance() {
        index++;
        if (stage != Stage.PREVIEW) {
            revision++;
        }
        delay = 3;
        waitTicks = 0;
        rateLimitRetries = 0;
        return index == selection.size();
    }

    boolean retryRateLimitedRequest() {
        if (rateLimitRetries >= 2) {
            return false;
        }
        rateLimitRetries++;
        delay = 20;
        waitTicks = 0;
        return true;
    }

    void addPreview(RemovalResultSummary summary) {
        conflicts += summary.conflictCount();
        for (BlockPos sample : summary.conflictSamples()) {
            if (conflictSamples.size() == RemovalResultSummary.MAX_CONFLICT_SAMPLES) {
                break;
            }
            conflictSamples.add(sample);
        }
    }

    List<BlockPos> conflictSamples() {
        return List.copyOf(conflictSamples);
    }
}
