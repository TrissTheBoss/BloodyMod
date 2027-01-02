package dev.bloodymod.client;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static java.lang.foreign.ValueLayout.JAVA_FLOAT;

final class BloodTerrain implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger("BloodyMod");
    private static final int SECTIONS_PER_FRAME = 2;
    private static final long REBUILD_BUDGET_NS = 3_000_000;
    private static final long ALLOCATION_RETRY_NS = 250_000_000;

    private record Section(int x, int y, int z) {
        int distance(Section center) {
            return Math.abs(x - center.x) + Math.abs(y - center.y) + Math.abs(z - center.z);
        }
    }

    private final int radius;
    private final int below;
    private final int above;
    private final Arena arena;
    private final MemorySegment cells;
    private final MemorySegment quads;
    private final MemorySegment matrices;
    private final TerrainSectionSnapshot snapshot = new TerrainSectionSnapshot();
    private final float[] matrixData = new float[32];
    private final LinkedHashSet<Section> dirty = new LinkedHashSet<>();
    private final ArrayList<Section> postponed = new ArrayList<>(SECTIONS_PER_FRAME);
    private ClientLevel level;
    private BlockStateModelSet models;
    private Section center;
    private boolean ready;
    private long revision;
    private int lastRetained;
    private boolean allocationDeferred;
    private long retryAllocationAt;

    BloodTerrain(int capacity, int radius, int below, int above) {
        long width = 2L * radius + 1;
        long height = (long) below + above + 1;
        if (capacity <= 0 || radius < 0 || below < 0 || above < 0
            || width > capacity || height > capacity || width * width > capacity / height) {
            throw new IllegalStateException("Blood terrain region exceeds native capacity");
        }
        LOGGER.info("Blood terrain region uses up to {} of {} native section slots", width * width * height, capacity);
        this.radius = radius;
        this.below = below;
        this.above = above;
        arena = Arena.ofConfined();
        try {
            cells = arena.allocate((long) TerrainSectionSnapshot.CELL_COUNT * TerrainSectionSnapshot.CELL_SIZE, 4);
            quads = arena.allocate((long) TerrainSectionSnapshot.MAX_QUADS * TerrainSectionSnapshot.QUAD_SIZE, 4);
            matrices = arena.allocate(32L * Float.BYTES, 4);
        } catch (RuntimeException | Error failure) {
            arena.close();
            throw failure;
        }
    }

    void update(Minecraft client, BloodSurface surface) {
        var camera = client.gameRenderer.gameRenderState().levelRenderState.cameraRenderState;
        if (client.level == null || camera == null || !camera.initialized) {
            if (level != null) {
                clear(surface);
                level = null;
            }
            return;
        }
        var currentModels = client.getModelManager().getBlockStateModelSet();
        if (models != currentModels) {
            TerrainAtlasSnapshot.upload(client, surface);
            models = currentModels;
            clear(surface);
        }
        var position = camera.pos;
        var next = new Section((int) Math.floor(position.x / 16),
            (int) Math.floor(position.y / 16), (int) Math.floor(position.z / 16));
        if (level != client.level) {
            clear(surface);
            level = client.level;
        }
        if (!next.equals(center)) {
            var previous = center;
            center = next;
            if (previous != null) {
                lastRetained = surface.retainTerrain(next.x * 16, next.y * 16, next.z * 16);
                dirty.removeIf(section -> !inRegion(level, section, next));
            }
            enqueue(level, next, previous);
            ready = false;
        }
        uploadCamera(surface, camera);
        if (ready && dirty.isEmpty()) {
            return;
        }
        var profile = surface.frameProfile();
        long rebuildStart = System.nanoTime();
        if (allocationDeferred && !dirty.isEmpty() && rebuildStart - retryAllocationAt < 0) {
            return;
        }
        int attempted = 0;
        var pending = dirty.iterator();
        while (pending.hasNext() && attempted < SECTIONS_PER_FRAME) {
            // Always try one section. Capture and native mesh upload run to completion together.
            if (attempted > 0 && System.nanoTime() - rebuildStart >= REBUILD_BUDGET_NS) {
                if (profile != null) {
                    profile.rebuildBudgetDeferred = true;
                }
                break;
            }
            Section section = pending.next();
            pending.remove();
            attempted++;
            int x = section.x * 16;
            int y = section.y * 16;
            int z = section.z * 16;
            long start = profile == null ? 0 : System.nanoTime();
            long count = snapshot.extract(client, x, y, z, cells, quads);
            if (profile != null) {
                profile.extractNs += System.nanoTime() - start;
            }
            if (count < 0) {
                postponed.add(section);
                continue;
            }
            if (!surface.uploadTerrainSection(x, y, z, cells, quads, count)) {
                postponed.add(section);
                retryAllocationAt = System.nanoTime() + ALLOCATION_RETRY_NS;
                if (!allocationDeferred) {
                    LOGGER.warn("Blood terrain uploads deferred until Vulkan device memory is available");
                    allocationDeferred = true;
                }
                break;
            }
        }
        dirty.addAll(postponed);
        postponed.clear();
        if (dirty.isEmpty() && !ready) {
            allocationDeferred = false;
            ready = true;
            revision++;
            LOGGER.info("Blood terrain section upload complete around {}, {}, {}", center.x, center.y, center.z);
        }
    }

    void markDirty(int x, int y, int z) {
        if (center == null) {
            return;
        }
        // A dirty section can change an adjacent section's halo.
        for (int dy = -1; dy <= 1; dy++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) <= 1) {
                        var section = new Section(x + dx, y + dy, z + dz);
                        if (inRegion(level, section, center)) {
                            if (dirty.add(section)) {
                                ready = false;
                            }
                        }
                    }
                }
            }
        }
    }

    long readyRevision() {
        return ready ? revision : 0;
    }

    int lastRetained() {
        return lastRetained;
    }

    boolean isSectionPending(int x, int y, int z) {
        return dirty.contains(new Section(x, y, z));
    }

    int pendingSections() {
        return dirty.size();
    }

    private void enqueue(ClientLevel world, Section current, Section previous) {
        var sections = new ArrayList<Section>();
        for (int y = current.y - below; y <= current.y + above; y++) {
            for (int z = current.z - radius; z <= current.z + radius; z++) {
                for (int x = current.x - radius; x <= current.x + radius; x++) {
                    var section = new Section(x, y, z);
                    if (inRegion(world, section, current) && (previous == null || !inRegion(world, section, previous))) {
                        sections.add(section);
                    }
                }
            }
        }
        sections.sort(Comparator.comparingInt(section -> section.distance(current)));
        dirty.addAll(sections);
    }

    private boolean inRegion(ClientLevel world, Section section, Section center) {
        return Math.abs(section.x - center.x) <= radius && Math.abs(section.z - center.z) <= radius
            && section.y >= center.y - below && section.y <= center.y + above
            && !world.isOutsideBuildHeight(section.y * 16);
    }

    private void uploadCamera(BloodSurface surface, CameraRenderState camera) {
        camera.projectionMatrix.get(matrixData, 0);
        camera.viewRotationMatrix.get(matrixData, 16);
        MemorySegment.copy(matrixData, 0, matrices, JAVA_FLOAT, 0, matrixData.length);
        surface.uploadTerrainCamera(camera.pos.x, camera.pos.y, camera.pos.z, matrices);
    }

    private void clear(BloodSurface surface) {
        if (center != null) {
            surface.clearTerrain();
        }
        center = null;
        ready = false;
        allocationDeferred = false;
        lastRetained = 0;
        dirty.clear();
    }

    @Override
    public void close() {
        arena.close();
    }
}
