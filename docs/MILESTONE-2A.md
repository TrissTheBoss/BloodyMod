# Milestone 2A frame and terrain verification

## Reusable Vulkan resources

Each of two frame slots owns an acquire semaphore, a submission fence, a command pool and buffer, and a lazily created timing query pool. Each swapchain image owns its view, framebuffer, depth attachment, and presentation semaphore. The graphics submission waits for acquisition and signals the presentation semaphore. Presentation waits on that semaphore, which is reused only after acquiring the same image again. A slot's fence gates reuse of its command pool and timestamp results.

Blood records a serial for each successful graphics submission. Terrain buffers replaced or evicted while in use are retired after the corresponding submission completes. Swapchain rebuild, atlas transfer and shutdown still use exceptional queue drains. Normal presentation uses no queue-wide idle wait or per-frame Vulkan object creation after the timing pools have been initialized. The previous timing result can arrive two frames later, so Blood's benchmark invalidates a run if its ready revision or framebuffer changes or the swapchain needs reconfiguration.

## Frame-stage baseline

Set `BLOODYMOD_FRAME_PROFILE` to an absolute path for a new CSV. Set the normal Blood surface, shader compiler and terrain options from [milestone 2](MILESTONE-2.md). Use `gradlew.bat runClientGameTest` for the diagnostic route. The test records at least 120 successful presents at the fixed camera after reload and a block update, then alternates seven one-section moves between X=0.5 and X=16.5, waiting for the region to become ready after each move. The stationary label means the camera stayed fixed. Background terrain updates still occur.

The CSV includes present-to-present intervals, snapshot capture and section-call times, rebuild count, native mesh and upload time, image acquisition, frame setup, command recording, queue submit, queue-wide idle waits, presentation and frame-slot reclaim. A section-call duration includes native meshing and upload. Frame-slot reclaim includes the fence wait, query read and retired buffer cleanup. The intervals include Minecraft's off-screen host rendering. Native timings are CPU durations around calls, and the separate terrain GPU benchmark still measures draw execution.

`bloodymod_frame_profile` uses the render-thread surface token and writes to an exclusive 8-byte-aligned, 72-byte output record of nine unsigned nanosecond fields. Call it once to arm counters, then after each present to read and reset them. Check the Blood trap status immediately. Status 0 indicates success and 3 indicates an invalid token. The generated header defines the layout.

### Diagnostic capture

One run per implementation on the same Windows Radeon host, with Vulkan validation disabled during capture. These are exploratory Blood-to-Blood measurements. Rebuild counts vary with client chunk updates. Values are in milliseconds.

| Implementation | Phase | Frames | Rebuilt sections | Interval median | Interval p95 | Interval p99 | Record median | Queue idle median | Slot reclaim median |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Per-frame objects and queue waits | Stationary | 120 | 38 | 8.44 | 11.43 | 11.75 | 1.673 | 0.680 | — |
| Per-frame objects and queue waits | Moving | 136 | 231 | 10.02 | 21.51 | 26.01 | 1.704 | 0.652 | — |
| Reused objects and queue waits | Stationary | 122 | 35 | 8.38 | 12.48 | 14.69 | 0.066 | 0.244 | — |
| Reused objects and queue waits | Moving | 136 | 219 | 9.10 | 19.46 | 28.25 | 0.073 | 0.229 | — |
| Two frames in flight | Stationary | 122 | 38 | 8.23 | 11.51 | 11.99 | 0.059 | 0 | 0.005 |
| Two frames in flight | Moving | 129 | 217 | 8.42 | 18.92 | 21.85 | 0.066 | 0 | 0.004 |

In the final moving capture, extraction, native meshing and upload took 1.95, 0.19 and 1.48 ms at the median. Frame-slot reclaim reached 11.15 ms at p95. These stages overlap across frames, and their percentiles do not add up to the interval percentiles.

