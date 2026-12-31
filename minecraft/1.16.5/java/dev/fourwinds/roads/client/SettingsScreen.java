package dev.fourwinds.roads.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.fourwinds.roads.RoadGame;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** 1.16.5 lacks widget tooltips. Draw the hovered control's tooltip here, including on disabled buttons. */
public final class SettingsScreen extends SettingsCore {
    private final Map<AbstractWidget, Component> tips = new IdentityHashMap<>();

    public SettingsScreen(Screen parent, Mode mode) { super(parent, mode); }

    public static AbstractWidget createWorldButton(Screen parent, int x, int y, int w) {
        return new Button(x, y, w, 20, RoadGame.translated(T + "create_button"),
                p -> SettingsGui.show(Minecraft.getInstance(), forNewWorld(parent)));
    }

    @Override
    protected AbstractWidget button(int x, int y, int w, int h, Component text, Runnable press) {
        return new Button(x, y, w, h, text, b -> press.run());
    }

    @Override
    protected void tooltip(AbstractWidget widget, Component text) { tips.put(widget, text); }

    @Override
    protected <W extends AbstractWidget> W add(W widget) { return addButton(widget); }

    @Override
    protected void clear() {
        buttons.clear();
        children.clear();
        setFocused(null);
        tips.clear();
    }

    @Override
    protected void command(String command) { minecraft.player.chat("/" + command); }

    @Override
    protected void focus(EditBox box) { box.setFocus(true); }

    @Override
    protected void shot(String name) { grab(name); }

    static void grab(String name) {
        Minecraft minecraft = Minecraft.getInstance();
        Screenshot.grab(minecraft.gameDirectory, name + ".png", minecraft.getWindow().getWidth(),
                minecraft.getWindow().getHeight(),
                minecraft.getMainRenderTarget(), message -> {});
    }

    @Override
    public void render(PoseStack pose, int mouseX, int mouseY, float partialTick) {
        frame();
        renderBackground(pose);
        super.render(pose, mouseX, mouseY, partialTick);
        for (Icon i : icons) {
            RenderSystem.pushMatrix();
            RenderSystem.translatef(i.x(), i.y(), i.z());
            RenderSystem.scalef(i.scale(), i.scale(), 1);
            itemRenderer.renderGuiItem(i.stack(), 0, 0);
            RenderSystem.popMatrix();
        }
        for (Mark m : marks)
            frame(pose, m);
        for (Label l : labels) {
            if (l.centered())
                drawCenteredString(pose, font, l.text(), l.x(), l.y(), l.color());
            else
                drawString(pose, font, l.text(), l.x(), l.y(), l.color());
        }
        for (Map.Entry<AbstractWidget, Component> tip : tips.entrySet()) {
            AbstractWidget w = tip.getKey();
            if (w.visible && mouseX >= w.x && mouseY >= w.y && mouseX < w.x + w.getWidth()
                    && mouseY < w.y + w.getHeight()) {
                renderTooltip(pose, font.split(tip.getValue(), Math.max(width / 2 - 20, 170)), mouseX, mouseY);
                break;
            }
        }
    }

    // Draw tooltips above the item icons.
    private static void frame(PoseStack pose, Mark m) {
        pose.pushPose();
        pose.translate(0, 0, 250);
        int x = m.x(), y = m.y(), s = m.size();
        fill(pose, x, y, x + s, y + 1, m.color());
        fill(pose, x, y + s - 1, x + s, y + s, m.color());
        fill(pose, x, y, x + 1, y + s, m.color());
        fill(pose, x + s - 1, y, x + s, y + s, m.color());
        pose.popPose();
    }

    @Override
    public boolean mouseScrolled(double x, double y, double amount) {
        return scrolled(amount) || super.mouseScrolled(x, y, amount);
    }
}
