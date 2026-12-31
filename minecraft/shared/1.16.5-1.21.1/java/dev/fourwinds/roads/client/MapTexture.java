package dev.fourwinds.roads.client;

import com.mojang.blaze3d.platform.TextureUtil;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.server.packs.resources.ResourceManager;
import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.GL_BGRA;
import static org.lwjgl.opengl.GL12.GL_UNSIGNED_INT_8_8_8_8_REV;

final class MapTexture extends AbstractTexture {
    final MapPixels pixels;
    // One reusable direct buffer. Passing a Java array to GL can copy it across JNI again.
    private final IntBuffer data;

    MapTexture(int width, int height) {
        pixels = new MapPixels(width, height);
        data = ByteBuffer.allocateDirect(width * height * Integer.BYTES).order(ByteOrder.nativeOrder()).asIntBuffer();
        TextureUtil.prepareImage(getId(), width, height);
        setFilter(false, false);
    }

    @Override
    public void load(ResourceManager resources) {}

    boolean fits(int width, int height) { return pixels.width == width && pixels.height == height; }

    void update(int[] next) {
        if (!pixels.update(next)) return;
        int left = pixels.left, top = pixels.top, width = pixels.right - left, height = pixels.bottom - top;
        data.clear();
        for (int z = 0; z < height; z++)
            data.put(next, (top + z) * pixels.width + left, width);
        data.flip();
        bind();
        // GL reads a packed 0xAARRGGBB int as B, G, R, A, least significant component first.
        // Reset row length and pixel skips left by earlier Minecraft uploads.
        glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
        glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
        glPixelStorei(GL_UNPACK_SKIP_PIXELS, 0);
        glPixelStorei(GL_UNPACK_SKIP_ROWS, 0);
        glTexSubImage2D(GL_TEXTURE_2D, 0, left, top, width, height, GL_BGRA, GL_UNSIGNED_INT_8_8_8_8_REV, data);
    }
}
