package com.loontail.network.agent.minecraft.ui;

import com.loontail.network.agent.minecraft.MinecraftBridge;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * The overlay's icon textures (bell, settings, close). PNGs shipped in the agent jar
 * are registered once as runtime GUI textures and blitted, tinted per state. If the
 * running version can't provide the texture pipeline, {@link #draw} returns
 * {@code false} and the caller falls back to the pixel-drawn {@link Canvas} icons.
 *
 * <p>Registration is lazy and happens on the render thread (the first {@link #draw}),
 * where the texture manager and GL context are available.
 */
final class Icons {

    private static final int TEXTURE_SIZE = 64; // authored size of every icon PNG
    private static final String[] NAMES = {"bell", "settings", "close"};

    private final MinecraftBridge bridge;
    private final Map<String, Object> locations = new HashMap<>();
    private boolean registered;

    Icons(MinecraftBridge bridge) {
        this.bridge = bridge;
    }

    /**
     * Draw icon {@code name} centred at (centerX, centerY) at {@code size} pixels,
     * tinted by ARGB {@code color}. Returns {@code false} if textures are unavailable
     * (so the caller can fall back to a pixel-drawn icon).
     */
    boolean draw(Canvas canvas, String name, int centerX, int centerY, int size, int color)
            throws Exception {
        ensureRegistered();
        Object location = locations.get(name);
        if (location == null) {
            return false;
        }
        canvas.blitIcon(location, centerX - size / 2, centerY - size / 2, size, TEXTURE_SIZE, color);
        return true;
    }

    private void ensureRegistered() {
        if (registered) {
            return;
        }
        registered = true;
        if (!bridge.supportsTextureIcons()) {
            return;
        }
        for (String name : NAMES) {
            byte[] png = read("/loontail/network/icons/" + name + ".png");
            Object location = png == null ? null : bridge.registerIconTexture(name, png);
            if (location != null) {
                locations.put(name, location);
            }
        }
    }

    private byte[] read(String resource) {
        try (InputStream input = Icons.class.getResourceAsStream(resource)) {
            return input == null ? null : input.readAllBytes();
        } catch (IOException failure) {
            return null;
        }
    }
}
