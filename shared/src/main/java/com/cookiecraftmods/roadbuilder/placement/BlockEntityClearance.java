package com.cookiecraftmods.roadbuilder.placement;

import com.cookiecraftmods.roadbuilder.compat.BlockEntityNbt;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Predicate;

public final class BlockEntityClearance {
    public record Obstacle(BlockState source, BlockState target, String dataDigest) {}

    private final Map<BlockPos, Obstacle> approved;
    private final Map<BlockPos, Obstacle> found = new LinkedHashMap<>();
    private final BiFunction<BlockPos, BlockState, CompoundTag> readData;
    private final Predicate<BlockPos> remove;
    private boolean prompting;
    private boolean consumed;

    public static BlockEntityClearance forPlayer(ServerPlayer player, Map<BlockPos, Obstacle> approved) {
        var level = player.serverLevel();
        return new BlockEntityClearance(approved, (pos, state) -> {
            if (player.serverLevel() != level || !player.isCreative() || !level.mayInteract(player, pos)
                    || state.getDestroySpeed(level, pos) < 0 || !level.getBlockState(pos).equals(state)) return null;
            var entity = level.getBlockEntity(pos);
            if (entity == null || entity.isRemoved() || !entity.getBlockState().equals(state)) return null;
            return BlockEntityNbt.saveData(entity, level);
        }, pos -> level.setBlock(pos, Blocks.AIR.defaultBlockState(),
                Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS)
                && level.getBlockState(pos).isAir() && level.getBlockEntity(pos) == null);
    }

    BlockEntityClearance(Map<BlockPos, Obstacle> approved,
            BiFunction<BlockPos, BlockState, CompoundTag> readData, Predicate<BlockPos> remove) {
        this.approved = Map.copyOf(approved);
        this.readData = readData;
        this.remove = remove;
    }

    public Map<BlockPos, Obstacle> pending() {
        return prompting ? Map.copyOf(found) : Map.of();
    }

    boolean include(BlockPos pos, BlockState source, BlockState target) {
        if (consumed || !source.hasBlockEntity() || target.hasBlockEntity()) return false;
        String digest = digest(pos, source);
        if (digest == null) return false;
        found.put(pos.immutable(), new Obstacle(source, target, digest));
        return true;
    }

    PlacementCommitFailureCode finish() {
        if (consumed) return found.isEmpty() ? null : PlacementCommitFailureCode.WORLD_CHANGED_DURING_COMMIT;
        if (found.isEmpty()) return approved.isEmpty() ? null : PlacementCommitFailureCode.WORLD_CHANGED_DURING_COMMIT;
        if (approved.isEmpty()) {
            prompting = true;
            return PlacementCommitFailureCode.CLEARANCE_REQUIRED;
        }
        if (!found.equals(approved)) return PlacementCommitFailureCode.WORLD_CHANGED_DURING_COMMIT;
        consumed = true;
        for (var entry : found.entrySet()) {
            var obstacle = entry.getValue();
            if (!obstacle.dataDigest().equals(digest(entry.getKey(), obstacle.source()))) {
                return PlacementCommitFailureCode.WORLD_CHANGED_DURING_COMMIT;
            }
            if (!remove.test(entry.getKey())) return PlacementCommitFailureCode.WORLD_WRITE_REJECTED;
        }
        found.clear();
        return null;
    }

    private String digest(BlockPos position, BlockState state) {
        try {
            CompoundTag tag = readData.apply(position, state);
            if (tag == null) return null;
            var digest = MessageDigest.getInstance("SHA-256");
            try (var output = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), digest))) {
                tag.write(output);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException | NoSuchAlgorithmException | RuntimeException unreadable) {
            return null;
        }
    }
}
