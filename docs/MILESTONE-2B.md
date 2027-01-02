# Milestone 2B terrain pipeline verification

## Snapshot capture

The host reads block states from the full chunks already resolved during section halo preflight. It reuses the mutable block position, seeded model random source and model-part list during capture. Chunk and model-part references are cleared after capture. Missing halo chunks still postpone the rebuild. Block-state bounds, light and tint sampling follow the existing Minecraft semantics.

The Windows RX 6800 XT comparison ran `gradlew.bat runClientGameTest --offline --no-daemon` with `BLOODYMOD_DENSE_TERRAIN_ROUTE=1`, direct draws, a fresh frame-profile CSV and Vulkan validation disabled. The control timed out on its first Nether transition and completed on retry. The table uses the completed runs and shows the moving phase in milliseconds.

| Capture | Frames | Sections rebuilt | Extraction median / p95 | Frame interval median / p95 |
| --- | ---: | ---: | ---: | ---: |
| Milestone 2A baseline | 531 | 797 | 1.96 / 3.80 | 8.73 / 17.00 |
| Reused halo chunks and capture scratch | 521 | 789 | 1.94 / 3.66 | 8.60 / 17.34 |

Both runs retained 3,100 entries and evicted 775 across 31 crossings. The standalone snapshot probe produced 26,064 opaque and 5,568 cutout vertices in each run. Peak drawn indices differed by less than 0.1% between runs. This pair shows no clear improvement in moving frame time. Snapshot extraction remains a major cost.

`gradlew.bat build runClientGameTest --offline --no-daemon` passed with Vulkan synchronization validation, `BLOODYMOD_TEST_RESIZE=1` and `BLOODYMOD_TEST_STREAMING=1`. The updated capture passed resize, minimize and restore, resource reload, missing-halo recovery while moving, dimension switching, and two world exits that released all section geometry.

## Per-block tint reuse

Capture computes each of the first eight tint indices at most once per block position and reuses the result for that block's quads. It samples other indices directly. The cache resets for every block, so tint sources still receive the current state, world and position. Untinted quads use the original white tint.

The direct-draw control and updated build ran the same dense woodland route on the RX 6800 XT with validation disabled. Both used the same Blood native DLLs and ran `gradlew.bat build runClientGameTest --offline --no-daemon` with `BLOODYMOD_DENSE_TERRAIN_ROUTE=1` and `BLOODYMOD_TEST_STREAMING=1`. Values are milliseconds for the moving phase.

| Capture | Frames | Sections rebuilt | Extraction median / p95 | Frame interval median / p95 |
| --- | ---: | ---: | ---: | ---: |
| Per-quad tint | 478 | 775 | 2.48 / 4.62 | 9.29 / 21.05 |
| Per-block tint reuse | 493 | 789 | 2.14 / 4.01 | 9.21 / 19.63 |

Median extraction fell by about 14% in this pair. Median end-to-end frame interval fell by 0.08 ms. Both runs retained 3,100 entries and evicted 775, and peak moving draw indices differed by less than 1%. The probe produced 26,064 opaque and 5,568 cutout vertices in each run.

A separate batched-draw run passed Vulkan synchronization validation, including four resize, minimize and restore cycles, missing-halo recovery while moving, resource reload, dimension switching, and two world exits that released all section geometry.

## Render-thread rebuild budget

The host always attempts one pending section and checks elapsed wall time before starting a second. Each attempt includes snapshot capture, native meshing and upload. An individual attempt runs to completion. The `rebuild_budget_deferred` CSV field is 1 when the elapsed-time check leaves another section queued for a later frame.

The RX 6800 XT comparison used direct draws, the same native libraries, the dense woodland route and validation disabled. Each moving phase finished 31 crossings and retained 3,100 entries while evicting 775. The 2 ms experiment finished the measured route and recovered the missing halo, then hit the original lifecycle timeout while the Nether still had pending section updates. The dimension test now allows up to 600 ticks and requires the destination world and a newer ready terrain revision before passing.

| Scheduling | Sections rebuilt | Deferrals | Rebuild CPU p95 (ms) | Frame median / p95 / p99 (ms) | Moving capture (s) |
| --- | ---: | ---: | ---: | ---: | ---: |
| Two attempts per frame | 782 | 0 | 7.45 | 8.48 / 18.37 / 23.40 | 4.74 |
| 2 ms budget | 787 | 302 | 4.98 | 8.59 / 16.26 / 20.64 | 5.99 |
| 3 ms budget | 805 | 91 | 5.82 | 8.56 / 15.96 / 23.40 | 5.04 |

