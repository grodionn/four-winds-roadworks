package dev.fourwinds.roads.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import net.minecraft.client.renderer.texture.DynamicTexture;

final class MapTexture extends DynamicTexture {
    final MapPixels pixels;
    // The encoder copies the bytes at once, so one buffer serves every upload.
    private final ByteBuffer data;

    MapTexture(int width, int height) {
        super(() -> "Four Winds preview map", width, height, false);
        pixels = new MapPixels(width, height);
        data = ByteBuffer.allocateDirect(width * height * Integer.BYTES).order(ByteOrder.LITTLE_ENDIAN);
    }

    boolean fits(int width, int height) { return pixels.width == width && pixels.height == height; }

    void update(int[] next) {
        if (!pixels.update(next)) return;
        int left = pixels.left, top = pixels.top, width = pixels.right - left, height = pixels.bottom - top;
        data.clear();
        // From 0xAARRGGBB to the texture's R, G, B, A bytes.
        for (int z = top; z < top + height; z++)
            for (int i = z * pixels.width + left, end = i + width; i < end; i++) {
                int argb = next[i];
                data.putInt(argb & 0xff00ff00 | argb >> 16 & 0xff | (argb & 0xff) << 16);
            }
        data.flip();
        RenderSystem.getDevice().createCommandEncoder().writeToTexture(getTexture(), data, NativeImage.Format.RGBA, 0,
                0, left, top, width, height);
    }
}
