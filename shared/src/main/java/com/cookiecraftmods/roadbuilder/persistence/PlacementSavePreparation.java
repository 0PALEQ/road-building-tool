package com.cookiecraftmods.roadbuilder.persistence;

import com.cookiecraftmods.roadbuilder.RoadBuilder;
import com.cookiecraftmods.roadbuilder.placement.BlockChangeLayer;
import com.cookiecraftmods.roadbuilder.placement.PlacementOperation;
import com.cookiecraftmods.roadbuilder.placement.PlacementOwnershipLedger;
import com.cookiecraftmods.roadbuilder.placement.PositionChangeStack;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

final class PlacementSavePreparation {
    private static final long CAPTURE_NANOS_PER_TICK = 3_000_000;
    private final long revision;
    private Iterator<Map.Entry<BlockPos, PositionChangeStack>> remaining;
    private Map<List<BlockChangeLayer>, LongArrayList> groups = new HashMap<>();
    private CompletableFuture<byte[]> compressed;

    PlacementSavePreparation(PlacementOwnershipLedger ledger) {
        revision = ledger.revision();
        remaining = ledger.positionStackIterator();
    }

    long revision() {
        return revision;
    }

    boolean compressing() {
        return compressed != null && !compressed.isDone();
    }

    void advance(PlacementOwnershipLedger ledger) {
        if (compressed != null) {
            return;
        }
        long start = System.nanoTime();
        while (remaining.hasNext()) {
            for (int i = 0; i < 512 && remaining.hasNext(); i++) {
                var entry = remaining.next();
                RoadBuilderPlacementSavedData.addPosition(groups, entry.getKey(), entry.getValue());
            }
            if (remaining.hasNext() && System.nanoTime() - start >= CAPTURE_NANOS_PER_TICK) {
                return;
            }
        }

        var snapshot = groups;
        var operations = ledger.operations();
        remaining = null;
        groups = null;
        compressed = CompletableFuture.supplyAsync(() -> compress(snapshot, operations));
    }

    private static byte[] compress(Map<List<BlockChangeLayer>, LongArrayList> snapshot,
                                   Collection<PlacementOperation> operations) {
        CompoundTag root = new CompoundTag();
        root.put("data", RoadBuilderPlacementSavedData.encode(new CompoundTag(), snapshot, operations));
        NbtUtils.addCurrentDataVersion(root);
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            NbtIo.writeCompressed(root, output);
            return output.toByteArray();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    boolean write(Path target, PlacementOwnershipLedger ledger) {
        try {
            while (compressed == null) {
                advance(ledger);
            }
            byte[] bytes = compressed.join();
            Path temporary = Files.createTempFile(target.toAbsolutePath().getParent(), "roadbuilder-", ".tmp");
            try {
                Files.write(temporary, bytes);
                DurableMutationJournal.replaceCheckpoint(temporary, target);
            } finally {
                Files.deleteIfExists(temporary);
            }
            return true;
        } catch (IOException | CompletionException failure) {
            RoadBuilder.LOGGER.error("Could not save placement history to {}", target, failure);
            return false;
        }
    }
}
