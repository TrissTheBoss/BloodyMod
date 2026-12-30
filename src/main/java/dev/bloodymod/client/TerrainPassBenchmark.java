package dev.bloodymod.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.GpuQueryPool;
import com.mojang.renderpearl.api.commands.RenderPass;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class TerrainPassBenchmark {
    private static final Logger LOGGER = LoggerFactory.getLogger("BloodyModBenchmark");
    private static final String MODE = System.getenv("BLOODYMOD_TERRAIN_TIMING");
    private static final boolean FIXED_FIXTURE = Boolean.getBoolean("bloodymod.terrainPassFixture");
    private static final long WARMUP_NS = 10_000_000_000L;
    private static final long SAMPLE_NS = 15_000_000_000L;
    private static final long FIXTURE_SETTLE_NS = 1_000_000_000L;
    private static final int TRIALS = 3;
    private static final int MIN_SAMPLES = 120;
    private static final int QUERY_PAIRS = 16;
    private static final long[] vanillaSubmitted = new long[QUERY_PAIRS];
    private static final ArrayList<Long> samples = new ArrayList<>();
    private static GpuQueryPool vanillaQueries;
    private static int oldest;
    private static int pending;
    private static int recording = -1;
    private static long started;
    private static int trial;
    private static boolean invalidated;
    private static boolean fixtureReady;
    private static Fixture fixture;
    private static long fixtureSince;

    private record Fixture(ClientLevel level, BlockStateModelSet models, Vec3 position,
            Matrix4f rotation, Matrix4f projection, List<?> settings) {}

    private TerrainPassBenchmark() {}

    static boolean bloodEnabled() {
        return "blood".equals(MODE) && active();
    }

    private static boolean active() {
        return trial < TRIALS && !invalidated;
    }

    static void invalidate(String reason) {
        if (active()) {
            invalidated = true;
            samples.clear();
            LOGGER.warn("{} terrain GPU run invalidated because {}", MODE, reason);
        }
    }

    public static void beginVanilla(RenderPass pass) {
        if (!"vanilla".equals(MODE) || !active() || !cameraReady()) {
            return;
        }
        var device = RenderSystem.getDevice();
        if (vanillaQueries == null) {
            vanillaQueries = device.createTimestampQueryPool(QUERY_PAIRS * 2);
        }
        while (pending != 0) {
            var pair = vanillaQueries.getValues(oldest * 2, 2);
            if (pair[0].isEmpty() || pair[1].isEmpty()) {
                break;
            }
            long ticks = pair[1].getAsLong() - pair[0].getAsLong();
            sample(Math.round(ticks * (double) device.getDeviceInfo().timestampPeriod()), vanillaSubmitted[oldest]);
            oldest = (oldest + 1) % QUERY_PAIRS;
            pending--;
        }
        if (pending < QUERY_PAIRS && active()) {
            recording = (oldest + pending) % QUERY_PAIRS;
            vanillaSubmitted[recording] = System.nanoTime();
            pass.writeTimestamp(vanillaQueries, recording * 2);
        }
    }

    public static void endVanilla(RenderPass pass) {
        if (recording >= 0) {
            pass.writeTimestamp(vanillaQueries, recording * 2 + 1);
            pending++;
            recording = -1;
        }
    }

    public static void close() {
        if (vanillaQueries != null) {
            vanillaQueries.close();
            vanillaQueries = null;
        }
    }

    static void sample(long elapsedNs, long submittedNs) {
        if (trial == TRIALS || invalidated) {
            return;
        }
        if (elapsedNs <= 0) {
            return;
        }
        if (started == 0) {
            started = submittedNs;
            LOGGER.info("{} terrain GPU timing started", MODE);
        }
        long elapsed = submittedNs - started;
        if (elapsed >= WARMUP_NS && elapsed < WARMUP_NS + SAMPLE_NS) {
            samples.add(elapsedNs);
        }
        if (elapsed >= WARMUP_NS + SAMPLE_NS) {
            if (samples.size() < MIN_SAMPLES) {
                invalidate("the sample window produced " + samples.size() + " valid queries, below " + MIN_SAMPLES);
                return;
            }
            samples.sort(Comparator.naturalOrder());
            LOGGER.info("{} terrain GPU trial {} samples={} median_ns={} p95_ns={} p99_ns={}", MODE, ++trial,
                samples.size(), percentile(0.50), percentile(0.95), percentile(0.99));
            samples.clear();
            started = submittedNs;
        }
    }

    static boolean cameraReady() {
        return !FIXED_FIXTURE || fixtureReady;
    }

    public static void observeFrame(Minecraft client) {
        if (!FIXED_FIXTURE || !active() || !("blood".equals(MODE) || "vanilla".equals(MODE))) {
            return;
        }
        var camera = client.gameRenderer.gameRenderState().levelRenderState.cameraRenderState;
        if (client.isPaused() || client.level == null || !fixedCamera(client) || camera == null || !camera.initialized) {
            fixtureChanged("the fixture was paused or the fixed spectator camera became unavailable");
            return;
        }
        if ("vanilla".equals(MODE) && !client.levelRenderer.hasRenderedAllSections()) {
            fixtureChanged("vanilla terrain sections became unready");
            return;
        }
        var window = client.getWindow();
        var options = client.options;
        var settings = List.of(window.getWidth(), window.getHeight(), options.getEffectiveRenderDistance(),
            options.getCameraType(), options.fov().get(), options.graphicsPreset().get(), options.cutoutLeaves().get(),
            options.improvedFog().get(), options.ambientOcclusion().get(), options.biomeBlendRadius().get(),
            options.mipmapLevels().get(), options.textureFiltering().get(), options.maxAnisotropyBit().get());
        var models = client.getModelManager().getBlockStateModelSet();
        if (fixture != null) {
            if (fixture.level() != client.level || fixture.models() != models || !fixture.settings().equals(settings)) {
                fixtureChanged("the world, models, framebuffer or graphics settings changed");
            } else if (fixture.position().distanceToSqr(camera.pos) > 1e-8
                || !fixture.rotation().equals(camera.viewRotationMatrix, 1e-5f)
                || !fixture.projection().equals(camera.projectionMatrix, 1e-5f)) {
                fixtureChanged("the rendered camera position, orientation or projection changed");
            }
        }
        if (fixture == null) {
            fixture = new Fixture(client.level, models, camera.pos,
                new Matrix4f(camera.viewRotationMatrix), new Matrix4f(camera.projectionMatrix), settings);
            fixtureSince = System.nanoTime();
        } else if (!fixtureReady && System.nanoTime() - fixtureSince >= FIXTURE_SETTLE_NS) {
            fixtureReady = true;
            LOGGER.info("{} terrain GPU fixture pinned at {} with framebuffer {}x{}", MODE, camera.pos,
                window.getWidth(), window.getHeight());
        }
    }

    private static void fixtureChanged(String reason) {
        if (fixtureReady) {
            invalidate(reason);
        }
        fixtureReady = false;
        fixture = null;
    }

    private static boolean fixedCamera(Minecraft client) {
        var player = client.player;
        return player != null && player.isSpectator() && player.distanceToSqr(0.5, 84.0, 0.5) < 1e-8
            && Math.abs(Mth.wrapDegrees(player.getYRot())) < 0.001f
            && Math.abs(player.getXRot() - 45.0f) < 0.001f;
    }

    private static long percentile(double fraction) {
        return samples.get((int) Math.ceil(samples.size() * fraction) - 1);
    }
}
