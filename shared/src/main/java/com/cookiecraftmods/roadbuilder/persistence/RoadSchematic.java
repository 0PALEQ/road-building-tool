package com.cookiecraftmods.roadbuilder.persistence;

import com.cookiecraftmods.roadbuilder.RoadBuilder;
import com.cookiecraftmods.roadbuilder.placement.PlannedBlock;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.ByteArrayTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.world.level.block.state.BlockState;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public record RoadSchematic(int width, int length, List<PlannedBlock> blocks) {
    private static final String DIRECTORY = "/assets/roadbuilder/schematics/";

    public static Optional<RoadSchematic> load(String filename) {
        String path = DIRECTORY + filename;
        try (var input = RoadSchematic.class.getResourceAsStream(path)) {
            if (input == null) {
                throw new IOException("missing schematic");
            }
            return Optional.of(read(RoadNbtIo.readCompressed(input)));
        } catch (IOException | CommandSyntaxException | RuntimeException exception) {
            RoadBuilder.LOGGER.error("Could not load road schematic {}", path, exception);
            return Optional.empty();
        }
    }

    public List<PlannedBlock> anchoredAt(BlockPos origin) {
        return blocks.stream().map(block -> new PlannedBlock(
                block.position().subtract(origin), block.targetState())).toList();
    }

    private static RoadSchematic read(CompoundTag tag) throws IOException, CommandSyntaxException {
        int width = tag.get("Width") instanceof NumericTag value ? value.getAsInt() : 0;
        int height = tag.get("Height") instanceof NumericTag value ? value.getAsInt() : 0;
        int length = tag.get("Length") instanceof NumericTag value ? value.getAsInt() : 0;
        if (tag.getInt("Version") != 2 || width < 1 || height < 1 || length < 1
                || !(tag.get("Palette") instanceof CompoundTag palette)
                || !(tag.get("BlockData") instanceof ByteArrayTag data)) {
            throw new IOException("invalid Sponge v2 schematic");
        }
        Map<Integer, BlockState> states = new HashMap<>();
        for (String name : palette.getAllKeys()) {
            BlockState state = BlockStateParser.parseForBlock(
                    BuiltInRegistries.BLOCK.asLookup(), name, false).blockState();
            states.put(palette.getInt(name), state);
        }
        List<PlannedBlock> blocks = new ArrayList<>();
        var input = new ByteArrayInputStream(data.getAsByteArray());
        for (int y = 0; y < height; y++) {
            for (int z = 0; z < length; z++) {
                for (int x = 0; x < width; x++) {
                    BlockState state = states.get(readPaletteIndex(input));
                    if (state == null) {
                        throw new IOException("unknown schematic palette index");
                    }
                    if (!state.isAir()) {
                        blocks.add(new PlannedBlock(new BlockPos(x, y, z), state));
                    }
                }
            }
        }
        if (input.available() != 0 || blocks.isEmpty()) {
            throw new IOException("invalid or empty schematic block data");
        }
        return new RoadSchematic(width, length, List.copyOf(blocks));
    }

    private static int readPaletteIndex(ByteArrayInputStream input) throws IOException {
        int value = 0;
        for (int shift = 0; shift <= 28; shift += 7) {
            int next = input.read();
            if (next < 0) {
                break;
            }
            value |= (next & 0x7f) << shift;
            if ((next & 0x80) == 0) {
                return value;
            }
        }
        throw new IOException("invalid schematic palette index");
    }
}
