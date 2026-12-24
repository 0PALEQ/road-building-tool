package com.cookiecraftmods.roadbuilder.placement;

import com.cookiecraftmods.roadbuilder.compat.MinecraftIds;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Set;

/** Stable terrain to restore after demolition, distinct from transaction rollback. */
public final class TerrainRestorationPolicy {
    private static final Set<ResourceLocation> TRAFFICCRAFT_BARRIERS = Set.of(
            MinecraftIds.id("trafficcraft", "guardrail"),
            MinecraftIds.id("trafficcraft", "concrete_barrier"),
            MinecraftIds.id("trafficcraft", "road_barrier_fence"));

    private TerrainRestorationPolicy() {
    }

    public static boolean isDisposable(BlockState state) {
        // Shape alone must never authorize destroying inventories or other block data.
        return !state.hasBlockEntity()
                && !state.isAir()
                && !state.is(Blocks.FARMLAND)
                && !state.is(Blocks.DIRT_PATH)
                && !state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
    }

    public static BlockState restorationState(BlockState state) {
        // Nest clearance releases the bees. Demolition should not recreate the nest.
        if (state.is(Blocks.BEE_NEST)) return Blocks.AIR.defaultBlockState();
        if (isTrafficCraftBarrier(state)) return state.getFluidState().createLegacyBlock();
        if (state.is(Blocks.FARMLAND) || state.is(Blocks.DIRT_PATH)) {
            return Blocks.DIRT.defaultBlockState();
        }
        return isDisposable(state) ? state.getFluidState().createLegacyBlock() : state;
    }

    static boolean restoresBlockEntityOnRollback(BlockState state) {
        return state.is(Blocks.BEE_NEST) || isTrafficCraftBarrier(state);
    }

    static boolean isTrafficCraftBarrier(BlockState state) {
        return state.hasBlockEntity() && isTrafficCraftBarrier(BuiltInRegistries.BLOCK.getKey(state.getBlock()));
    }

    static boolean isTrafficCraftBarrier(ResourceLocation blockId) {
        return TRAFFICCRAFT_BARRIERS.contains(blockId);
    }
}
