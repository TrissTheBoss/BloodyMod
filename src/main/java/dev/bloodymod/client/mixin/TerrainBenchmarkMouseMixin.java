package dev.bloodymod.client.mixin;

import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
abstract class TerrainBenchmarkMouseMixin {
    private static final boolean BLOODYMOD_FIXED_FIXTURE = Boolean.getBoolean("bloodymod.terrainPassFixture");

    @Inject(method = "turnPlayer", at = @At("HEAD"), cancellable = true)
    private void bloodymod$keepBenchmarkCamera(double elapsed, CallbackInfo callback) {
        if (BLOODYMOD_FIXED_FIXTURE) {
            callback.cancel();
        }
    }
}
