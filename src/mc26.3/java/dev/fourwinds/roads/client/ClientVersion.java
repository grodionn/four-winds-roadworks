package dev.fourwinds.roads.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignTextSlot;

import static org.lwjgl.sdl.SDLKeycode.*;
import static org.lwjgl.sdl.SDLMouse.*;
import static org.lwjgl.sdl.SDLScancode.*;

/** Client calls whose names differ between 26.x releases. */
final class ClientVersion {
    private ClientVersion() {}

    // Only translate events consumed by the map. Vanilla widgets still expect SDL input.
    static int editorButton(int button) {
        return switch (button) {
            case SDL_BUTTON_LEFT -> 0;
            case SDL_BUTTON_RIGHT -> 1;
            case SDL_BUTTON_MIDDLE -> 2;
            default -> -1;
        };
    }

    static int editorKey(int scan) {
        if (scan>=SDL_SCANCODE_A && scan<=SDL_SCANCODE_Z) return 'A'+scan-SDL_SCANCODE_A;
        if (scan>=SDL_SCANCODE_1 && scan<=SDL_SCANCODE_3) return '1'+scan-SDL_SCANCODE_1;
        return switch (scan) {
            case SDL_SCANCODE_ESCAPE -> PreviewCore.KEY_ESCAPE;
            case SDL_SCANCODE_DELETE -> PreviewCore.KEY_DELETE;
            case SDL_SCANCODE_LEFT -> PreviewCore.KEY_LEFT;
            case SDL_SCANCODE_RIGHT -> PreviewCore.KEY_RIGHT;
            case SDL_SCANCODE_UP -> PreviewCore.KEY_UP;
            case SDL_SCANCODE_DOWN -> PreviewCore.KEY_DOWN;
            case SDL_SCANCODE_HOME -> PreviewCore.KEY_HOME;
            case SDL_SCANCODE_EQUALS -> PreviewCore.KEY_EQUAL;
            case SDL_SCANCODE_MINUS -> PreviewCore.KEY_MINUS;
            case SDL_SCANCODE_KP_PLUS -> PreviewCore.KEY_KP_ADD;
            case SDL_SCANCODE_KP_MINUS -> PreviewCore.KEY_KP_SUBTRACT;
            default -> -1;
        };
    }

    static int editorModifiers(int mods) {
        return ((mods&SDL_KMOD_SHIFT)!=0?PreviewCore.MOD_SHIFT:0)
                | ((mods&SDL_KMOD_CTRL)!=0?PreviewCore.MOD_CONTROL:0)
                | ((mods&SDL_KMOD_GUI)!=0?PreviewCore.MOD_SUPER:0);
    }

    /** A line of the text on the front of a sign. */
    static Component line(SignBlockEntity sign, int line) { return sign.getText(SignTextSlot.FRONT).getMessages(false).get(line); }
    /** Turns the pose about the vertical axis. */
    static void turn(PoseStack pose, float degrees) { pose.rotateDegrees(Axis.YP, degrees); }
}
