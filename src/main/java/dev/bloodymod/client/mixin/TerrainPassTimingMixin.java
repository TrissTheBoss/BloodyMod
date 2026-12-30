package dev.bloodymod.client.mixin;

import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.bloodymod.client.TerrainPassBenchmark;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ChunkSectionsToRender.class)
abstract class TerrainPassTimingMixin {
    @Inject(method = "renderGroup", at = @At("HEAD"))
    private void bloodymod$beginTiming(ChunkSectionLayerGroup group, RenderPass pass, GpuSampler sampler,
            GpuTextureView atlas, ChunkSectionsToRender.ImprovedFogTextures fog, boolean a, boolean b, CallbackInfo callback) {
        if (group == ChunkSectionLayerGroup.OPAQUE) {
            TerrainPassBenchmark.beginVanilla(pass);
        }
    }

    @Inject(method = "renderGroup", at = @At("RETURN"))
    private void bloodymod$endTiming(ChunkSectionLayerGroup group, RenderPass pass, GpuSampler sampler,
            GpuTextureView atlas, ChunkSectionsToRender.ImprovedFogTextures fog, boolean a, boolean b, CallbackInfo callback) {
        if (group == ChunkSectionLayerGroup.OPAQUE) {
            TerrainPassBenchmark.endVanilla(pass);
        }
    }
}
