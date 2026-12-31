package dev.fourwinds.roads.client;

import dev.fourwinds.roads.RoadGame;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.StairBlock;
import org.joml.Matrix3x2f;
import org.joml.Matrix3x2fc;

abstract class SettingsWidgets extends SettingsCore {
    private final List<MenuBlock> menuBlocks = new ArrayList<>();

    SettingsWidgets(Screen parent, Mode mode) { super(parent, mode); }

    public static AbstractWidget createWorldButton(Screen parent, int x, int y, int w) {
        var b = Button
                .builder(RoadGame.translated(T + "create_button"),
                        p -> SettingsGui.show(Minecraft.getInstance(), forNewWorld(parent)))
                .bounds(x, y, w, 20).build();
        b.setTooltip(Tooltip.create(RoadGame.translated(T + "create_button.hint")));
        return b;
    }

    @Override
    protected AbstractWidget button(int x, int y, int w, int h, Component text, Runnable press) {
        return Button.builder(text, b -> press.run()).bounds(x, y, w, h).build();
    }

    @Override
    protected void tooltip(AbstractWidget widget, Component text) { widget.setTooltip(Tooltip.create(text)); }

    @Override
    protected <W extends AbstractWidget> W add(W widget) { return addRenderableWidget(widget); }

    @Override
    protected void clear() {
        clearWidgets();
        menuBlocks.clear();
    }

    @Override
    protected void command(String command) { minecraft.getConnection().sendCommand(command); }

    @Override
    protected void focus(EditBox box) { box.setFocused(true); }

    @Override
    protected void shot(String name) { grab(name); }

    static void grab(String name) {
        Minecraft minecraft = Minecraft.getInstance();
        Screenshot.grab(minecraft.gameDirectory, name + ".png", SettingsGui.target(minecraft), 1, message -> {});
    }

    @Override
    void icon(Block block, int x, int y, int z, int scale) {
        if (minecraft.level != null) {
            super.icon(block, x, y, z, scale);
            return;
        }
        // Since 26.1 an ItemStack needs components supplied by a world. On the title and
        // create-world screens we already have the baked block models, so use their textures.
        boolean stairs = block instanceof StairBlock;
        var state = block.defaultBlockState();
        var model = minecraft.getModelManager().getBlockStateModelSet().get(state);
        var side = model.particleMaterial().sprite();
        var parts = new ArrayList<BlockStateModelPart>();
        model.collectParts(RandomSource.create(0), parts);
        for (var part : parts) {
            var faces = part.getQuads(Direction.UP);
            if (faces.isEmpty()) continue;
            var top = faces.getFirst().materialInfo();
            var tint = top.isTinted() ? minecraft.getBlockColors().getTintSource(state, top.tintIndex()) : null;
            int color = tint == null ? -1 : tint.color(state) | 0xFF000000;
            menuBlocks.add(new MenuBlock(top.sprite(), side, color, stairs, x, y, scale));
            return;
        }
        menuBlocks.add(new MenuBlock(side, side, -1, stairs, x, y, scale));
    }

    // A full block spans 7 px along each edge of the diamond in PatternTab.preview.
    // Moving one pixel to the right along the front face moves half a pixel down.
    private record Box(Matrix3x2fc top, Matrix3x2fc left, Matrix3x2fc right) {
        Box(float y, float width, float height) {
            this(new Matrix3x2f(width, width / 2, -7, 3.5f, 8, y),
                    new Matrix3x2f(width, width / 2, 0, height, 1, y + 3.5f),
                    new Matrix3x2f(7, -3.5f, 0, height, 1 + width, y + 3.5f + width / 2));
        }
    }

    private record MenuBlock(TextureAtlasSprite top, TextureAtlasSprite side, int color, boolean stairs, int x, int y,
            int scale) {
        private static final Box CUBE = new Box(1, 7, 7);
        private static final Box LOWER_STEP = new Box(4.5f, 7, 3.5f);
        private static final Box UPPER_STEP = new Box(1, 3.5f, 3.5f);

        void draw(GuiGraphicsExtractor g) {
            g.pose().pushMatrix();
            g.pose().translate(x, y);
            g.pose().scale(scale, scale);
            if (stairs) {
                drawBox(g, LOWER_STEP);
                drawBox(g, UPPER_STEP);
            } else {
                drawBox(g, CUBE);
            }
            g.pose().popMatrix();
        }

        private void drawBox(GuiGraphicsExtractor g, Box box) {
            face(g, box.left(), side, 0xFFBDBDBD);
            face(g, box.right(), side, 0xFF949494);
            face(g, box.top(), top, color);
        }

        private static void face(GuiGraphicsExtractor g, Matrix3x2fc pose, TextureAtlasSprite sprite, int color) {
            g.pose().pushMatrix();
            g.pose().mul(pose);
            SettingsScreen.drawFace(g, sprite, color);
            g.pose().popMatrix();
        }
    }

    final void drawIcons(GuiGraphicsExtractor g) {
        for (Icon i : icons) {
            g.pose().pushMatrix();
            g.pose().translate(i.x(), i.y());
            g.pose().scale(i.scale(), i.scale());
            g.item(i.stack(), 0, 0);
            g.pose().popMatrix();
        }
        for (MenuBlock block : menuBlocks) block.draw(g);
        for (Mark m : marks)
            g.outline(m.x(), m.y(), m.size(), m.size(), m.color());
        for (Label l : labels) {
            if (l.centered())
                g.centeredText(font, l.text(), l.x(), l.y(), l.color());
            else
                g.text(font, l.text(), l.x(), l.y(), l.color());
        }
    }

    @Override
    public boolean mouseScrolled(double x, double y, double across, double amount) {
        return scrolled(amount) || super.mouseScrolled(x, y, across, amount);
    }
}
