package dev.bloodymod.client.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.bloodymod.client.TerrainPassBenchmark;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.chunk.SectionMesh.SectionDraw;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LevelRenderer.class)
abstract class VanillaTerrainPreparationMixin {
    @Unique
    private static final List<ChunkSectionLayer> bloodymod$opaqueLayers = List.of(ChunkSectionLayerGroup.OPAQUE.layers());

    @Inject(method = "extractSectionDrawGroups", at = @At("HEAD"))
    private void bloodymod$resetTerrainCounts(boolean reverse, List<?> sections, Map<?, ?> groups,
            CallbackInfoReturnable<Integer> callback) {
        TerrainPassBenchmark.beginVanillaPreparation();
    }

    @Inject(method = "extractSectionDrawGroups",
        at = @At(value = "NEW", target = "(IIIII)Lnet/minecraft/client/renderer/DynamicGpuData$IndexedDraw;"))
    private void bloodymod$countTerrainIndices(boolean reverse, List<?> sections, Map<?, ?> groups,
            CallbackInfoReturnable<Integer> callback, @Local ChunkSectionLayer layer, @Local SectionDraw draw) {
        if (TerrainPassBenchmark.countVanillaWorkload() && bloodymod$opaqueLayers.contains(layer)) {
            TerrainPassBenchmark.preparedVanillaDraw(draw.indexCount());
        }
    }
}
