package dev.bloodymod.client;

import java.nio.file.Path;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class SurfaceLifecycleTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("BloodyModTest");

    @Override
    public void runTest(ClientGameTestContext context) {
        var reload = context.computeOnClient(Minecraft::reloadResourcePacks);
        context.waitFor(client -> reload.isDone());
        reload.join();
        LOGGER.info("Explicit resource reload completed");

        var builder = context.worldBuilder().setUseConsistentSettings(true).adjustSettings(settings -> {
            settings.setName("BloodyMod Terrain Benchmark");
            settings.setSeed("2604");
            settings.setGenerateStructures(false);
            settings.setWorldType(settings.getNormalPresetList().stream()
                .filter(preset -> preset.preset().is(WorldPresets.NORMAL))
                .findFirst().orElseThrow());
        });
        var world = builder.create();
        var save = world.getWorldSave();
        try (world) {
            world.getConnection().waitForChunksRender();
            world.getServer().runCommand("gamerule minecraft:advance_time false");
            world.getServer().runCommand("gamerule minecraft:advance_weather false");
            world.getServer().runCommand("time set noon");
            world.getServer().runCommand("weather clear");
            world.getServer().runCommand("gamemode spectator @p");
            world.getServer().runCommand("execute positioned -14 0 14 positioned over world_surface run fill ~ ~1 ~ ~ ~5 ~ minecraft:oak_log");
            world.getServer().runCommand("execute positioned -14 0 14 positioned over world_surface run fill ~-2 ~ ~-2 ~2 ~2 ~2 minecraft:oak_leaves[persistent=true] replace air");
            world.getServer().runCommand("execute positioned 0 0 0 positioned over world_surface run tp @p ~ ~24 ~ 45 45");
            world.getConnection().waitForChunksRender();
            LOGGER.info("Fixed-seed benchmark world and camera ready");
            String terrainDll = System.getenv("BLOODYMOD_TERRAIN_PROBE_DLL");
            if (terrainDll != null && !terrainDll.isBlank()) {
                var counts = context.computeOnClient(client -> TerrainSectionProbe.run(client, Path.of(terrainDll)));
                if (counts.opaque() == 0 || counts.cutout() == 0) {
                    throw new IllegalStateException("Both terrain passes must produce vertices: " + counts);
                }
                LOGGER.info("Blood built terrain meshes with {} opaque and {} cutout vertices", counts.opaque(), counts.cutout());
            }
        }
        context.waitFor(client -> client.level == null);
        try (var reopened = save.open()) {
            reopened.getConnection().waitForChunksRender();
            LOGGER.info("Benchmark world reopened");
        }
        context.waitFor(client -> client.level == null);
        LOGGER.info("World join, leave, and reopen completed");
    }
}
