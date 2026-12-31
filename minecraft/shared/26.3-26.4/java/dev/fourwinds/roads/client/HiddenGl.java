package dev.fourwinds.roads.client;

import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.sdl.SDL_Event;
import org.lwjgl.sdl.SDL_EventFilter;
import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLVideo.*;

/** A hidden 1 × 1 window owns the compute context. It never presents a frame. */
final class HiddenGl {
    private final long window, context;
    private long beforeWindow, before;
    private GLCapabilities beforeCapabilities;

    private HiddenGl(long window, long context) {
        this.window = window;
        this.context = context;
    }

    static HiddenGl open() {
        long window = 0L, context = 0L;
        long current = SDL_GL_GetCurrentContext(), drawn = SDL_GL_GetCurrentWindow();
        try {
            SDL_GL_SetAttribute(SDL_GL_CONTEXT_MAJOR_VERSION, 4);
            SDL_GL_SetAttribute(SDL_GL_CONTEXT_MINOR_VERSION, 3);
            SDL_GL_SetAttribute(SDL_GL_CONTEXT_PROFILE_MASK, SDL_GL_CONTEXT_PROFILE_CORE);
            window = SDL_CreateWindow("", 1, 1, SDL_WINDOW_OPENGL | SDL_WINDOW_HIDDEN | SDL_WINDOW_NOT_FOCUSABLE);
            if (window != 0L) {
                discardWindowEvents(SDL_GetWindowID(window));
                // SDL makes the new context current. Restore the game's context in finally.
                context = SDL_GL_CreateContext(window);
            }
        } finally {
            SDL_GL_ResetAttributes();
            SDL_GL_MakeCurrent(drawn, current);
            if (window != 0L && context == 0L) destroyWindow(window);
        }
        return context == 0L ? null : new HiddenGl(window, context);
    }

    private static void destroyWindow(long window) {
        int id = SDL_GetWindowID(window);
        SDL_DestroyWindow(window);
        discardWindowEvents(id);
    }

    // Minecraft 26.3 handles resize events without checking the window ID. If our 1 × 1
    // resize reaches it, the whole editor shrinks to one pixel. Leave the game's events alone.
    private static void discardWindowEvents(int id) {
        if (id == 0) return;
        try (var keep = SDL_EventFilter.create((unused, address) -> {
            SDL_Event event = SDL_Event.create(address);
            int type = event.type();
            return type < SDL_EVENT_WINDOW_FIRST || type > SDL_EVENT_WINDOW_LAST || event.window().windowID() != id;
        })) {
            SDL_FilterEvents(keep, 0L);
        }
    }

    void enter(GLCapabilities capabilities) {
        beforeWindow = SDL_GL_GetCurrentWindow();
        before = SDL_GL_GetCurrentContext();
        try {
            beforeCapabilities = GL.getCapabilities();
        } catch (IllegalStateException none) {
            beforeCapabilities = null;
        }
        if (!SDL_GL_MakeCurrent(window, context)) throw new IllegalStateException("The hidden context was lost");
        GL.setCapabilities(capabilities);
    }

    void exit() {
        SDL_GL_MakeCurrent(beforeWindow, before);
        GL.setCapabilities(beforeCapabilities);
        beforeCapabilities = null;
    }

    void close() {
        SDL_GL_DestroyContext(context);
        destroyWindow(window);
    }
}
