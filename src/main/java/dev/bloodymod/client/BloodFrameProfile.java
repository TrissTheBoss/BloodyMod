package dev.bloodymod.client;

import java.io.BufferedWriter;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import static java.lang.foreign.ValueLayout.JAVA_LONG;

final class BloodFrameProfile implements AutoCloseable {
    private static final int NATIVE_FIELDS = 9;
    private static final int RESOURCE_FIELDS = 8;
    private static final int BUFFER_FIELDS = 4;
    private final Arena arena = Arena.ofConfined();
    final MemorySegment nativeSample = arena.allocate(NATIVE_FIELDS * 8L, 8);
    final MemorySegment resources = arena.allocate(RESOURCE_FIELDS * 8L, 8);
    final MemorySegment buffers = arena.allocate(BUFFER_FIELDS * 8L, 8);
    final MemorySegment drawSample = arena.allocate(7 * 8L, 8);
    private final BufferedWriter writer;
    private long previous;
    private String phase = "unlabeled";
    private long phaseSince;
    long frames;
    long extractNs;
    long sectionCallNs;
    long workerMeshNs;
    int staleMeshes;
    int rebuilt;
    boolean rebuildBudgetDeferred;

    BloodFrameProfile(Path output) throws IOException {
        try {
            writer = Files.newBufferedWriter(output, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            try {
                writer.write("phase,interval_ns,extract_ns,section_call_ns,rebuilt,mesh_ns,upload_ns,"
                    + "acquire_ns,setup_ns,record_ns,submit_ns,idle_ns,present_ns,slot_wait_ns,"
                    + "resident_sections,retired_sections,resident_geometry_bytes,retired_geometry_bytes,"
                    + "memory_allocations,memory_bytes,retained_sections,evicted_sections,"
                    + "terrain_gpu_ns,gpu_draw_calls,gpu_draw_entries,gpu_indices,native_present_ns,"
                    + "pending_sections,rebuild_budget_deferred,cached_buffers,cached_buffer_bytes,"
                    + "created_buffers,reused_buffers,worker_mesh_ns,stale_meshes\n");
            } catch (IOException failure) {
                writer.close();
                throw failure;
            }
        } catch (IOException | RuntimeException failure) {
            arena.close();
            throw failure;
        }
    }

    void phase(String value) {
        phase = value;
        phaseSince = System.nanoTime();
        previous = 0;
        frames = 0;
    }

    boolean measuresGpu() {
        return !"unlabeled".equals(phase);
    }

    boolean geometryReleased() {
        return resources.getAtIndex(JAVA_LONG, 0) == 0 && resources.getAtIndex(JAVA_LONG, 1) == 0
            && buffers.getAtIndex(JAVA_LONG, 0) == 0;
    }

    long residentSections() {
        return resources.getAtIndex(JAVA_LONG, 0);
    }

    void record(boolean presented, long now, long nativePresentNs, int pendingSections) throws IOException {
        if (presented && previous != 0) {
            var line = new StringBuilder(160).append(phase).append(',').append(now - previous)
                .append(',').append(extractNs).append(',').append(sectionCallNs).append(',').append(rebuilt);
            for (int field = 0; field < NATIVE_FIELDS; field++) {
                line.append(',').append(nativeSample.getAtIndex(JAVA_LONG, field));
            }
            for (int field = 0; field < RESOURCE_FIELDS; field++) {
                line.append(',').append(resources.getAtIndex(JAVA_LONG, field));
            }
            long elapsedGpu = drawSample.getAtIndex(JAVA_LONG, 2);
            if (measuresGpu() && elapsedGpu > 0 && drawSample.getAtIndex(JAVA_LONG, 0) - phaseSince >= 0) {
                line.append(',').append(elapsedGpu)
                    .append(',').append(drawSample.getAtIndex(JAVA_LONG, 3))
                    .append(',').append(drawSample.getAtIndex(JAVA_LONG, 4))
                    .append(',').append(drawSample.getAtIndex(JAVA_LONG, 6));
            } else {
                line.append(",,,,");
            }
            line.append(',').append(nativePresentNs).append(',').append(pendingSections)
                .append(',').append(rebuildBudgetDeferred ? 1 : 0);
            for (int field = 0; field < BUFFER_FIELDS; field++) {
                line.append(',').append(buffers.getAtIndex(JAVA_LONG, field));
            }
            writer.write(line.append(',').append(workerMeshNs).append(',').append(staleMeshes).append('\n').toString());
            frames++;
        }
        previous = presented ? now : 0;
        extractNs = 0;
        sectionCallNs = 0;
        rebuilt = 0;
        workerMeshNs = 0;
        staleMeshes = 0;
        rebuildBudgetDeferred = false;
    }

    @Override
    public void close() throws IOException {
        try {
            writer.close();
        } finally {
            arena.close();
        }
    }
}
