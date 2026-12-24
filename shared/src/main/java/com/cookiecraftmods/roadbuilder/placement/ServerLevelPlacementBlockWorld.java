package com.cookiecraftmods.roadbuilder.placement;

import com.cookiecraftmods.roadbuilder.compat.BlockEntityNbt;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.Objects;

public final class ServerLevelPlacementBlockWorld implements PlacementBlockWorld {
    private static final int UPDATE_FLAGS = Block.UPDATE_ALL | Block.UPDATE_SUPPRESS_DROPS;
    private static final int RESTORATION_UPDATE_FLAGS = Block.UPDATE_CLIENTS
            | Block.UPDATE_KNOWN_SHAPE
            | Block.UPDATE_SUPPRESS_DROPS;
    private static final int CONSTRUCTION_UPDATE_FLAGS = Block.UPDATE_CLIENTS
            | Block.UPDATE_KNOWN_SHAPE
            | Block.UPDATE_SUPPRESS_DROPS;

    private final ServerLevel level;
    private final BlockEntityClearance clearance;

    public ServerLevelPlacementBlockWorld(ServerLevel level) {
        this(level, null);
    }

    public ServerLevelPlacementBlockWorld(ServerLevel level, BlockEntityClearance clearance) {
        this.level = Objects.requireNonNull(level, "level");
        this.clearance = clearance;
    }

    @Override
    public BlockEntityClearance blockEntityClearance() {
        return clearance;
    }

    public ServerLevel level() {
        return level;
    }

    @Override
    public ResourceKey<Level> dimension() {
        return level.dimension();
    }

    @Override
    public int minimumBuildHeight() {
        return level.getMinBuildHeight();
    }

    @Override
    public int maximumBuildHeight() { return level.getMaxBuildHeight(); }

    @Override
    public int highestBlockY(int x, int z) {
        // Level#getHeight skips unloaded chunks. Read the same chunk that
        // blockState() would query so excavation also works beyond the loaded ring.
        var chunk = level.getChunk(x >> 4, z >> 4);
        return chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
    }

    @Override
    public BlockState blockState(BlockPos position) {
        return level.getBlockState(position);
    }

    @Override
    public boolean hasBlockEntity(BlockPos position) {
        return level.getBlockEntity(position) != null;
    }

    @Override
    public boolean canClearBeeNest(BlockPos position, BlockState state) {
        return state.is(Blocks.BEE_NEST)
                && level.getBlockEntity(position) instanceof BeehiveBlockEntity nest
                && nest.getBlockState().is(Blocks.BEE_NEST);
    }

    @Override
    public boolean canClearBlockEntityForPlacement(BlockPos position, BlockState state) {
        return canClearBeeNest(position, state)
                || TerrainRestorationPolicy.isTrafficCraftBarrier(state) && hasDefaultBlockEntityData(position, state);
    }

    private boolean hasDefaultBlockEntityData(BlockPos position, BlockState state) {
        var current = level.getBlockEntity(position);
        if (current == null || !current.getBlockState().is(state.getBlock())
                || !(state.getBlock() instanceof EntityBlock block)) {
            return false;
        }
        try {
            var fresh = block.newBlockEntity(position, current.getBlockState());
            if (fresh == null || fresh.getType() != current.getType()) return false;
            fresh.setLevel(level);
            return BlockEntityNbt.saveData(current, level).equals(BlockEntityNbt.saveData(fresh, level));
        } catch (RuntimeException unavailableData) {
            return false;
        }
    }

    @Override
    public boolean setBlockState(BlockPos position, BlockState state) {
        return writeBlock(position, state, UPDATE_FLAGS);
    }

    @Override
    public boolean setBlockStateForConstruction(
            BlockPos position,
            BlockState state
    ) {
        return writeBlock(position, state, CONSTRUCTION_UPDATE_FLAGS);
    }

    @Override
    public boolean setBlockStateForRestoration(
            BlockPos position,
            BlockState state
    ) {
        return writeBlock(position, state, RESTORATION_UPDATE_FLAGS);
    }

    private boolean writeBlock(BlockPos position, BlockState target, int flags) {
        var source = level.getBlockState(position);
        if (source.hasBlockEntity() && !target.hasBlockEntity() && !canClearBlockEntityForPlacement(position, source)) {
            return false;
        }
        if (source.is(Blocks.BEE_NEST) && !target.hasBlockEntity()) {
            if (!(level.getBlockEntity(position) instanceof BeehiveBlockEntity nest)) return false;
            if (!nest.isEmpty()) {
                nest.emptyAllLivingFromHive(null, source, BeehiveBlockEntity.BeeReleaseStatus.EMERGENCY);
                if (!nest.isEmpty()) return false;
            }
        }
        return level.setBlock(position, target, flags);
    }
}