Rebuild CPU time sums snapshot extraction and the native section call. The moving capture sums present intervals across the route, including the test's wait for each region to become ready. Peak drawn indices differed by less than 1% across the three runs. The 3 ms default reduced moving-frame p95 by about 13% and lengthened the route by about 6% in this capture. Moving-frame p99 was about 23.4 ms in both the control and the 3 ms run.

`gradlew.bat build runClientGameTest --offline --no-daemon` passed on the 3 ms build in direct mode and in a separate batched run with Vulkan synchronization validation. The batched run passed four resize, minimize and restore cycles, missing-halo recovery, a dimension switch and two world exits that released all section geometry.

## Mapped buffer allocation fallback

Blood tries compatible host-visible, coherent device-local types first for terrain vertices and indices. If an allocation returns `VK_ERROR_OUT_OF_DEVICE_MEMORY`, it tries the remaining compatible types once each, including host-visible, coherent memory. Host buffers that do not request device-local memory try compatible types in Vulkan's reported order. Other Vulkan errors stop the retry. If all attempted types are exhausted, Blood reports a distinct error internally.

Two native tests inject allocation results. They verify preferred ordering, retry through device-memory exhaustion, exclusion of incompatible types, exhaustion reporting, and immediate termination on a device-loss result. The indexed Vulkan probe exercised the rebuilt allocator on hardware. The test did not exhaust the real GPU heaps.

The locked `native/build.ps1` run passed nine native tests, checks, lint with advisory findings and all builds with Blood 0.0.26 (`2be6ca2d`, store vintage `33f2e756`) and the `std-store-0.0.26-99ce75448415` sysroot. The Win64 C ABI smoke test and Khronos 1.4.309 header layout checks passed.

Direct and batched `gradlew.bat build runClientGameTest --offline --no-daemon` runs passed with Khronos Vulkan synchronization validation. Both modes recovered pending terrain after a missing chunk, passed four resize, minimize and restore cycles, and released all section geometry on two world exits.

## Terrain upload recovery

Section upload returns ABI status 4 when its buffer allocation runs out of compatible device memory. Blood commits the replacement only after both geometry layers have uploaded successfully. The host moves the failed section to the end of the pending queue and pauses rebuild attempts for at least 250 ms. Presentation, camera updates and region evictions continue. The host captures current block data again on retry and advances the ready revision when the pending queue drains.

Set `BLOODYMOD_TEST_MEMORY_PRESSURE=1` for the Fabric lifecycle game test. A game-test-only mixin injects status 4 at the upload boundary for one resident section on successive attempts. The test checks that presents continue, the prior generation stays resident, the retry is paced, and the section publishes a new generation once the injection is released. Native allocator tests separately inject Vulkan allocation failures.

The locked `native/build.ps1` workflow passed nine native tests, checks, lint with advisory findings and all builds with Blood 0.0.26 (`2be6ca2d`, store vintage `33f2e756`) and the `std-store-0.0.26-99ce75448415` sysroot. Win64 ABI smoke and Vulkan header layout checks passed. Direct and batched `gradlew.bat build runClientGameTest --offline --no-daemon` runs passed the memory pressure and missing-halo tests under Vulkan synchronization validation. Both also passed resize, minimize and restore, dimension switching, and two world exits that released all section geometry.

## Terrain vertex buffer reuse

Blood can reuse a whole terrain vertex buffer after the last submission that used it completes. It chooses the smallest cached buffer that fits, up to twice the requested vertex capacity. The cache holds at most 32 buffers and 4 MiB of Vulkan allocations. An exhausted fresh allocation drains the idle cache and retries once before returning the existing retryable exhaustion status. Terrain clear destroys cached buffers and marks outstanding retired buffers for destruction once their submissions complete.

`bloodymod_terrain_buffer_profile` takes the render-thread surface token and writes to an exclusive 8-byte-aligned, 32-byte output record. Its four unsigned 64-bit fields hold the cached buffer count, cached allocation bytes, fresh buffer uploads and reused buffer uploads. A successful read resets the upload counters. Status 0 indicates success and 3 indicates an invalid token and clears the output. Check the Blood trap immediately on the same thread. The frame CSV appends these four fields when profiling. Live allocation totals in `bloodymod_frame_resources` include cached buffers, with resident and retired geometry tracked by their existing fields.

On the RX 6800 XT, the direct-draw dense woodland capture used `gradlew.bat build runClientGameTest --offline --no-daemon` with `BLOODYMOD_DENSE_TERRAIN_ROUTE=1` and Vulkan validation disabled. Each moving phase finished 31 crossings, retained 3,100 entries and evicted 775. The fixture returned 26,064 opaque and 5,568 cutout vertices in each run, and peak drawn indices differed by less than 1%.

