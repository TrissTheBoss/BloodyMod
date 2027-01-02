#include "bloodymod.h"
#include "bloodymod_surface.h"

#include <assert.h>

_Static_assert(offsetof(bloodymod_Frame, size) == 0, "size offset");
_Static_assert(offsetof(bloodymod_Frame, version) == 4, "version offset");
_Static_assert(offsetof(bloodymod_Frame, sequence) == 8, "sequence offset");
_Static_assert(offsetof(bloodymod_Frame, width) == 16, "width offset");
_Static_assert(offsetof(bloodymod_Frame, height) == 20, "height offset");
_Static_assert(offsetof(vulkan_probe_TerrainCell, quad_count) == 4, "terrain quad count offset");
_Static_assert(offsetof(vulkan_probe_TerrainCell, light) == 6, "terrain light offset");
_Static_assert(offsetof(vulkan_probe_TerrainCell, occlusion) == 7, "terrain occlusion offset");
_Static_assert(offsetof(vulkan_probe_TerrainQuad, d) == 60, "terrain fourth corner offset");
_Static_assert(offsetof(vulkan_probe_TerrainQuad, tint) == 80, "terrain tint offset");
_Static_assert(offsetof(vulkan_probe_TerrainQuad, layer) == 84, "terrain layer offset");
_Static_assert(offsetof(vulkan_probe_TerrainQuad, face) == 85, "terrain face offset");
_Static_assert(offsetof(vulkan_probe_TerrainQuad, reserved) == 86, "terrain reserved offset");
_Static_assert(offsetof(vulkan_probe_TerrainTiming, submitted_ns) == 0, "timing submission offset");
_Static_assert(offsetof(vulkan_probe_TerrainTiming, revision) == 8, "timing revision offset");
_Static_assert(offsetof(vulkan_probe_TerrainTiming, elapsed_ns) == 16, "timing elapsed offset");
_Static_assert(offsetof(vulkan_probe_TerrainWorkload, submitted_ns) == 0, "workload submission offset");
_Static_assert(offsetof(vulkan_probe_TerrainWorkload, revision) == 8, "workload revision offset");
_Static_assert(offsetof(vulkan_probe_TerrainWorkload, elapsed_ns) == 16, "workload elapsed offset");
_Static_assert(offsetof(vulkan_probe_TerrainWorkload, draws) == 24, "workload draws offset");
_Static_assert(offsetof(vulkan_probe_TerrainWorkload, vertices) == 32, "workload vertices offset");
_Static_assert(offsetof(vulkan_probe_TerrainDrawSample, submitted_ns) == 0, "draw sample submission offset");
_Static_assert(offsetof(vulkan_probe_TerrainDrawSample, revision) == 8, "draw sample revision offset");
_Static_assert(offsetof(vulkan_probe_TerrainDrawSample, elapsed_ns) == 16, "draw sample elapsed offset");
_Static_assert(offsetof(vulkan_probe_TerrainDrawSample, calls) == 24, "draw sample calls offset");
_Static_assert(offsetof(vulkan_probe_TerrainDrawSample, draws) == 32, "draw sample entries offset");
_Static_assert(offsetof(vulkan_probe_TerrainDrawSample, vertices) == 40, "draw sample vertices offset");
_Static_assert(offsetof(vulkan_probe_TerrainDrawSample, indices) == 48, "draw sample indices offset");
_Static_assert(offsetof(vulkan_probe_FrameResources, resident_geometry_bytes) == 16, "resident allocated bytes offset");
_Static_assert(offsetof(vulkan_probe_FrameResources, memory_allocations) == 32, "live allocations offset");
_Static_assert(offsetof(vulkan_probe_FrameResources, evicted_sections) == 56, "evicted sections offset");
_Static_assert(sizeof(vulkan_probe_TerrainBufferProfile) == 32, "terrain cache profile size");
_Static_assert(offsetof(vulkan_probe_TerrainBufferProfile, reused_buffers) == 24, "reused terrain buffers offset");
_Static_assert(sizeof(vulkan_probe_TerrainMeshOutput) == 16, "terrain mesh output size");
_Static_assert(offsetof(vulkan_probe_TerrainMeshOutput, bytes) == 8, "terrain mesh byte count offset");

static void check(int32_t value, int32_t expected) {
    const int32_t trap = blood_last_trap_code();
    assert(trap == 0);
    assert(value == expected);
}

static void check_surface(int32_t value, int32_t expected) {
    const int32_t trap = bloody_surface_last_trap_code();
    assert(trap == 0);
    assert(value == expected);
}

