package dev.bloodymod.client;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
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
    private static final long ASYNC_STAGE_BUDGET_NS = 1_500_000;
    private static final long ASYNC_UPLOAD_BUDGET_BYTES = 2 * 1024 * 1024;
    private static final int MESH_SLOTS = 2;
    private static final long ALLOCATION_RETRY_NS = 250_000_000;

    private record Section(int x, int y, int z) {
        int distance(Section center) {
            return Math.abs(x - center.x) + Math.abs(y - center.y) + Math.abs(z - center.z);
        }
    }

    private record SnapshotSlot(MemorySegment cells, MemorySegment quads) {}

    private record MeshJob(Section section, long epoch, SnapshotSlot slot,
                           CompletableFuture<BloodSurface.BuiltMesh> work) {}

    private final BloodSurface surface;
    private final int radius;
    private final int below;
    private final int above;
    private final Arena arena;
    private final SnapshotSlot synchronousSlot;
    private final ExecutorService worker;
    private final ArrayDeque<SnapshotSlot> freeSlots = new ArrayDeque<>(MESH_SLOTS);
    private final ArrayList<MeshJob> meshing = new ArrayList<>(MESH_SLOTS);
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
    private long epoch;
    private int lastRetained;
    private boolean allocationDeferred;
    private long retryAllocationAt;

    BloodTerrain(BloodSurface surface, boolean asyncMeshing, int capacity, int radius, int below, int above) {
        long width = 2L * radius + 1;
        long height = (long) below + above + 1;
        if (capacity <= 0 || radius < 0 || below < 0 || above < 0
            || width > capacity || height > capacity || width * width > capacity / height) {
            throw new IllegalStateException("Blood terrain region exceeds native capacity");
        }
        LOGGER.info("Blood terrain region uses up to {} of {} native section slots", width * width * height, capacity);
        this.surface = surface;
        this.radius = radius;
        this.below = below;
        this.above = above;
        arena = asyncMeshing ? Arena.ofShared() : Arena.ofConfined();
        try {
            matrices = arena.allocate(32L * Float.BYTES, 4);
            synchronousSlot = asyncMeshing ? null : allocateSnapshot();
            if (asyncMeshing) {
                for (int i = 0; i < MESH_SLOTS; i++) {
                    freeSlots.addLast(allocateSnapshot());
                }
            }
            worker = asyncMeshing ? Executors.newSingleThreadExecutor(
                Thread.ofPlatform().name("Blood terrain meshing").daemon().factory()) : null;
        } catch (RuntimeException | Error failure) {
            arena.close();
            throw failure;
        }
    }

    private SnapshotSlot allocateSnapshot() {
        return new SnapshotSlot(
            arena.allocate((long) TerrainSectionSnapshot.CELL_COUNT * TerrainSectionSnapshot.CELL_SIZE, 4),
            arena.allocate((long) TerrainSectionSnapshot.MAX_QUADS * TerrainSectionSnapshot.QUAD_SIZE, 4));
    }

    void update(Minecraft client) {
        var camera = client.gameRenderer.gameRenderState().levelRenderState.cameraRenderState;
        if (client.level == null || camera == null || !camera.initialized) {
            if (level != null) {
                clear();
                level = null;
            }
            if (worker != null) {
                publishCompletedMeshes();
            }
            return;
        }
        var currentModels = client.getModelManager().getBlockStateModelSet();
        if (models != currentModels) {
            TerrainAtlasSnapshot.upload(client, surface);
            models = currentModels;
            clear();
        }
        var position = camera.pos;
        var next = new Section((int) Math.floor(position.x / 16),
            (int) Math.floor(position.y / 16), (int) Math.floor(position.z / 16));
        if (level != client.level) {
            clear();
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
        if (ready && dirty.isEmpty() && meshing.isEmpty()) {
            return;
        }
        if (worker != null) {
            publishCompletedMeshes();
        }
        var profile = surface.frameProfile();
        long rebuildStart = System.nanoTime();
        if (waitingForMemory(rebuildStart) && !dirty.isEmpty()) {
            return;
        }
        captureSections(client, profile, rebuildStart);
        if (dirty.isEmpty() && meshing.isEmpty() && !ready) {
            allocationDeferred = false;
            ready = true;
            revision++;
            LOGGER.info("Blood terrain section upload complete around {}, {}, {}", center.x, center.y, center.z);
        }
    }

    private void captureSections(Minecraft client, BloodFrameProfile profile, long start) {
        int attempted = 0;
        long budget = worker == null ? REBUILD_BUDGET_NS : ASYNC_STAGE_BUDGET_NS;
        var pending = dirty.iterator();
        while (pending.hasNext() && attempted < SECTIONS_PER_FRAME && (worker == null || !freeSlots.isEmpty())) {
            if (attempted > 0 && System.nanoTime() - start >= budget) {
                if (profile != null) {
                    profile.rebuildBudgetDeferred = true;
                }
                break;
            }
            Section section = pending.next();
            pending.remove();
            attempted++;
            if (hasPendingMesh(section)) {
                postponed.add(section);
                continue;
            }
            var slot = worker == null ? synchronousSlot : freeSlots.getFirst();
            int x = section.x * 16;
            int y = section.y * 16;
            int z = section.z * 16;
            long captureStart = profile == null ? 0 : System.nanoTime();
            long count = snapshot.extract(client, x, y, z, slot.cells(), slot.quads());
            if (profile != null) {
                profile.extractNs += System.nanoTime() - captureStart;
            }
            if (count < 0) {
                postponed.add(section);
                continue;
            }
            if (worker != null) {
                var task = CompletableFuture.supplyAsync(
                    () -> surface.buildTerrainMesh(x, y, z, slot.cells(), slot.quads(), count), worker);
                freeSlots.removeFirst();
                meshing.add(new MeshJob(section, epoch, slot, task));
            } else if (!surface.uploadTerrainSection(x, y, z, slot.cells(), slot.quads(), count)) {
                postponed.add(section);
                deferAllocation();
                break;
            }
        }
        dirty.addAll(postponed);
        postponed.clear();
    }

    private void publishCompletedMeshes() {
        int uploaded = 0;
        long uploadedBytes = 0;
        long start = System.nanoTime();
        var profile = surface.frameProfile();
        var jobs = meshing.iterator();
        while (jobs.hasNext()) {
            var job = jobs.next();
            if (!job.work().isDone()) {
                continue;
            }
            var section = job.section();
            boolean stale = job.epoch() != epoch || center == null || !inRegion(level, section, center)
                || dirty.contains(section);
            if (!stale && (waitingForMemory(System.nanoTime())
                || (uploaded > 0 && System.nanoTime() - start >= ASYNC_STAGE_BUDGET_NS))) {
                continue;
            }
            var mesh = job.work().join();
            if (!stale && uploaded > 0 && mesh.bytes() > ASYNC_UPLOAD_BUDGET_BYTES - uploadedBytes) {
                continue;
            }
            jobs.remove();
            freeSlots.addLast(job.slot());
            if (profile != null) {
                profile.workerMeshNs += mesh.elapsedNs();
            }
            if (stale) {
                surface.discardTerrainMesh(mesh.token());
                if (profile != null) {
                    profile.staleMeshes++;
                }
            } else if (!TerrainSectionSnapshot.hasHalo(level, section.x, section.z)) {
                surface.discardTerrainMesh(mesh.token());
                dirty.add(section);
            } else {
                uploaded++;
                uploadedBytes += mesh.bytes();
                if (!surface.uploadTerrainMesh(section.x * 16, section.y * 16, section.z * 16, mesh.token())) {
                    dirty.add(section);
                    deferAllocation();
                }
            }
        }
    }

    private boolean waitingForMemory(long now) {
        return allocationDeferred && now - retryAllocationAt < 0;
    }

    private void deferAllocation() {
        retryAllocationAt = System.nanoTime() + ALLOCATION_RETRY_NS;
        if (!allocationDeferred) {
            LOGGER.warn("Blood terrain uploads deferred until Vulkan device memory is available");
            allocationDeferred = true;
        }
    }

    private boolean hasPendingMesh(Section section) {
        for (var job : meshing) {
            if (job.epoch() == epoch && job.section().equals(section)) {
                return true;
            }
        }
        return false;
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
        var section = new Section(x, y, z);
        return dirty.contains(section) || hasPendingMesh(section);
    }

    int pendingSections() {
        int pending = dirty.size();
        for (var job : meshing) {
            if (job.epoch() == epoch && !dirty.contains(job.section())) {
                pending++;
            }
        }
        return pending;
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

    private void clear() {
        if (center != null) {
            surface.clearTerrain();
        }
        center = null;
        ready = false;
        allocationDeferred = false;
        lastRetained = 0;
        epoch++;
        dirty.clear();
    }

    @Override
    public void close() {
        try {
            if (worker != null) {
                // Let queued jobs finish even if the closing thread is interrupted.
                worker.shutdown();
                for (var job : meshing) {
                    if (!job.work().isCompletedExceptionally()) {
                        try {
                            surface.discardTerrainMesh(job.work().join().token());
                        } catch (RuntimeException failure) {
                            LOGGER.error("Blood could not release a pending terrain mesh", failure);
                        }
                    }
                }
            }
        } finally {
            arena.close();
        }
    }
}