| Moving phase | Frames | Sections rebuilt | Native upload median / p95 (ms) | Frame median / p95 / p99 (ms) | Peak Vulkan allocations (MiB) |
| --- | ---: | ---: | ---: | ---: | ---: |
| Milestone 2B control at `1557038` | 547 | 790 | 1.02 / 2.46 | 8.49 / 18.18 / 25.47 | 32.96 |
| Reusable vertex buffers | 552 | 802 | 0.07 / 1.39 | 8.48 / 13.25 / 16.52 | 35.52 |

The cache supplied 807 of the 1,170 successfully uploaded buffers in the moving capture, with 363 fresh uploads. It peaked at 32 buffers and 3.30 MiB. Moving-frame p95 was about 27% lower in this pair. Peak Blood-owned Vulkan allocation bytes increased by about 2.56 MiB.

The locked `native/build.ps1` run passed ten native tests, checks, lint with advisory findings and all builds with Blood 0.0.26 (`2be6ca2d`, store vintage `33f2e756`) and the `std-store-0.0.26-99ce75448415` sysroot. The indexed Vulkan probe, Win64 ABI smoke and Vulkan header layout checks passed. Direct and batched client lifecycle runs under Vulkan synchronization validation both reused buffers and passed resizing, reload, missing-halo recovery, simulated memory pressure and two world exits that released resident, retired and cached geometry.

## Off-thread terrain meshing

The render thread captures Minecraft state into one of two shared snapshot slots. The worker borrows the slot until its native call returns. It builds a Blood-owned mesh and publishes an opaque cross-thread token. The render thread applies only results for the current world and model epoch and a still-current section. Edits invalidate pending section results, and uploads recheck halo availability. On shutdown the host joins the bounded worker queue, drops remaining mesh tokens and frees the snapshot arena.

Capture and upload each use a soft 1.5 ms budget. Uploads also use a 2 MiB byte budget, with one oversized upload allowed to make progress. The two slots bound pending and completed work jointly. Snapshot sizes are capped at 5,832 cells and 65,536 quads per slot. Set `BLOODYMOD_TERRAIN_MESHING=worker` to enable off-thread meshing. Synchronous meshing remains the default based on the comparison below. The CSV's `worker_mesh_ns` includes worker entry and meshing time for jobs collected that frame. `stale_meshes` counts collected results discarded because their section or epoch changed.

| ABI export | Thread and ownership |
| --- | --- |
| `bloodymod_terrain_mesh_build` | On a registered worker, borrows the immutable cell and quad slices for the call with the original snapshot lengths and alignments. Writes a 16-byte, 8-byte-aligned record containing a shared mesh token and the byte count of the completed vertex data. Status 0 returns an owned token. Status 2 indicates native resource failure and 3 indicates an invalid snapshot. Failure clears the output. |
| `bloodymod_terrain_mesh_upload` | On the registered render thread, consumes the mesh token and uploads at the supplied section-aligned origin. Status 0 publishes the new generation, 4 defers after device-memory exhaustion, 2 indicates a native or Vulkan error, and 3 indicates invalid input or token. |
| `bloodymod_terrain_mesh_discard` | On a registered thread, releases an unused shared mesh token. Status 0 indicates success and 3 indicates an invalid or already-consumed token. |

Check the Blood trap status immediately on the same thread after each call. The mesh worker owns CPU geometry only. Vulkan resources remain owned by the render-thread surface.

Direct and batched client tests passed under Vulkan synchronization validation. The stale-result fixture held a worker snapshot while the world edited the same section again. It verified that the stale result never replaced the resident generation and that the newer snapshot published. The same runs passed simulated memory exhaustion, missing-halo recovery, resize, reload, dimension switching, and world cleanup. The locked `native/build.ps1` workflow passed ten native tests, checks, lint with advisory findings and all builds with Blood 0.0.26 (`2be6ca2d`, store vintage `33f2e756`) and the `std-store-0.0.26-99ce75448415` sysroot. The Win64 C ABI smoke test also verified mesh-token creation, consumption and explicit discard. Vulkan header layout checks passed.

The dense woodland comparison used direct draws, radius two, the same native libraries, and no Vulkan validation. Run `gradlew.bat runClientGameTest --offline --no-daemon` with `BLOODYMOD_DENSE_TERRAIN_ROUTE=1`, a fresh profiling CSV, and meshing set to `sync` or `worker`. Both captures completed all 31 crossings with 3,100 retained entries and 775 evictions. The mesh probe produced 26,064 opaque and 5,568 cutout vertices in each run.

