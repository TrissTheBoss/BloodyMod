package dev.bloodymod.client.mixin;

import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.frontend.FrontendRenderPass;
import dev.bloodymod.client.TerrainPassBenchmark;
import java.util.Collection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FrontendRenderPass.class)
abstract class VanillaTerrainDrawMixin {
    @Inject(method = "drawIndexedIndirect", at = @At("RETURN"))
    private void bloodymod$countIndirectTerrainDraws(GpuBufferSlice commands, int drawCount, CallbackInfo callback) {
        TerrainPassBenchmark.recordedVanillaDraws(1, drawCount);
    }

    @Inject(method = "drawMultipleIndexed", at = @At("RETURN"))
    private void bloodymod$countSeparateTerrainDraws(Collection<?> draws, Collection<String> uniforms,
            Object state, CallbackInfo callback) {
        int drawCount = draws.size();
        TerrainPassBenchmark.recordedVanillaDraws(drawCount, drawCount);
    }
}