On the small fixed GPU fixture, the two-frame path produced terrain-pass medians of 0.0873, 0.0871 and 0.0870 ms, with 2,476 samples per trial. The earlier mapped-VRAM path measured 0.0227–0.0235 ms. The difference prompted the controls below so it could be investigated independently of the shorter moving frame intervals.

### GPU timing controls

The one-slot control changes the native frame-slot count from two to one and keeps the acquire semaphore, per-image depth resources and presentation path. The host-drain control keeps both slots and waits on a Minecraft-device fence before submitting the Blood frame. Enable this diagnostic only on the fixed terrain fixture with `BLOODYMOD_BENCHMARK_DRAIN_HOST=1` and `BLOODYMOD_TERRAIN_TIMING=blood`. Keep it unset for normal timings.

| Fixed fixture variant | Median range (ms) | p95 range (ms) |
| --- | ---: | ---: |
| Two asynchronous slots | 0.08704–0.08728 | 0.08916–0.08924 |
| One asynchronous slot | 0.08696–0.08716 | 0.08912–0.08920 |
| Two slots with Minecraft fence wait | 0.08696–0.08700 | 0.08908–0.08912 |
| Synchronous renderer rebuilt from `7c53883` | 0.08728–0.08748 | 0.08916–0.08924 |
| Original mapped-VRAM revision rebuilt from `1d25087` | 0.08720–0.08748 | 0.08916–0.08924 |

Each variant completed three fixed-camera trials with 2,475–2,476 samples per trial. The medians span 0.00052 ms across all five variants, including a rebuild of both the Java client and native DLL at the original mapped-VRAM revision. The earlier 0.0227–0.0235 ms result remains unreproduced. The current runs support keeping the asynchronous frame path while treating the original GPU timing difference as unexplained.

## Terrain capacity handshake

`bloodymod_terrain_limits` takes the render-thread surface token and writes to an exclusive 4-byte-aligned, 16-byte `TerrainLimits` record. Its four unsigned 32-bit fields are capacity, horizontal radius, sections below and sections above. Status 0 indicates success and 3 indicates an invalid token. Check the Blood trap status immediately. Native eviction and Java scheduling use the same negotiated dimensions. Java validates the full region fits in the native cache before creating terrain state. The current negotiation yields 125 entries within the 128-entry capacity.

## Fixed-fixture timing guards

The timing launcher waits for a one-second stable render-state interval before arming queries. It pins the rendered camera position, view rotation and projection, framebuffer dimensions, world, baked block models and terrain graphics settings. Vanilla requires an empty section compilation queue. Blood requires a stable ready terrain revision before arming queries and invalidates on readiness or revision changes and swapchain reconfiguration.

`bloodymod_terrain_timing_tagged` takes the same render-thread surface token, a caller monotonic frame timestamp in nanoseconds and the ready terrain revision. It borrows an exclusive, 8-byte-aligned, 24-byte `TerrainTiming` output. The three unsigned 64-bit fields at offsets 0, 8 and 16 carry the submitted frame timestamp, terrain revision and measured GPU duration in nanoseconds. A zero result means no completed sample. A zero input revision retrieves a sample without arming another query. The host checks the Blood trap immediately on the same thread. Status 0 indicates success, 2 means the Vulkan queue cannot measure timestamps and 3 means the token is invalid.

Blood uses the frame tag attached to each completed query and accepts only samples from the pinned ready revision. Vanilla records the host frame timestamp alongside each query pair. Both assign samples to the 15-second capture by that timestamp, after a fresh 10-second warm-up, and require at least 120 valid samples per trial. Each trial reports the median, p95 and p99. If the fixture, camera or settings change, or the sample count falls below the threshold, discard the run and relaunch the fixture to warm up again.

On the RX 6800 XT, `gradlew.bat runTerrainPassBenchmark --offline --no-daemon` completed three guarded trials per renderer at 1280 × 720, with the rendered camera pinned at (0.5, 85.62, 0.5). These are GPU timings for the terrain draw scopes described in the [milestone 2 record](MILESTONE-2.md). Blood still draws its local region and the prototype leaves Minecraft's off-screen work active.

