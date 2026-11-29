package com.cookiecraftmods.roadbuilder.preset;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;

import java.util.Arrays;
import java.util.Optional;

public enum MedianTrees {
    OFF("off"),
    BIRCH("birch"),
    OAK("oak"),
    MIXED("mixed");

    public static final int MINIMUM_WIDTH = 3;
    public static final Codec<MedianTrees> CODEC = Codec.STRING.comapFlatMap(
            name -> fromSerializedName(name).map(DataResult::success)
                    .orElseGet(() -> DataResult.error(() -> "Unknown median trees option '" + name + "'")),
            MedianTrees::serializedName
    );

    private final String serializedName;

    MedianTrees(String serializedName) {
        this.serializedName = serializedName;
    }

    public static Optional<MedianTrees> fromSerializedName(String name) {
        return Arrays.stream(values()).filter(value -> value.serializedName.equals(name)).findFirst();
    }

    public String serializedName() {
        return serializedName;
    }
}
