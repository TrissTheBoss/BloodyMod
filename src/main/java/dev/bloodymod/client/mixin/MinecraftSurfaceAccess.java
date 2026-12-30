package dev.bloodymod.client.mixin;

import com.mojang.renderpearl.api.device.GpuSurface;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Minecraft.class)
public interface MinecraftSurfaceAccess {
    @Accessor("windowSurface")
    GpuSurface bloodymod$windowSurface();
}
