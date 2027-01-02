package dev.bloodymod.client.gametest.mixin;

import dev.bloodymod.client.BloodSurface;
import dev.bloodymod.client.TerrainUploadFault;
import java.lang.foreign.MemorySegment;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = BloodSurface.class, remap = false)
abstract class BloodSurfaceUploadFaultMixin {
    @Inject(method = "callTerrainSectionUpload", at = @At("HEAD"), cancellable = true)
    private void simulateExhaustion(int x, int y, int z, MemorySegment cells, MemorySegment quads, long count,
                                    CallbackInfoReturnable<Integer> result) {
        if (TerrainUploadFault.defer(x, y, z)) {
            result.setReturnValue(4);
        }
    }
}
