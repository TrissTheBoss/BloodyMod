package dev.bloodymod.client.mixin;

import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.GpuFence;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.device.GpuSurface;
import dev.bloodymod.client.BloodSurface;
import dev.bloodymod.client.TerrainPassBenchmark;
import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class MinecraftSurfaceMixin {
    @Shadow @Final private Window window;
    @Shadow @Final private GpuSurface windowSurface;

    @Redirect(method = "<init>", at = @At(value = "INVOKE", target =
        "Lcom/mojang/renderpearl/api/device/GpuDevice;createSurface(JLjava/util/function/BooleanSupplier;Z)Lcom/mojang/renderpearl/api/device/GpuSurface;"))
    private GpuSurface bloodymod$createSurface(GpuDevice device, long sdlWindow, BooleanSupplier visible, boolean dxgi) {
        GpuSurface experimental = BloodSurface.tryOpen(window, ((Minecraft) (Object) this)::stop);
        return experimental == null ? device.createSurface(sdlWindow, visible, dxgi) : experimental;
    }

    @Inject(method = "renderFrame", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/GameRenderer;render()V"))
    private void bloodymod$updateTerrain(boolean tick, CallbackInfo callback) {
        Minecraft client = (Minecraft) (Object) this;
        TerrainPassBenchmark.observeFrame(client);
        if (windowSurface instanceof BloodSurface surface) {
            surface.updateTerrain(client);
        }
    }

    @Inject(method = "close", at = @At("HEAD"))
    private void bloodymod$drainHostRendering(CallbackInfo callback) {
        TerrainPassBenchmark.close();
        if (windowSurface instanceof BloodSurface) {
            // The vanilla device still services Minecraft's off-screen work.
            var encoder = RenderSystem.getDevice().createCommandEncoder();
            try (var fence = encoder.createFence()) {
                encoder.submit();
                fence.awaitCompletion(GpuFence.NO_TIMEOUT);
            }
        }
    }
}