int main(void) {
    assert(blood_thread_enter() == 0);
    check((int32_t)bloodymod_abi_version(), 1);
    uint64_t handle = 0;
    check(bloodymod_create(2, &handle), 1);
    assert(handle == 0);
    check(bloodymod_create(1, &handle), 0);
    assert(handle != 0);

    bloodymod_Frame frame = {sizeof(frame), 1, 1, 1280, 720};
    check(bloodymod_submit(handle, &frame), 0);
    check(bloodymod_submit(handle, &frame), 1);
    const uint32_t sentinel = bloodymod_probe_trap(0);
    const int32_t trap = blood_last_trap_code();
    assert(sentinel == 0 && trap != 0);
    check((int32_t)bloodymod_probe_trap(2), 0);
    check(bloodymod_destroy(handle), 0);
    check(bloodymod_submit(handle, &frame), 2);
    blood_thread_leave();

    assert(bloody_surface_thread_enter() == 0);
    uint64_t surface = UINT64_MAX;
    check_surface(bloodymod_surface_create(0, 0, NULL, 0, &surface), 3);
    assert(surface == 0);
    check_surface(bloodymod_surface_resize(0, 0, 480), 1);
    check_surface(bloodymod_surface_present(0), 3);
    check_surface(bloodymod_surface_destroy(0), 3);

    static vulkan_probe_TerrainCell cells[5832];
    vulkan_probe_TerrainQuad quad = {0};
    vulkan_probe_TerrainMeshCounts counts = {0};
    cells[343].quad_count = 1;
    quad.layer = 1;
    quad.face = 6;
    check_surface(bloodymod_terrain_probe(cells, 5832, &quad, 1, &counts), 0);
    assert(counts.opaque_vertices == 0 && counts.cutout_vertices == 6);
    check_surface(bloodymod_terrain_probe(cells, 5831, &quad, 1, &counts), 3);
    assert(counts.opaque_vertices == 0 && counts.cutout_vertices == 0);
    vulkan_probe_TerrainMeshOutput mesh = {1, 2};
    check_surface(bloodymod_terrain_mesh_build(cells, 5831, &quad, 1, &mesh), 3);
    assert(mesh.token == 0 && mesh.bytes == 0);
    check_surface(bloodymod_terrain_mesh_build(cells, 5832, &quad, 1, &mesh), 0);
    assert(mesh.token != 0 && mesh.bytes == 4 * (sizeof(vulkan_probe_TerrainCorner) + 2 * sizeof(uint32_t)));
    check_surface(bloodymod_terrain_mesh_upload(0, 0, 0, 0, mesh.token), 3);
    check_surface(bloodymod_terrain_mesh_discard(mesh.token), 3);
    check_surface(bloodymod_terrain_mesh_build(cells, 5832, &quad, 1, &mesh), 0);
    check_surface(bloodymod_terrain_mesh_discard(mesh.token), 0);
    const uint8_t pixel[4] = {255, 255, 255, 255};
    const float matrices[32] = {0};
    check_surface(bloodymod_terrain_atlas_upload(0, 1, 1, pixel, 3), 3);
    check_surface(bloodymod_terrain_atlas_upload(0, 1, 1, pixel, 4), 3);
    check_surface(bloodymod_terrain_section_upload(0, 1, 0, 0, cells, 5832, &quad, 1), 3);
    check_surface(bloodymod_terrain_section_upload(0, 0, 0, 0, cells, 5832, &quad, 1), 3);
    check_surface(bloodymod_terrain_camera(0, 0, 0, 0, matrices, 31), 3);
    check_surface(bloodymod_terrain_camera(0, 0, 0, 0, matrices, 32), 3);
    check_surface(bloodymod_terrain_clear(0), 3);
    uint32_t retained = UINT32_MAX;
    check_surface(bloodymod_terrain_retain(0, 0, 0, 0, &retained), 3);
    assert(retained == 0);
    vulkan_probe_TerrainLimits limits = {0};
    limits.capacity = UINT32_MAX;
    check_surface(bloodymod_terrain_limits(0, &limits), 3);
    assert(limits.capacity == 0 && limits.radius == 0 && limits.below == 0 && limits.above == 0);
    uint64_t generation = UINT64_MAX;
    check_surface(bloodymod_terrain_section_generation(0, 0, 0, 0, &generation), 3);
    assert(generation == 0);
    vulkan_probe_FrameProfile profile = {0};
    profile.slot_wait_ns = UINT64_MAX;
    check_surface(bloodymod_frame_profile(0, &profile), 3);
    assert(profile.slot_wait_ns == 0);
    vulkan_probe_FrameResources resources = {1, 2, 3, 4, 5, 6, 7, 8};
    check_surface(bloodymod_frame_resources(0, &resources), 3);
    assert(resources.resident_sections == 0 && resources.retired_sections == 0
        && resources.resident_geometry_bytes == 0 && resources.retired_geometry_bytes == 0
        && resources.memory_allocations == 0 && resources.memory_bytes == 0
        && resources.retained_sections == 0 && resources.evicted_sections == 0);
    vulkan_probe_TerrainBufferProfile buffers = {1, 2, 3, 4};
    check_surface(bloodymod_terrain_buffer_profile(0, &buffers), 3);
    assert(buffers.cached_buffers == 0 && buffers.cached_bytes == 0
        && buffers.created_buffers == 0 && buffers.reused_buffers == 0);
    vulkan_probe_TerrainTiming timing = {1, 2, 3};
    check_surface(bloodymod_terrain_timing_tagged(0, 100, 1, &timing), 3);
    assert(timing.submitted_ns == 0 && timing.revision == 0 && timing.elapsed_ns == 0);
    vulkan_probe_TerrainWorkload workload = {1, 2, 3, 4, 5};
    check_surface(bloodymod_terrain_workload(0, 100, 1, &workload), 3);
    assert(workload.submitted_ns == 0 && workload.revision == 0 && workload.elapsed_ns == 0
        && workload.draws == 0 && workload.vertices == 0);
    vulkan_probe_TerrainDrawSample sample = {1, 2, 3, 4, 5, 6, 7};
    check_surface(bloodymod_terrain_draw_sample(0, 100, 1, &sample), 3);
    assert(sample.submitted_ns == 0 && sample.revision == 0 && sample.elapsed_ns == 0
        && sample.calls == 0 && sample.draws == 0 && sample.vertices == 0 && sample.indices == 0);
    bloody_surface_thread_leave();
    return 0;
}