| Renderer | Samples per trial | Median range (ms) | p95 range (ms) | p99 range (ms) |
| --- | ---: | ---: | ---: | ---: |
| Vanilla | 32,793–38,339 | 0.07732–0.08668 | 0.11032–0.15304 | 0.13440–0.23848 |
| Blood | 2,475 | 0.08772–0.08780 | 0.08928–0.08936 | 0.09016–0.09064 |

A separate Blood run with Vulkan synchronization validation resized the framebuffer from 1280 × 720 to 1056 × 615 during warm-up. The swapchain reconfiguration invalidated the run before it printed a trial. The native build used Blood 0.0.26 (`2be6ca2d`, store vintage `33f2e756`). The commands in `native/build.ps1` passed native tests, check, lint with advisory findings and both builds. The regenerated Win64 C ABI smoke test also passed.

## Terrain draw workload

The fixed fixture reports the minimum and maximum workload across the accepted timestamp samples in each trial. The counters cover the same opaque and cutout scope as the timing queries. Blood counts direct draws and vertex records after section frustum culling. For vanilla, the benchmark sums the opaque group's index counts while Minecraft prepares its draw entries, then counts backend draw calls and entries as the same group records them. A mismatch between preparation and recording invalidates the run. One indirect call can contain multiple entries. Both paths count submitted triangles before GPU clipping and culling. For this quad fixture, six indices reference four vanilla vertex records per quad, so the vertex-record comparison derives vanilla's figure from its index count. Hardware vertex shader invocation counts can differ due to cache reuse.

`bloodymod_terrain_workload` accepts the same render-thread token, frame timestamp and ready revision as the tagged timing call. It borrows an exclusive, 8-byte-aligned, 40-byte result. The first three 64-bit fields match `TerrainTiming`. Offsets 24 and 32 contain unsigned 64-bit recorded draws and submitted vertices. It returns the existing timing statuses and writes zeros for an invalid token or absent completed sample. Check the Blood trap immediately on the same thread. The two existing timing exports still use their original layouts.

| Fixed fixture at 1280 × 720 | Draw calls | Draw entries | Index elements | Vertex records | Submitted triangles |
| --- | ---: | ---: | ---: | ---: | ---: |
| Vanilla | 2 | 24 | 85,596 | 57,064 (derived) | 28,532 |
| Blood | 24 | 24 | — | 85,596 | 28,532 |

Both paths submit the same triangle count. Blood sends 50% more vertex records and issues 12 times as many draw calls. The counters identify two distinct changes to test independently. Test indexed quads with the current draw batching first to isolate vertex reuse, then measure batching separately. The workload counts alone cannot attribute a share of GPU time to either change.

Counts were constant across three trials per renderer. With the counters active, per-trial median terrain GPU time was 0.07812–0.07948 ms for vanilla and 0.08764–0.08788 ms for Blood. The locked Blood native tests, check, lint and builds passed with advisory findings. The regenerated Win64 ABI smoke test and the Fabric lifecycle test with Vulkan synchronization validation passed.

## Verification and remaining gates

The locked native Blood build, tests, check and lint completed with advisory lint findings. The regenerated Win64 ABI smoke test passed. The Fabric lifecycle suite passed with Khronos Vulkan validation, including a resize from 854 × 480 to 1064 × 660 with resident terrain, an in-world reload, a block update, a one-section move retaining 100 entries, a dimension switch, reopening the world and shutdown. The run logged no Vulkan validation errors.

The milestone still needs broader scene and resource-counter captures. The diagnostic runs establish a before/after baseline for this route. A matched whole-frame comparison against vanilla remains pending.

## Indexed and batched terrain draws

