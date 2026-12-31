package dev.fourwinds.roads.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

public final class SettingsScreen extends SettingsWidgets {
    public SettingsScreen(Screen parent, Mode mode) { super(parent, mode); }

    static KeyEvent enterKey() { return new KeyEvent(257, 0, 0, false); }

    static void drawFace(GuiGraphicsExtractor g, TextureAtlasSprite sprite, int color) {
        g.blitSprite(GuiPipeline.TEXTURED, sprite, 0, 0, 1, 1, color);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        frame();
        super.extractRenderState(g);
        drawIcons(g);
    }
}
