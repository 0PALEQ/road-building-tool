package com.cookiecraftmods.roadbuilder.client.input;

import com.cookiecraftmods.roadbuilder.client.RoadClientPlatform;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import org.lwjgl.glfw.GLFW;

public final class RoadBuilderKeyBindings {
    private static KeyMapping toggleMode;

    private RoadBuilderKeyBindings() {
    }

    public static void register() {
        if (toggleMode != null) {
            throw new IllegalStateException("Road Builder key bindings are already registered");
        }

        RoadClientPlatform.onRegisterKeys(register -> {
            toggleMode = new KeyMapping(
                    "key.roadbuilder.toggle_mode",
                    InputConstants.Type.KEYSYM,
                    GLFW.GLFW_KEY_B,
                    "key.categories.roadbuilder"
            );
            register.accept(toggleMode);
        });
    }

    public static boolean consumeToggleMode() {
        return toggleMode != null && toggleMode.consumeClick();
    }
}
