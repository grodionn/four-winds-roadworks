package dev.fourwinds.roads;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.client.resources.I18n;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

@Mod.EventBusSubscriber(modid = ClassicRoadMod.ID, value = Side.CLIENT)
public final class ClassicWaypostClient extends TileEntitySpecialRenderer<ClassicWaypostTile> {
    // Ink on the oak arms, gilding on the painted plaque.
    private static final int INK = 0xff241b12, GILT = 0xfff0d292;

    @SubscribeEvent
    public static void models(ModelRegistryEvent event) {
        ClientRegistry.bindTileEntitySpecialRenderer(ClassicWaypostTile.class, new ClassicWaypostClient());
    }

    @Override
    public void render(ClassicWaypostTile tile, double x, double y, double z, float partial, int destroy, float alpha) {
        if (tile.getWorld() == null) return;
        IBlockState state = tile.getWorld().getBlockState(tile.getPos());
        if (!(state.getBlock() instanceof ClassicWaypost)) return;
        EnumFacing face = state.getValue(ClassicWaypost.FACING);
        GlStateManager.pushMatrix();
        GlStateManager.translate(x + .5, y, z + .5);
        if (state.getValue(ClassicWaypost.VILLAGE)) {
            String name = tile.village.isEmpty() ? I18n.format("sign.fourwindsroadworks.village") : tile.village;
            draw(face, 19f, name, 20f, .0225f, .92f, INK);
            draw(face, 10.4f, I18n.format("sign.fourwindsroadworks." + face.getName()), 20.5f, .015f, .75f, GILT);
            draw(face, 8f, I18n.format("sign.fourwindsroadworks.distance", tile.distance), 20.5f, .0125f, .75f, GILT);
        } else {
            arm(EnumFacing.EAST, 19.5f);
            arm(EnumFacing.WEST, 19.5f);
            arm(EnumFacing.NORTH, 12.5f);
            arm(EnumFacing.SOUTH, 12.5f);
        }
        GlStateManager.popMatrix();
    }

    private static void arm(EnumFacing face, float height) {
        draw(face, height, I18n.format("sign.fourwindsroadworks." + face.getName()), 19.2f, .0205f, .8f, INK);
    }

    private static void draw(EnumFacing face, float height, String text, float center, float maxScale, float width,
            int colour) {
        FontRenderer font = Minecraft.getMinecraft().fontRenderer;
        int pixels = font.getStringWidth(text);
        float scale = Math.min(maxScale, width / Math.max(1, pixels));
        GlStateManager.pushMatrix();
        GlStateManager.rotate(270 - face.getHorizontalAngle(), 0, 1, 0);
        GlStateManager.translate((center - 8) / 16f, height / 16f, 0);
        for (int i = 0; i < 2; i++) {
            GlStateManager.pushMatrix();
            if (i != 0) GlStateManager.rotate(180, 0, 1, 0);
            GlStateManager.translate(0, 0, 1f / 16 + .006f);
            GlStateManager.scale(scale, -scale, scale);
            font.drawString(text, -pixels / 2f, -3.7f, colour, false);
            GlStateManager.popMatrix();
        }
        GlStateManager.popMatrix();
    }
}
