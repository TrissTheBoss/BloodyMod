package dev.bloodymod.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.GpuQueryPool;
import com.mojang.renderpearl.api.commands.RenderPass;
import java.util.ArrayList;
import java.util.Comparator;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class TerrainPassBenchmark {
    private static final Logger LOGGER = LoggerFactory.getLogger("BloodyModBenchmark");
    private static final String MODE = System.getenv("BLOODYMOD_TERRAIN_TIMING");
    private static final boolean FIXED_FIXTURE = Boolean.getBoolean("bloodymod.terrainPassFixture");
    private static final long WARMUP_NS = 10_000_000_000L;
    private static final long SAMPLE_NS = 15_000_000_000L;
    private static final int TRIALS = 3;
    private static final int QUERY_PAIRS = 16;
    private static final ArrayList<Long> samples = new ArrayList<>();
    private static GpuQueryPool vanillaQueries;
    private static int oldest;
    private static int pending;
    private static int recording = -1;
    private static long started;
    private static int trial;
    private static boolean invalidated;

    private TerrainPassBenchmark() {}

    static boolean bloodEnabled() {
        return "blood".equals(MODE) && trial < TRIALS && !invalidated;
    }

    static void invalidateBlood(String reason) {
        if (bloodEnabled()) {
            invalidated = true;
            samples.clear();
            LOGGER.warn("Blood terrain GPU run invalidated because {}", reason);
        }
    }

    public static void beginVanilla(RenderPass pass) {
        if (!"vanilla".equals(MODE) || trial == TRIALS || invalidated || !cameraReady()) {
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
            sample(Math.round(ticks * (double) device.getDeviceInfo().timestampPeriod()));
            oldest = (oldest + 1) % QUERY_PAIRS;
            pending--;
        }
        if (pending < QUERY_PAIRS && trial < TRIALS) {
            recording = (oldest + pending) % QUERY_PAIRS;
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

    static void sample(long elapsedNs) {
        if (trial == TRIALS || invalidated) {
            return;
        }
        if (elapsedNs <= 0) {
            return;
        }
        long now = System.nanoTime();
        if (started == 0) {
            started = now;
            LOGGER.info("{} terrain GPU timing started", MODE);
        }
        long elapsed = now - started;
        if (elapsed >= WARMUP_NS) {
            samples.add(elapsedNs);
        }
        if (elapsed >= WARMUP_NS + SAMPLE_NS) {
            samples.sort(Comparator.naturalOrder());
            LOGGER.info("{} terrain GPU trial {} samples={} median_ns={} p95_ns={}", MODE, ++trial,
                samples.size(), percentile(0.50), percentile(0.95));
            samples.clear();
            started = now;
        }
    }

    static boolean cameraReady() {
        if (!FIXED_FIXTURE) {
            return true;
        }
        var client = Minecraft.getInstance();
        if (!client.isPaused() && fixedCamera()) {
            return true;
        }
        if (started != 0) {
            invalidated = true;
            samples.clear();
            var player = client.player;
            if (client.isPaused()) {
                LOGGER.warn("{} terrain GPU run invalidated because the fixture was paused", MODE);
            } else if (player == null) {
                LOGGER.warn("{} terrain GPU run invalidated because the player left the fixture", MODE);
            } else {
                LOGGER.warn("{} terrain GPU run invalidated at ({}, {}, {}) yaw={} pitch={} spectator={}",
                    MODE, player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot(),
                    player.isSpectator());
            }
        }
        return false;
    }

    private static boolean fixedCamera() {
        var player = Minecraft.getInstance().player;
        return player != null && player.isSpectator() && player.distanceToSqr(0.5, 84.0, 0.5) < 1e-8
            && Math.abs(Mth.wrapDegrees(player.getYRot())) < 0.001f
            && Math.abs(player.getXRot() - 45.0f) < 0.001f;
    }

    private static long percentile(double fraction) {
        return samples.get((int) Math.ceil(samples.size() * fraction) - 1);
    }
}
