package dev.fourwinds.roads.client;

import dev.fourwinds.roads.preview.WorldPreview;
import net.minecraft.client.gui.GuiGraphicsExtractor;

public final class PreviewScreen extends PreviewWidgets {
    public PreviewScreen(WorldPreview.Session session) { super(session); }

    @Override
    protected void upload(int[] pixels, int size, int rows) {
        if (texture != null && !texture.fits(size, rows)) releaseMap();
        if (texture == null) {
            texture = new MapTexture(size, rows);
            texture.register(minecraft.getTextureManager(), MAP);
        }
        texture.update(pixels);
    }

    @Override
    protected void releaseMap() {
        if (texture == null) return;
        minecraft.getTextureManager().release(MAP);
        texture.close();
        texture = null;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        frame(g.mouseX(), g.mouseY());
        drawMap(g, button -> button.extractRenderState(g));
    }
}
