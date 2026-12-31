package dev.fourwinds.roads.client;

import dev.fourwinds.roads.preview.WorldPreview;
import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

abstract class PreviewWidgets extends PreviewCore {
    static final Identifier MAP = Identifier.fromNamespaceAndPath("fourwindsroadworks", "preview_map");
    private static final Identifier[] TEXTURES = new Identifier[ICONS.length];
    static {
        for (Icon i : ICONS)
            if (i.path != null) TEXTURES[i.ordinal()] = Identifier.fromNamespaceAndPath(i.namespace, i.path);
    }
    MapTexture texture;

    PreviewWidgets(WorldPreview.Session session) { super(session); }

    @Override
    protected AbstractWidget button(int x, int y, int w, int h, Component text, Runnable press) {
        return Button.builder(text, b -> press.run()).bounds(x, y, w, h).build();
    }

    @Override
    protected void tooltip(AbstractWidget widget, Component text) { widget.setTooltip(Tooltip.create(text)); }

    @Override
    protected <W extends AbstractWidget> W add(W widget) { return addRenderableWidget(widget); }

    @Override
    protected void clear() { clearWidgets(); }

    @Override
    protected void leave() { minecraft.disconnect(new TitleScreen(), false); }

    @Override
    protected void shot(String name) { SettingsScreen.grab(name); }

    final void drawMap(GuiGraphicsExtractor g, Consumer<AbstractWidget> drawButton) {
        if (map != null && texture != null) {
            g.enableScissor(0, map.y(), width, map.y() + map.height());
            g.blit(MAP, map.x() - padX + slideX, map.y() - padY + slideY, map.x() + map.width() + padX + slideX,
                    map.y() + map.height() + padY + slideY, 0f, 1f, 0f, 1f);
            g.disableScissor();
        }
        for (Op o : ops)
            switch (o.kind()) {
                case ICON -> {
                    var tex = TEXTURES[o.color()];
                    int x = o.x0(), y = o.y0(), size = o.x1();
                    g.blit(tex, x, y, x + size, y + size, 0f, 1f, 0f, 1f);
                }
                case BUTTON -> { // PreviewCore draws the fitted label beside its icon.
                    var b = widget(o);
                    var label = b.getMessage();
                    b.setMessage(EMPTY);
                    drawButton.accept(b);
                    b.setMessage(label);
                }
                case FILL -> g.fill(o.x0(), o.y0(), o.x1(), o.y1(), o.color());
                case TEXT -> g.text(font, o.text(), o.x0(), o.y0(), o.color());
                case CENTERED -> g.centeredText(font, o.text(), o.x0(), o.y0(), o.color());
            }
    }

    @Override
    public boolean keyPressed(KeyEvent e) {
        return key(ClientVersion.editorKey(e.key()), ClientVersion.editorModifiers(e.modifiers()))
                || super.keyPressed(e);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean twice) {
        return super.mouseClicked(e, twice) || pressed(e.x(), e.y(), ClientVersion.editorButton(e.button()));
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        boolean mine = released(e.x(), e.y(), ClientVersion.editorButton(e.button()));
        return super.mouseReleased(e) || mine;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        return dragged(e.x(), e.y(), ClientVersion.editorButton(e.button())) || super.mouseDragged(e, dx, dy);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double across, double amount) {
        return scrolled(x, y, amount) || super.mouseScrolled(x, y, across, amount);
    }
}
