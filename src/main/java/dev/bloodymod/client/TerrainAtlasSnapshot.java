package dev.bloodymod.client;

import com.mojang.blaze3d.platform.NativeImage;
import dev.bloodymod.client.mixin.AtlasSpriteAccess;
import dev.bloodymod.client.mixin.SpriteImageAccess;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.data.AtlasIds;

final class TerrainAtlasSnapshot {
    private static final int RGBA_BYTES = 4;
    private static final int MAX_ATLAS_EDGE = 4096;

    static int upload(Minecraft client, BloodSurface surface) {
        var atlas = client.getAtlasManager().getAtlasOrThrow(AtlasIds.BLOCKS);
        var texture = atlas.getTexture().texture();
        int width = texture.getWidth(0);
        int height = texture.getHeight(0);
        if (width <= 0 || height <= 0 || width > MAX_ATLAS_EDGE || height > MAX_ATLAS_EDGE) {
            throw new IllegalStateException("Terrain atlas outside the native limits: " + width + "x" + height);
        }
        try (var arena = Arena.ofConfined()) {
            var pixels = arena.allocate((long) width * height * RGBA_BYTES);
            var sprites = ((AtlasSpriteAccess) atlas).bloodymod$sprites();
            for (var sprite : sprites) {
                copySprite(pixels, width, height, sprite);
            }
            surface.uploadTerrainAtlas(width, height, pixels);
            return sprites.size();
        }
    }

    private static void copySprite(MemorySegment atlas, int atlasWidth, int atlasHeight, TextureAtlasSprite sprite) {
        var content = sprite.contents();
        NativeImage original = ((SpriteImageAccess) (Object) content).bloodymod$originalImage();
        int width = content.width();
        int height = content.height();
        // The baked UVs start inside the sprite's padded allocation.
        int x = Math.round(sprite.getU0() * atlasWidth);
        int y = Math.round(sprite.getV0() * atlasHeight);
        if (original.format() != NativeImage.Format.RGBA || x < 0 || y < 0
            || width <= 0 || height <= 0 || x + width > atlasWidth || y + height > atlasHeight) {
            throw new IllegalStateException("Unexpected pixel layout for block sprite " + content.name());
        }
        int framesPerRow = original.getWidth() / width;
        if (framesPerRow == 0) {
            throw new IllegalStateException("Missing image frame for block sprite " + content.name());
        }
        int frame = content.isAnimated() ? content.getUniqueFrames().getInt(0) : 0;
        int frameX = frame % framesPerRow * width;
        int frameY = frame / framesPerRow * height;
        if (frame < 0 || frameY + height > original.getHeight()) {
            throw new IllegalStateException("Invalid frame index for block sprite " + content.name());
        }
        var source = MemorySegment.ofBuffer(original.getPixelBytes());
        for (int row = 0; row < height; row++) {
            long from = ((long) (frameY + row) * original.getWidth() + frameX) * RGBA_BYTES;
            long to = ((long) (y + row) * atlasWidth + x) * RGBA_BYTES;
            MemorySegment.copy(source, from, atlas, to, (long) width * RGBA_BYTES);
        }
    }
}
