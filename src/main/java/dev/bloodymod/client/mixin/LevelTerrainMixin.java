package dev.bloodymod.client.mixin;

import dev.bloodymod.client.BloodSurface;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.extract.LevelExtractor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelExtractor.class)
abstract class LevelTerrainMixin {
    @Inject(method = "setSectionDirty(IIIZ)V", at = @At("HEAD"))
    private void bloodymod$terrainDirty(int x, int y, int z, boolean playerChanged, CallbackInfo callback) {
        var client = Minecraft.getInstance();
        if (client != null && ((MinecraftSurfaceAccess) client).bloodymod$windowSurface() instanceof BloodSurface surface) {
            if (client.isSameThread()) {
                surface.markTerrainDirty(x, y, z);
            } else {
                client.execute(() -> surface.markTerrainDirty(x, y, z));
            }
        }
    }
}