Blood now stores four records per emitted quad. A single immutable 32-bit index buffer addresses all 65,536 quads allowed in one section layer. Each six-index group preserves the former triangle order. The buffer survives atlas reloads and swapchain rebuilds and is freed after the graphics queue drains. The standalone probe also records an indexed draw. The older section probe still reports equivalent expanded triangle-list counts.

`bloodymod_terrain_draw_sample` takes the render-thread token, monotonic frame timestamp and ready revision. It borrows an exclusive, 8-byte-aligned, 56-byte result. Its seven unsigned 64-bit fields hold the frame timestamp, terrain revision, GPU elapsed nanoseconds, API draw calls, logical draw entries, vertex records and index elements. It writes zeros when no result is ready or the token is invalid. The timing statuses remain 0 for success, 2 for unavailable timestamps and 3 for an invalid token. Check the Blood trap immediately on the same thread. The legacy workload record retains the equivalent expanded vertex count.

The batch path keeps the same section geometry and frustum test. It writes the visible draws into two indirect groups, one per terrain layer. Each frame slot owns its mapped command and transform buffer. A slot is rewritten after its submission fence completes. Geometry stays in each section's own allocation, with its GPU address retired under the existing submission lifetime rule. Batching uses Vulkan 1.2 buffer device addresses, multi-draw indirect, indirect first instances and a sufficient per-call draw limit. Direct indexed terrain works without those features.

The direct indexed and unindexed controls used the same Java build and fixture with different native DLLs. Both submitted 24 draws and 28,532 triangles. The indexed version reduced submitted vertex records from 85,596 to 57,064. The medians were 0.02236–0.02280 ms indexed and 0.02192–0.02232 ms unindexed. Both showed occasional slow frames that produced p95 values near 0.088 ms. The same-session control shows that indexing alone did not cause the change from the earlier 0.0878 ms median.

The batch comparison used the same DLL in both Blood modes and the same launcher and fixture for vanilla. Three trials per mode submitted 24 draw entries, 85,596 indices and 28,532 triangles per sampled frame.

| Renderer | Vulkan draw calls | Median terrain GPU range (ms) | p95 range (ms) |
| --- | ---: | ---: | ---: |
| Vanilla | 2 | 0.06152 | 0.07852–0.09216 |
| Blood direct indexed | 24 | 0.02208–0.02224 | 0.02348–0.02364 |
| Blood batched indexed | 2 | 0.02360–0.02376 | 0.02452–0.08712 |

Blood defaults to direct indexed on this evidence. Set `BLOODYMOD_TERRAIN_DRAWS=batched` to test indirect batching. Its draw-call count matches vanilla on this fixture, and its median GPU duration was about 1.5 microseconds higher than direct indexed. This comparison covers the terrain draws on the small fixture. The engine still runs off-screen Minecraft rendering in Blood mode, and whole-frame performance and the timing variability require separate measurements.

The Fabric lifecycle suite passed in both modes with Khronos Vulkan synchronization validation. It exercised four resize, minimize and restore cycles per renderer, resource reload, a block edit, seven section crossings, dimension changes, reopening and shutdown. A zero-sized native surface is handled as temporarily unavailable during window transitions and retried after the surface returns.

The direct and batched Blood window captures of the fixed fixture were byte-identical. `native/build.ps1` passed native tests, check, lint with advisory findings, and both native builds on Blood 0.0.26 (`2be6ca2d`, store vintage `33f2e756`). The updated Win64 C ABI smoke test, Vulkan header layout checks and the standalone indexed Vulkan probe also passed.

Separate lifecycle captures with validation disabled compared CPU command recording on the stationary and moving routes. During movement, both runs rebuilt 253 sections. Batching reduced median recording time from 0.077 to 0.050 ms while stationary and from 0.092 to 0.049 ms while moving. Present-to-present medians were 8.38 and 8.62 ms while stationary, and 10.59 and 10.05 ms while moving, for direct and batched respectively. Each mode ran once. The capture measures command-recording savings, and repeated route runs are needed to establish an overall frame-time gain.
