package dev.fourwinds.roads.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.fourwinds.roads.preview.WorldPreview;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

public final class PreviewScreen extends PreviewCore {
    private static final ResourceLocation MAP = new ResourceLocation("fourwindsroadworks", "preview_map");
    private final Map<AbstractWidget, Component> tips = new IdentityHashMap<>();
    private static final ResourceLocation[] TEXTURES = new ResourceLocation[ICONS.length];
    static {
        for (Icon i : ICONS)
            if (i.path != null) TEXTURES[i.ordinal()] = new ResourceLocation(i.namespace, i.path);
    }
    private MapTexture texture;

    public PreviewScreen(WorldPreview.Session session) { super(session); }

    @Override
    protected AbstractWidget button(int x, int y, int w, int h, Component text, Runnable press) {
        return new Button(x, y, w, h, text, b -> press.run());
    }

    @Override
    protected void tooltip(AbstractWidget widget, Component text) { tips.put(widget, text); }

    @Override
    protected <W extends AbstractWidget> W add(W widget) { return addRenderableWidget(widget); }

    @Override
    protected void clear() {
        clearWidgets();
        tips.clear();
    }

    @Override
    protected void upload(int[] pixels, int size, int rows) {
        if (texture != null && !texture.fits(size, rows)) releaseMap();
        if (texture == null) {
            texture = new MapTexture(size, rows);
            minecraft.getTextureManager().register(MAP, texture);
        }
        texture.update(pixels);
    }

    @Override
    protected void releaseMap() {
        if (texture == null) return;
        // Up to 1.19.2 the manager's own release() deletes the texture and still keeps it: the next register() would
        // delete that number a second time, when the new map already has it.
        texture.releaseId();
        texture = null;
    }

    @Override
    protected void leave() { minecraft.clearLevel(new TitleScreen()); }

    @Override
    protected void shot(String name) { SettingsScreen.grab(name); }

    @Override
    public void render(PoseStack pose, int mouseX, int mouseY, float partialTick) {
        frame(mouseX, mouseY);
        boolean previous = PreviewSamplers.drawing;
        PreviewSamplers.drawing = true;
        try {
            paint(pose, mouseX, mouseY, partialTick);
        } finally {
            PreviewSamplers.drawing = previous;
        }
    }

    private void paint(PoseStack pose, int mouseX, int mouseY, float partialTick) {
        renderBackground(pose);
        if (map != null && texture != null) {
            // Extend the texture beyond the frame so small pans only change the draw position.
            double scale = minecraft.getWindow().getGuiScale();
            RenderSystem.enableScissor(0, (int) Math.round((height - map.y() - map.height()) * scale),
                    minecraft.getWindow().getWidth(), (int) Math.round(map.height() * scale));
            RenderSystem.setShader(GameRenderer::getPositionTexShader);
            RenderSystem.setShaderTexture(0, MAP);
            RenderSystem.setShaderColor(1, 1, 1, 1);
            blit(pose, map.x() - padX + slideX, map.y() - padY + slideY, map.width() + 2 * padX,
                    map.height() + 2 * padY,
                    0, 0, map.cols(), map.rows(), map.cols(), map.rows());
            RenderSystem.disableScissor();
        }
        for (int i = 0; i < ops.size(); i++) {
            Op o = ops.get(i);
            switch (o.kind()) {
                case ICON -> {
                    var tex = TEXTURES[o.color()];
                    int x = o.x0(), y = o.y0(), size = o.x1();
                    RenderSystem.setShader(GameRenderer::getPositionTexShader);
                    RenderSystem.setShaderTexture(0, tex);
                    RenderSystem.setShaderColor(1, 1, 1, 1);
                    blit(pose, x, y, size, size, 0, 0, 16, 16, 16, 16);
                }
                case BUTTON -> { // PreviewCore draws the fitted label beside its icon.
                    var b = widget(o);
                    var label = b.getMessage();
                    b.setMessage(EMPTY);
                    b.render(pose, mouseX, mouseY, partialTick);
                    b.setMessage(label);
                }
                case FILL -> i = rectangles(pose, i);
                case TEXT -> drawString(pose, font, o.text(), o.x0(), o.y0(), o.color());
                case CENTERED -> drawCenteredString(pose, font, o.text(), o.x0(), o.y0(), o.color());
            }
        }
        for (var tip : tips.entrySet()) {
            AbstractWidget w = tip.getKey();
            if (w.visible && mouseX >= w.x && mouseY >= w.y && mouseX < w.x + w.getWidth()
                    && mouseY < w.y + w.getHeight()) {
                renderTooltip(pose, font.split(tip.getValue(), Math.max(width / 2 - 20, 170)), mouseX, mouseY);
                break;
            }
        }
    }

    // Batch consecutive fills. Reordering them around labels or icons changes how translucent overlays blend.
    private int rectangles(PoseStack pose, int first) {
        var at = pose.last().pose();
        var buffer = Tesselator.getInstance().getBuilder();
        RenderSystem.enableBlend();
        RenderSystem.disableTexture();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        int end = first;
        for (; end < ops.size() && ops.get(end).kind() == Kind.FILL; end++) {
            Op o = ops.get(end);
            int x0 = Math.min(o.x0(), o.x1()), x1 = Math.max(o.x0(), o.x1()), y0 = Math.min(o.y0(), o.y1()),
                    y1 = Math.max(o.y0(), o.y1());
            int a = o.color() >>> 24, r = o.color() >> 16 & 255, g = o.color() >> 8 & 255, b = o.color() & 255;
            buffer.vertex(at, x0, y1, 0).color(r, g, b, a).endVertex();
            buffer.vertex(at, x1, y1, 0).color(r, g, b, a).endVertex();
            buffer.vertex(at, x1, y0, 0).color(r, g, b, a).endVertex();
            buffer.vertex(at, x0, y0, 0).color(r, g, b, a).endVertex();
        }
        Tesselator.getInstance().end();
        RenderSystem.enableTexture();
        RenderSystem.disableBlend();
        return end - 1;
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        return key(key, modifiers) || super.keyPressed(key, scan, modifiers);
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        return super.mouseClicked(x, y, button) || pressed(x, y, button);
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        boolean mine = released(x, y, button);
        return super.mouseReleased(x, y, button) || mine;
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        return dragged(x, y, button) || super.mouseDragged(x, y, button, dx, dy);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double amount) {
        return scrolled(x, y, amount) || super.mouseScrolled(x, y, amount);
    }
}
