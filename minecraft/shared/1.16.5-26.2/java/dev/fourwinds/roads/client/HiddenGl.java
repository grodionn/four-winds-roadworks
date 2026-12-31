package dev.fourwinds.roads.client;

import org.lwjgl.glfw.GLFWErrorCallback;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;
import static org.lwjgl.glfw.GLFW.*;

/** A hidden 1 × 1 window owns the compute context. It never presents a frame. */
final class HiddenGl {
    private final long window;
    private long before;
    private GLCapabilities beforeCapabilities;

    private HiddenGl(long window) { this.window = window; }

    static HiddenGl open() {
        // Compute is optional. A refused context shouldn't trigger the game's window error handler.
        GLFWErrorCallback errors = glfwSetErrorCallback(null);
        long window;
        try {
            glfwDefaultWindowHints();
            glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
            glfwWindowHint(GLFW_FOCUSED, GLFW_FALSE);
            glfwWindowHint(GLFW_CLIENT_API, GLFW_OPENGL_API);
            glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 4);
            glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3);
            glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE);
            window = glfwCreateWindow(1, 1, "", 0L, 0L);
        } finally {
            glfwDefaultWindowHints();
            glfwSetErrorCallback(errors);
        }
        return window == 0L ? null : new HiddenGl(window);
    }

    void enter(GLCapabilities capabilities) {
        before = glfwGetCurrentContext();
        try {
            beforeCapabilities = GL.getCapabilities();
        } catch (IllegalStateException none) {
            beforeCapabilities = null;
        }
        glfwMakeContextCurrent(window);
        GL.setCapabilities(capabilities);
    }

    void exit() {
        glfwMakeContextCurrent(before);
        GL.setCapabilities(beforeCapabilities);
        beforeCapabilities = null;
    }

    void close() { glfwDestroyWindow(window); }
}
