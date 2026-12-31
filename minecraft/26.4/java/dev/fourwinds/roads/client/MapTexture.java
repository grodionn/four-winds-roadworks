package dev.fourwinds.roads.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;

final class MapTexture implements AutoCloseable {
    private final TextureResources resources;
    final MapPixels pixels;
    // The encoder copies the bytes at once, so one buffer serves every upload.
    private final ByteBuffer data;

    MapTexture(int width, int height) {
        var gpu = RenderSystem.getDevice();
        int usage = GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING;
        var texture = gpu.createTexture(() -> "Four Winds preview map", usage, GpuFormat.RGBA8_UNORM,
                width, height, 1, 1);
        resources = new TextureResources(texture, gpu.createTextureView(texture),
                RenderSystem.getSamplerCache().getRepeat(FilterMode.NEAREST));
        pixels = new MapPixels(width, height);
        data = ByteBuffer.allocateDirect(width * height * Integer.BYTES).order(ByteOrder.LITTLE_ENDIAN);
    }

    void register(TextureManager textures, Identifier id) {
        textures.registerProvider(id, new ExternalTextureProvider(resources));
    }

    // Releasing an external provider removes the name. Its owner still has to free the texture and view.
    @Override
    public void close() { resources.close(); }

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
        RenderSystem.getDevice().createCommandEncoder().writeToTexture(resources.texture(), data,
                0, 0, left, top, width, height);
    }
}