| Meshing | Phase | Frames | Frame median / p95 / p99 (ms) | Snapshots p95 (ms) | Upload p95 (ms) | Capture (s) |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Synchronous | Stationary | 600 | 8.31 / 10.62 / 12.15 | 2.24 | 0.06 | 5.03 |
| Worker | Stationary | 600 | 8.30 / 10.65 / 11.34 | 1.86 | 0.08 | 5.04 |
| Synchronous | Moving | 560 | 8.45 / 11.92 / 15.63 | 3.23 | 1.66 | 4.78 |
| Worker | Moving | 586 | 8.51 / 12.95 / 19.80 | 2.79 | 1.97 | 5.09 |

Moving mesh time was 0.19 ms median on the render thread with synchronous meshing and 0.21 ms median on the worker. The worker moved CPU meshing off the render thread. In this pair, the moving route took about 6% longer and frame-time tails increased. The two snapshot slots reserve about 11.1 MiB of host memory before mesh allocations.

## Blood terrain coverage sweep

The default Blood radius is two sections horizontally, with five sections vertically. Set `BLOODYMOD_TERRAIN_RADIUS=3` or `4` to opt into 245 or 405 resident slots. The host must supply neighboring chunks for the snapshot halo. The wider fixtures use Minecraft render distances 16 and 8. The scene harness waits for the selected Blood region to fill, then captures 300 stationary frames and 12 one-section crossings. Larger radii retain 210 and 360 section entries per crossing, respectively.

On the RX 6800 XT, the direct-draw worker sweep used validation disabled and an 854 × 480 framebuffer. Set `BLOODYMOD_BENCHMARK_SCENE` and `BLOODYMOD_TERRAIN_RADIUS` for each case and run `gradlew.bat runClientGameTest --offline --no-daemon` with a fresh profiling CSV. Frame columns show median and p95 in milliseconds. Vulkan MiB is the peak Blood-owned live allocation total across each stationary and moving capture. The index column counts actually submitted geometry and resident slots include empty sections.

| Scene | Blood radius | Host distance | Resident sections | Stationary median / p95 | Moving median / p95 | Moving route (s) | Peak indices | Vulkan MiB |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Woodland | 2 | 16 | 125 | 8.37 / 9.68 | 8.37 / 11.13 | 1.94 | 155,712 | 24.07 |
| Woodland | 2 | 8 | 125 | 8.38 / 9.83 | 8.30 / 10.40 | 1.83 | 155,712 | 24.07 |
| Woodland | 2 | 4 | 125 | 8.39 / 9.50 | 8.28 / 11.59 | 1.84 | 155,712 | 24.07 |
| Woodland | 3 | 16 | 245 | 8.37 / 9.63 | 8.41 / 10.92 | 2.44 | 196,032 | 25.77 |
| Woodland | 3 | 8 | 245 | 8.35 / 9.61 | 8.33 / 10.17 | 2.44 | 196,032 | 25.77 |
| Woodland | 4 | 16 | 405 | 8.36 / 9.88 | 8.42 / 10.52 | 3.04 | 246,528 | 27.19 |
| Woodland | 4 | 8 | 405 | 8.35 / 9.58 | 8.32 / 10.10 | 3.04 | 246,528 | 27.19 |
| Cavern | 4 | 16 | 405 | 8.34 / 9.78 | 8.34 / 10.55 | 3.04 | 231,846 | 27.34 |
| Cavern | 4 | 8 | 405 | 8.35 / 9.66 | 8.32 / 10.17 | 3.04 | 231,846 | 27.34 |

The synchronous radius-four woodland control submitted the same 246,528 peak indices and held 405 sections. Its moving p95 was 10.61 ms at host distance 16 and 10.32 ms at distance 8. Both routes took 2.59 seconds, compared with 3.04 seconds on the worker. The open scene also completed both wider distances in batched mode with Vulkan synchronization validation. It produced one indirect call per sampled moving frame with geometry, grouping 39–44 draws.

The wider runs peaked at 125 live Blood-owned Vulkan allocations and 27.34 MiB in the direct captures. Keep whole-buffer reuse and leave shared-buffer suballocation for workloads where allocation count or fragmentation becomes a measured cost. Radius two stays the default.

The final release configuration passed `gradlew.bat build runClientGameTest --offline --no-daemon` with Vulkan synchronization validation in direct worker mode and batched default mode. Both passed memory-pressure recovery, missing-halo recovery, resize, reload, dimension switching and two world exits that released resident, retired and cached geometry. The worker run also passed deterministic stale-mesh rejection.
