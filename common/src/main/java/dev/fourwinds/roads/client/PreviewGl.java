package dev.fourwinds.roads.client;

import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.Platform;
import org.slf4j.*; // 1.16.5 resolves Logger in this package. Keep the wildcard.

/**
 * Use Minecraft's OpenGL context when it supports compute shaders. Vulkan or an older GL context may require a
 * separate hidden context. Only switch contexts on the render thread.
 */
final class PreviewGl {
    private static final Logger LOG = LoggerFactory.getLogger("Four Winds Roadworks");
    private static final boolean HIDDEN = Boolean.getBoolean("fourwinds.preview.hiddenContext");
    private boolean chosen, usable;
    private HiddenGl own;
    private GLCapabilities capabilities;

    /** Pair a successful call with {@link #exit} in a finally block. On failure, use the CPU. */
    boolean enter() {
        if (!chosen) choose();
        if (!usable) return false;
        if (own != null) own.enter(capabilities);
        return true;
    }

    void exit() { if (own != null) own.exit(); }

    private static GLCapabilities current() {
        try {
            return GL.getCapabilities();
        } catch (IllegalStateException none) {
            return null;
        }
    }

    private void choose() {
        chosen = true;
        try {
            var game = current();
            if (game != null && !HIDDEN && PreviewKernel.supports(game)) {
                usable = true;
                LOG.info("Preview: calculating on the graphics card in the game's OpenGL context");
                return;
            }
            // macOS stops at OpenGL 4.1. An explicit LWJGL limit is the player's choice.
            if (Platform.get() == Platform.MACOSX || System.getProperty("org.lwjgl.opengl.maxVersion") != null) return;
            // Take ownership before probing the driver. Even a failed probe leaves a window to close.
            own = HiddenGl.open();
            if (own == null) return;
            own.enter(null);
            try {
                capabilities = GL.createCapabilities();
                usable = PreviewKernel.supports(capabilities);
            } finally {
                own.exit();
            }
            if (usable) LOG.info("Preview: calculating on the graphics card in a hidden OpenGL context");
        } catch (RuntimeException | LinkageError e) {
            LOG.warn("Preview: no OpenGL context for calculations, using the processor", e);
            usable = false;
        } finally {
            if (!usable) {
                LOG.info("Preview: calculating on the processor");
                close();
            }
        }
    }

    void close() {
        usable = false;
        chosen = true;
        if (own != null) own.close();
        own = null;
        capabilities = null;
    }
}
