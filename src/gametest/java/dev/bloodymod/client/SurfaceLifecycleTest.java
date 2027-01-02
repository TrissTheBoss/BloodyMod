package dev.bloodymod.client;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import dev.bloodymod.client.mixin.MinecraftSurfaceAccess;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorSettings;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.lwjgl.sdl.SDLVideo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class SurfaceLifecycleTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("BloodyModTest");

    @Override
    public void runTest(ClientGameTestContext context) {
        String benchmarkScene = System.getenv("BLOODYMOD_BENCHMARK_SCENE");
        if (benchmarkScene != null) {
            TerrainSceneSweep.run(context, benchmarkScene);
            return;
        }
        if ("1".equals(System.getenv("BLOODYMOD_TERRAIN_PASS_FIXTURE"))) {
            createPassFixture(context);
            return;
        }
        var reload = context.computeOnClient(Minecraft::reloadResourcePacks);
        context.waitFor(client -> reload.isDone());
        reload.join();
        LOGGER.info("Explicit resource reload completed");
        if ("1".equals(System.getenv("BLOODYMOD_TERRAIN_ATLAS_PROBE"))) {
            int sprites = context.computeOnClient(client -> {
                if (!(((MinecraftSurfaceAccess) client).bloodymod$windowSurface() instanceof BloodSurface surface)) {
                    throw new IllegalStateException("The terrain atlas probe requires the opt-in Blood surface");
                }
                return TerrainAtlasSnapshot.upload(client, surface);
            });
            LOGGER.info("Blood uploaded {} block sprites to a Vulkan atlas", sprites);
        }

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
        boolean liveTerrain = "1".equals(System.getenv("BLOODYMOD_TERRAIN"));
        boolean denseRoute = "1".equals(System.getenv("BLOODYMOD_DENSE_TERRAIN_ROUTE"));
        try (world) {
            world.getConnection().waitForChunksRender();
            world.getServer().runCommand("gamerule minecraft:advance_time false");
            world.getServer().runCommand("gamerule minecraft:advance_weather false");
            world.getServer().runCommand("time set noon");
            world.getServer().runCommand("weather clear");
            world.getServer().runCommand("gamemode spectator @p");
            world.getServer().runCommand("execute positioned -14 0 14 positioned over world_surface run fill ~ ~1 ~ ~ ~5 ~ minecraft:oak_log");
            world.getServer().runCommand("execute positioned -14 0 14 positioned over world_surface run fill ~-2 ~ ~-2 ~2 ~2 ~2 minecraft:oak_leaves[persistent=true] replace air");
            if (denseRoute) {
                for (int x = -32; x <= 8; x += 8) {
                    for (int z = 8; z <= 40; z += 8) {
                        String tree = "execute positioned " + x + " 0 " + z + " positioned over world_surface run ";
                        world.getServer().runCommand(tree + "fill ~ ~ ~ ~ ~4 ~ minecraft:oak_log");
                        world.getServer().runCommand(tree + "fill ~-2 ~-1 ~-2 ~2 ~1 ~2 minecraft:oak_leaves[persistent=true] replace air");
                    }
                }
                LOGGER.info("Added 30 woodland trees to the dense terrain route");
            }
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
            if (liveTerrain) {
                context.waitFor(client -> terrainRevision(client) > 0);
                if ("1".equals(System.getenv("BLOODYMOD_TEST_RESIZE"))) {
                    exerciseWindow(context);
                }
                long beforeReload = context.computeOnClient(SurfaceLifecycleTest::terrainRevision);
                var worldReload = context.computeOnClient(Minecraft::reloadResourcePacks);
                context.waitFor(client -> worldReload.isDone());
                worldReload.join();
                context.waitFor(client -> terrainRevision(client) > beforeReload);
                LOGGER.info("Blood rebuilt terrain after an in-world resource reload");
                long initial = context.computeOnClient(SurfaceLifecycleTest::terrainRevision);
                world.getServer().runCommand("setblock -8 75 8 minecraft:gold_block");
                context.waitFor(client -> terrainRevision(client) > initial);
                LOGGER.info("Blood refreshed terrain after a block update");
                boolean profiling = context.computeOnClient(client -> {
                    var profile = terrainSurface(client).frameProfile();
                    if (profile == null) {
                        return false;
                    }
                    profile.phase("stationary");
                    return true;
                });
                if (profiling) {
                    context.waitFor(client -> terrainSurface(client).frameProfile().frames >= (denseRoute ? 600 : 120), 400);
                    context.runOnClient(client -> terrainSurface(client).frameProfile().phase("moving"));
                    context.waitFor(client -> terrainSurface(client).frameProfile().frames >= 1);
                }
                long beforeMove = context.computeOnClient(SurfaceLifecycleTest::terrainRevision);
                world.getServer().runCommand("tp @p 16.5 87 0.5 45 45");
                context.waitFor(client -> client.player != null && client.player.getX() > 16
                    && terrainRevision(client) > beforeMove);
                int retained = context.computeOnClient(client ->
                    ((BloodSurface) ((MinecraftSurfaceAccess) client).bloodymod$windowSurface()).lastRetainedTerrainSections());
                if (retained != 100) {
                    throw new IllegalStateException("Expected 100 resident sections after a one-section move, got " + retained);
                }
                LOGGER.info("Blood retained {} resident sections after a one-section move", retained);
                if (profiling) {
                    int crossings = denseRoute ? 30 : 6;
                    for (int step = 0; step < crossings; step++) {
                        int x = step % 2 == 0 ? 0 : 16;
                        long beforeStep = context.computeOnClient(SurfaceLifecycleTest::terrainRevision);
                        world.getServer().runCommand("tp @p " + (x + 0.5) + " 87 0.5 45 45");
                        context.waitFor(client -> client.player != null && client.player.getX() == x + 0.5
                            && terrainRevision(client) > beforeStep);
                    }
                    context.runOnClient(client -> terrainSurface(client).frameProfile().phase("unlabeled"));
                }
                if ("1".equals(System.getenv("BLOODYMOD_TEST_MEMORY_PRESSURE"))) {
                    verifyUploadRecovery(context, world.getServer());
                }
                if ("1".equals(System.getenv("BLOODYMOD_TEST_ASYNC_MESHING"))) {
                    verifyStaleMeshDiscard(context, world.getServer());
                }
                if ("1".equals(System.getenv("BLOODYMOD_TEST_STREAMING"))) {
                    verifyMissingHaloAcrossMove(context, world.getServer());
                }
                long beforeSwitch = context.computeOnClient(SurfaceLifecycleTest::terrainRevision);
                world.getServer().runCommand("execute in minecraft:the_nether run tp @p 0 96 0");
                // First visits can keep dirtying sections while the destination is generated and lit.
                context.waitFor(client -> client.level != null && client.level.dimension().equals(Level.NETHER)
                    && terrainRevision(client) > beforeSwitch, 600);
                LOGGER.info("Blood uploaded terrain after a dimension switch");
                long nether = context.computeOnClient(SurfaceLifecycleTest::terrainRevision);
                world.getServer().runCommand("execute in minecraft:overworld run tp @p 0.5 87 0.5 45 45");
                context.waitFor(client -> client.level != null && client.level.dimension().equals(Level.OVERWORLD)
                    && terrainRevision(client) > nether, 600);
            }
        }
        context.waitFor(client -> client.level == null);
        waitForGeometryRelease(context, liveTerrain);
        try (var reopened = save.open()) {
            reopened.getConnection().waitForChunksRender();
            if (liveTerrain) {
                context.waitFor(client -> terrainRevision(client) > 0);
            }
            LOGGER.info("Benchmark world reopened");
        }
        context.waitFor(client -> client.level == null);
        waitForGeometryRelease(context, liveTerrain);
        LOGGER.info("World join, leave, and reopen completed");
    }

    private static long terrainRevision(Minecraft client) {
        return terrainSurface(client).terrainReadyRevision();
    }

    private static void verifyStaleMeshDiscard(ClientGameTestContext context, TestServerContext server) {
        int x = TerrainUploadFault.X;
        int y = TerrainUploadFault.Y;
        int z = TerrainUploadFault.Z;
        long old = context.computeOnClient(client -> terrainSurface(client).terrainSectionGeneration(x, y, z));
        if (old == 0) {
            throw new IllegalStateException("Stale mesh fixture requires a resident section");
        }
        try (var gate = new TerrainMeshGate()) {
            server.runCommand("setblock -8 84 8 minecraft:redstone_block");
            context.waitFor(client -> gate.arrived >= 1);
            server.runCommand("setblock -8 84 8 minecraft:lapis_block");
            context.waitFor(client -> client.level.getBlockState(new net.minecraft.core.BlockPos(-8, 84, 8))
                .is(net.minecraft.world.level.block.Blocks.LAPIS_BLOCK));
            context.runOnClient(client -> terrainSurface(client).markTerrainDirty(x / 16, y / 16, z / 16));
            gate.releaseFirst();
            context.waitFor(client -> gate.arrived >= 2);
            context.runOnClient(client -> {
                if (terrainSurface(client).terrainSectionGeneration(x, y, z) != old) {
                    throw new IllegalStateException("Blood published a stale mesh after a block edit");
                }
            });
        }
        context.waitFor(client -> terrainRevision(client) > 0
            && terrainSurface(client).terrainSectionGeneration(x, y, z) > old);
        LOGGER.info("Blood discarded a stale worker mesh and published the newer section");
    }

    private static void verifyUploadRecovery(ClientGameTestContext context, TestServerContext server) {
        int x = TerrainUploadFault.X;
        int y = TerrainUploadFault.Y;
        int z = TerrainUploadFault.Z;
        long beforeEdit = context.computeOnClient(SurfaceLifecycleTest::terrainRevision);
        server.runCommand("setblock -8 84 8 minecraft:diamond_block");
        context.waitFor(client -> terrainRevision(client) > beforeEdit);
        record Resident(long generation, long revision, long presentedFrames) {}
        var old = context.computeOnClient(client -> {
            var surface = terrainSurface(client);
            long generation = surface.terrainSectionGeneration(x, y, z);
            if (generation == 0) {
                throw new IllegalStateException("Memory pressure fixture requires resident terrain");
            }
            TerrainUploadFault.arm();
            var profile = surface.frameProfile();
            return new Resident(generation, surface.terrainReadyRevision(), profile == null ? 0 : profile.frames);
        });
        try {
            server.runCommand("setblock -8 84 8 minecraft:emerald_block");
            context.waitFor(client -> TerrainUploadFault.attempts >= 2);
            context.runOnClient(client -> {
                var surface = terrainSurface(client);
                var profile = surface.frameProfile();
                if (surface.terrainSectionGeneration(x, y, z) != old.generation()
                    || surface.terrainReadyRevision() != 0
                    || !surface.isTerrainSectionPending(x / 16, y / 16, z / 16)
                    || TerrainUploadFault.firstRetryIntervalNs < 250_000_000
                    || (profile != null && profile.frames <= old.presentedFrames())) {
                    throw new IllegalStateException("Terrain allocation retry did not retain and present the old mesh");
                }
            });
        } finally {
            context.runOnClient(client -> TerrainUploadFault.disarm());
        }
        context.waitFor(client -> terrainRevision(client) > old.revision()
            && terrainSurface(client).terrainSectionGeneration(x, y, z) > old.generation());
        LOGGER.info("Blood preserved and presented terrain during memory pressure, then rebuilt it after recovery");
    }

    private static void verifyMissingHaloAcrossMove(ClientGameTestContext context, TestServerContext server) {
        var missing = new ChunkPos(-2, 0);
        long beforeEdit = context.computeOnClient(SurfaceLifecycleTest::terrainRevision);
        server.runCommand("setblock -8 84 8 minecraft:gold_block");
        context.waitFor(client -> terrainRevision(client) > beforeEdit);
        long ready = context.computeOnClient(SurfaceLifecycleTest::terrainRevision);
        var generations = context.computeOnClient(client -> {
            var surface = terrainSurface(client);
            var entries = new long[] {
                surface.terrainSectionGeneration(-16, 80, 0),
                surface.terrainSectionGeneration(32, 80, 32),
                surface.terrainSectionGeneration(48, 80, 0)
            };
            if (entries[0] == 0 || entries[1] == 0 || entries[2] == 0
                || client.level.getChunk(missing.x(), missing.z(), ChunkStatus.FULL, false) == null) {
                throw new IllegalStateException("Streaming fixture must start with all selected sections and their halo");
            }
            client.level.getChunkSource().drop(missing);
            surface.markTerrainDirty(-1, 5, 0);
            return entries;
        });
        context.waitTicks(4);
        assertPendingGeometry(context, missing, generations);

        server.runCommand("tp @p 0.5 87 0.5 45 45");
        context.waitFor(client -> client.player != null && client.player.getX() == 0.5
            && terrainSurface(client).terrainSectionGeneration(48, 80, 0) == 0);
        context.waitTicks(4);
        assertPendingGeometry(context, missing, generations);

        server.runOnServer(minecraft -> {
            var player = minecraft.getPlayerList().getPlayers().getFirst();
            var level = player.level();
            player.connection.send(new ClientboundLevelChunkWithLightPacket(
                level.getChunk(missing.x(), missing.z()), level.getLightEngine(), null, null));
        });
        context.waitFor(client -> terrainRevision(client) > ready);
        context.runOnClient(client -> {
            var surface = terrainSurface(client);
            long recovered = surface.terrainSectionGeneration(-16, 80, 0);
            if (recovered == 0 || recovered == generations[0]
                || surface.terrainSectionGeneration(32, 80, 32) != generations[1]
                || surface.terrainSectionGeneration(-32, 80, 0) == 0) {
                throw new IllegalStateException("Terrain did not recover the dirty section and preserve its clean neighbor");
            }
        });
        LOGGER.info("Blood preserved resident geometry through a missing halo and recovered pending terrain after the move");
    }

    private static void assertPendingGeometry(ClientGameTestContext context, ChunkPos missing, long[] generations) {
        context.runOnClient(client -> {
            var surface = terrainSurface(client);
            if (client.level.getChunk(missing.x(), missing.z(), ChunkStatus.FULL, false) != null
                || terrainRevision(client) != 0
                || !surface.isTerrainSectionPending(-1, 5, 0)
                || surface.terrainSectionGeneration(-16, 80, 0) != generations[0]
                || surface.terrainSectionGeneration(32, 80, 32) != generations[1]
                || surface.terrainSectionGeneration(-32, 80, 0) != 0) {
                throw new IllegalStateException("A missing halo changed resident geometry or allowed terrain readiness");
            }
        });
    }

    private static void exerciseWindow(ClientGameTestContext context) {
        int[][] sizes = {{1064, 660}, {900, 520}, {1200, 700}, {854, 480}};
        for (int[] size : sizes) {
            long revision = context.computeOnClient(SurfaceLifecycleTest::terrainRevision);
            var before = context.computeOnClient(client -> terrainSurface(client).currentConfiguration().orElseThrow());
            context.runOnClient(client -> client.getWindow().setWindowed(size[0], size[1]));
            context.waitFor(client -> terrainSurface(client).currentConfiguration()
                .filter(next -> next.width() != before.width() || next.height() != before.height())
                .isPresent());
            context.runOnClient(client -> {
                if (!SDLVideo.SDL_MinimizeWindow(client.getWindow().handle())) {
                    throw new IllegalStateException("SDL could not minimize the terrain fixture");
                }
            });
            context.waitFor(SurfaceLifecycleTest::windowMinimized);
            context.runOnClient(client -> {
                if (!SDLVideo.SDL_RestoreWindow(client.getWindow().handle())) {
                    throw new IllegalStateException("SDL could not restore the terrain fixture");
                }
            });
            context.waitFor(client -> !windowMinimized(client) && terrainRevision(client) >= revision);
        }
        LOGGER.info("Blood client passed {} resize, minimize and restore cycles with resident terrain", sizes.length);
    }

    private static boolean windowMinimized(Minecraft client) {
        return (SDLVideo.SDL_GetWindowFlags(client.getWindow().handle()) & SDLVideo.SDL_WINDOW_MINIMIZED) != 0;
    }

    static BloodSurface terrainSurface(Minecraft client) {
        if (((MinecraftSurfaceAccess) client).bloodymod$windowSurface() instanceof BloodSurface surface) {
            return surface;
        }
        throw new IllegalStateException("The live terrain test requires the opt-in Blood surface");
    }

    private static void waitForGeometryRelease(ClientGameTestContext context, boolean liveTerrain) {
        if (liveTerrain && context.computeOnClient(client -> terrainSurface(client).frameProfile() != null)) {
            context.waitFor(client -> terrainSurface(client).frameProfile().geometryReleased());
            LOGGER.info("Blood released all section geometry after leaving the world");
        }
    }

    private static void createPassFixture(ClientGameTestContext context) {
        var builder = context.worldBuilder().setUseConsistentSettings(true).adjustSettings(settings -> {
            settings.setName("BloodyMod Terrain Pass Benchmark");
            settings.setSeed("2604");
            settings.setGenerateStructures(false);
            settings.updateDimensions((registries, dimensions) -> {
                var biomes = registries.lookupOrThrow(Registries.BIOME);
                var flat = FlatLevelGeneratorSettings.getDefault(biomes,
                    registries.lookupOrThrow(Registries.STRUCTURE_SET),
                    registries.lookupOrThrow(Registries.PLACED_FEATURE));
                var empty = flat.withBiomeAndLayers(List.of(), Optional.empty(), biomes.getOrThrow(Biomes.PLAINS));
                return dimensions.replaceOverworldGenerator(registries, new FlatLevelSource(empty));
            });
        });
        try (var world = builder.create()) {
            world.getConnection().waitForChunksRender();
            var server = world.getServer();
            server.runCommand("gamerule minecraft:advance_time false");
            server.runCommand("gamerule minecraft:advance_weather false");
            server.runCommand("time set noon");
            server.runCommand("weather clear");
            server.runCommand("gamemode spectator @p");
            server.runCommand("tp @p 0.5 84 0.5 0 45");
            world.getConnection().waitForChunksRender();
            server.runCommand("fill -24 63 0 24 63 31 minecraft:stone");
            for (int z = 4; z <= 28; z += 8) {
                for (int x = -20; x <= 20; x += 8) {
                    int height = 68 + Math.floorMod(x + z, 3) * 2;
                    server.runCommand("fill %d 64 %d %d %d %d minecraft:oak_log".formatted(x, z, x, height, z));
                    server.runCommand("fill %d %d %d %d %d %d minecraft:oak_leaves[persistent=true] replace air"
                        .formatted(x - 2, height - 1, z - 2, x + 2, height + 1, z + 2));
                }
            }
            world.getConnection().waitForChunksRender();
            LOGGER.info("Bounded opaque and cutout terrain pass fixture created");
        }
    }
}
