package dev.bloodymod.client;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.flat.FlatLayerInfo;
import net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorSettings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class TerrainSceneSweep {
    private static final Logger LOGGER = LoggerFactory.getLogger("BloodyModTest");
    private static final int[] DISTANCES = {16, 8, 4};
    private static final int WARMUP_FRAMES = 180;
    private static final int STATIONARY_FRAMES = 300;
    private static final int CROSSINGS = 12;

    private TerrainSceneSweep() {}

    static void run(ClientGameTestContext context, String scene) {
        if (!List.of("open", "woodland", "cavern").contains(scene)) {
            throw new IllegalArgumentException("Expected open, woodland or cavern, got " + scene);
        }
        int bloodRadius = switch (System.getenv().getOrDefault("BLOODYMOD_TERRAIN_RADIUS", "2")) {
            case "3" -> 3;
            case "4" -> 4;
            default -> 2;
        };
        int width = bloodRadius * 2 + 1;
        int expectedSections = width * width * 5;
        int[] distances = bloodRadius > 2 ? new int[] {16, 8} : DISTANCES;
        var builder = context.worldBuilder().setUseConsistentSettings(true).adjustSettings(settings -> {
            settings.setName("BloodyMod " + scene + " sweep");
            settings.setSeed("2604");
            settings.setGenerateStructures(false);
            settings.updateDimensions((registries, dimensions) -> {
                var biomes = registries.lookupOrThrow(Registries.BIOME);
                var flat = FlatLevelGeneratorSettings.getDefault(biomes,
                    registries.lookupOrThrow(Registries.STRUCTURE_SET),
                    registries.lookupOrThrow(Registries.PLACED_FEATURE));
                var base = flat.withBiomeAndLayers(List.of(new FlatLayerInfo(1, Blocks.BEDROCK)),
                    Optional.empty(), biomes.getOrThrow(Biomes.PLAINS));
                return dimensions.replaceOverworldGenerator(registries, new FlatLevelSource(base));
            });
        });
        int originalDistance = context.computeOnClient(client -> client.options.renderDistance().get());
        context.runOnClient(client -> client.options.renderDistance().set(DISTANCES[0]));
        try (var world = builder.create()) {
            var profile = context.computeOnClient(client -> SurfaceLifecycleTest.terrainSurface(client).frameProfile());
            if (profile == null) {
                throw new IllegalStateException("The scene sweep requires BLOODYMOD_FRAME_PROFILE");
            }
            var server = world.getServer();
            server.runCommand("gamemode spectator @p");
            server.runCommand("tp @p 0.5 84 0.5 0 35");
            server.runCommand("gamerule minecraft:advance_time false");
            server.runCommand("gamerule minecraft:advance_weather false");
            server.runCommand("time set noon");
            server.runCommand("weather clear");
            world.getConnection().waitForChunksRender(false, 800);
            server.runCommand("fill -64 63 -64 79 63 79 minecraft:stone");
            if ("woodland".equals(scene)) {
                plantTrees(server::runCommand);
            } else if ("cavern".equals(scene)) {
                buildCavern(server::runCommand);
            }
            int previousChunks = Integer.MAX_VALUE;
            for (int distance : distances) {
                context.runOnClient(client -> {
                    client.options.renderDistance().set(distance);
                    client.options.broadcastOptions();
                });
                context.waitFor(client -> client.options.getEffectiveRenderDistance() == distance
                    && nearbyChunksLoaded(client, distance), 1800);
                world.getConnection().waitForChunksRender(false, 800);
                context.waitFor(client -> SurfaceLifecycleTest.terrainSurface(client).terrainReadyRevision() > 0
                    && profile.residentSections() == expectedSections, 800);
                context.runOnClient(client -> profile.phase("warmup"));
                context.waitFor(client -> profile.frames >= WARMUP_FRAMES, 800);
                context.runOnClient(client -> profile.phase(scene + "-r" + distance + "-stationary"));
                context.waitFor(client -> profile.frames >= STATIONARY_FRAMES, 800);

                context.runOnClient(client -> profile.phase(scene + "-r" + distance + "-moving"));
                context.waitFor(client -> profile.frames >= 1);
                for (int step = 0; step < CROSSINGS; step++) {
                    double destination = step % 2 == 0 ? 16.5 : 0.5;
                    long before = context.computeOnClient(client ->
                        SurfaceLifecycleTest.terrainSurface(client).terrainReadyRevision());
                    server.runCommand("tp @p " + destination + " 84 0.5 0 35");
                    context.waitFor(client -> client.player != null && client.player.getX() == destination
                        && SurfaceLifecycleTest.terrainSurface(client).terrainReadyRevision() > before, 800);
                }
                context.runOnClient(client -> profile.phase("unlabeled"));
                int chunks = context.computeOnClient(client -> client.level.getChunkSource().getLoadedChunksCount());
                if (chunks >= previousChunks) {
                    throw new IllegalStateException("Loaded chunk count did not decrease at render distance " + distance);
                }
                previousChunks = chunks;
                LOGGER.info("Scene {} completed at effective render distance {} with {} crossings and {} loaded chunks, "
                    + "Blood radius {} and {} resident sections", scene, distance, CROSSINGS, chunks, bloodRadius, expectedSections);
            }
        } finally {
            context.runOnClient(client -> client.options.renderDistance().set(originalDistance));
        }
        context.waitFor(client -> SurfaceLifecycleTest.terrainSurface(client).frameProfile().geometryReleased());
        LOGGER.info("Scene {} released all section geometry", scene);
    }

    private static boolean nearbyChunksLoaded(Minecraft client, int distance) {
        var center = client.player.chunkPosition();
        var view = ChunkTrackingView.of(center, distance);
        for (int z = center.z() - distance; z <= center.z() + distance; z++) {
            for (int x = center.x() - distance; x <= center.x() + distance; x++) {
                if (view.isInViewDistance(x, z) && client.level.getChunk(x, z, ChunkStatus.FULL, false) == null) {
                    return false;
                }
            }
        }
        return true;
    }

    private static void plantTrees(Consumer<String> command) {
        for (int x = -24; x <= 32; x += 8) {
            for (int z = 4; z <= 36; z += 8) {
                int height = 68 + Math.floorMod(x + z, 3) * 2;
                command.accept("fill %d 64 %d %d %d %d minecraft:oak_log".formatted(x, z, x, height, z));
                command.accept("fill %d %d %d %d %d %d minecraft:oak_leaves[persistent=true] replace air"
                    .formatted(x - 2, height - 1, z - 2, x + 2, height + 1, z + 2));
            }
        }
    }

    private static void buildCavern(Consumer<String> command) {
        command.accept("fill -24 91 -8 40 92 40 minecraft:deepslate");
        command.accept("fill -24 64 -8 -23 90 40 minecraft:deepslate");
        command.accept("fill 39 64 -8 40 90 40 minecraft:deepslate");
        command.accept("fill -22 64 39 38 90 40 minecraft:deepslate");
        for (int x = -20; x <= 32; x += 8) {
            for (int z = 6; z <= 34; z += 7) {
                int height = 68 + Math.floorMod(x + z, 5);
                command.accept("fill %d 64 %d %d %d %d minecraft:deepslate".formatted(x, z, x + 2, height, z + 2));
                command.accept("setblock %d %d %d minecraft:torch".formatted(x, height + 1, z));
            }
        }
    }
}
