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
