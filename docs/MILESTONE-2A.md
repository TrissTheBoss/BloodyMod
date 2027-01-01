# Milestone 2A frame and terrain verification

## Reusable Vulkan resources

Each of two frame slots owns an acquire semaphore, a submission fence, a command pool and buffer, and a lazily created timing query pool. Each swapchain image owns its view, framebuffer, depth attachment, and presentation semaphore. The graphics submission waits for acquisition and signals the presentation semaphore. Presentation waits on that semaphore, which is reused only after acquiring the same image again. A slot's fence gates reuse of its command pool and timestamp results.

Blood records a serial for each successful graphics submission. Terrain buffers replaced or evicted while in use are retired after the corresponding submission completes. Swapchain rebuild, atlas transfer and shutdown still use exceptional queue drains. Normal presentation uses no queue-wide idle wait or per-frame Vulkan object creation after the timing pools have been initialized. The previous timing result can arrive two frames later, so Blood's benchmark invalidates a run if its ready revision or framebuffer changes or the swapchain needs reconfiguration.

## Frame-stage baseline

Set `BLOODYMOD_FRAME_PROFILE` to an absolute path for a new CSV. Set the normal Blood surface, shader compiler and terrain options from [milestone 2](MILESTONE-2.md). Use `gradlew.bat runClientGameTest` for the diagnostic route. The test records at least 120 successful presents at the fixed camera after reload and a block update, then alternates seven one-section moves between X=0.5 and X=16.5, waiting for the region to become ready after each move. The stationary label means the camera stayed fixed. Background terrain updates still occur.

The CSV includes present-to-present intervals, snapshot capture and section-call times, rebuild count, native mesh and upload time, image acquisition, frame setup, command recording, queue submit, queue-wide idle waits, presentation and frame-slot reclaim. A section-call duration includes native meshing and upload. Frame-slot reclaim includes the fence wait, query read and retired buffer cleanup. The intervals include Minecraft's off-screen host rendering. Native timings are CPU durations around calls, and the separate terrain GPU benchmark still measures draw execution.

The `pending_sections` column records the size of the host's dirty set after terrain processing for each sampled present. It includes previously queued sections waiting for a rebuild budget or an available chunk halo. The rebuild count measures work completed during the frame.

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

Dense woodland timing, resource counters, dispatch caching and the scene sweep are covered below. A matched whole-frame comparison against vanilla remains pending.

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

## Dense woodland and resource capture

Set `BLOODYMOD_DENSE_TERRAIN_ROUTE=1` and `BLOODYMOD_FRAME_PROFILE` to a new CSV path. Run `gradlew.bat runClientGameTest --offline --no-daemon` with the terrain DLL and shader compiler configured. The test adds 30 trees to the normal seed-2604 world, holds the camera for at least 600 captured frames, then alternates 31 one-section crossings. Each crossing waits for the destination terrain revision to become ready. Use `BLOODYMOD_TERRAIN_DRAWS=direct` or `batched` and keep validation disabled for measurement. This comparison uses the same Blood renderer coverage and the same Minecraft off-screen work in both modes.

`bloodymod_frame_resources` takes the render-thread surface token and writes to an exclusive, 8-byte-aligned, 64-byte `FrameResources` record. Its eight unsigned 64-bit fields hold resident and retired section counts, resident and retired geometry allocation bytes, total live memory allocation count and bytes, and per-read retained and evicted section counts from region shifts. It returns 0 on success and 3 for an invalid token and clears the output on failure. Check the Blood trap immediately on the same thread. Memory totals include owned terrain, index, atlas, depth and indirect command allocations at the snapshot. They exclude driver-managed swapchain images, Minecraft's device and temporary allocations already freed before the read.

The CSV uses a completed timestamp from the same benchmark phase for its GPU timing and draw fields. GPU samples arrive asynchronously. Movement samples include frames that draw partially rebuilt terrain. The CPU interval covers the instrumented client frame. The resource fields describe the current capture frame, including memory awaiting a submission fence. Vulkan's timestamp period is now read once when opening the device.

The RX 6800 XT runs used direct, batched, batched, then direct order. The table shows the range of the two trials per mode. All timings are in milliseconds.

| Phase and mode | Frames per run | Frame median | Frame p95 | Frame p99 | CPU recording median | Terrain GPU median |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Stationary, direct | 603–605 | 8.42–8.45 | 11.07–14.13 | 13.33–18.81 | 0.070–0.098 | 0.034 |
| Stationary, batched | 601–605 | 8.34–8.48 | 11.03–15.51 | 13.76–19.05 | 0.046–0.055 | 0.034–0.035 |
| Moving, direct | 494–509 | 8.69–9.01 | 17.96–18.89 | 21.38–25.40 | 0.072–0.097 | 0.027–0.028 |
| Moving, batched | 491–533 | 8.88–9.00 | 17.89–18.81 | 27.15–29.86 | 0.048–0.055 | 0.027–0.029 |

Both modes reached 90 logical draws per frame. Batching grouped those draws into two calls and reduced CPU recording time in both pairs. Peak index counts varied by under 1% across runs, and movement rebuilt 787–825 sections. The overall frame-time ranges overlap, so direct indexed remains the default. The moving-frame medians for host snapshot extraction and GPU upload were 1.67–2.11 ms and 1.05–1.37 ms, respectively. Native meshing was 0.16–0.29 ms. These are separate stage medians.

Each run retained 3,100 section entries and evicted 775 across 31 crossings. The area reached 125 resident sections, 11.82 MiB of resident geometry, and 2.61 MiB of retired geometry at their respective peaks. Total measured live allocations peaked at 199 and 33.54 MiB. Both world exits per run returned resident and retired section geometry to zero. At the final exit, direct returned to five allocations and 20.69 MiB, and batched returned to seven allocations and 20.74 MiB. The two additional allocations hold the frame slots' indirect draw tables and commands.

The locked native build, native tests, check, lint with advisory findings and the regenerated Win64 ABI smoke test passed. A separate lifecycle run with Vulkan synchronization validation passed four resize, minimize and restore cycles, movement, reload, dimension switching, two geometry-release checks and shutdown.

## Cached Vulkan dispatch and scene sweep

Blood resolves device entry points when opening the device. Swapchain commands, timestamp commands and indirect drawing commands are loaded only for the corresponding enabled path. The window retains its surface queries and instance and device destruction functions. Frame submission, terrain drawing, uploads, atlas work, swapchain reconfiguration and cleanup use cached addresses. Blood reads the physical memory-type flags, timestamp period and draw limit during initialization. Surface capabilities and formats are queried during reconfiguration because they can change with the window.

Set `BLOODYMOD_BENCHMARK_SCENE` to `open`, `woodland` or `cavern`, set a fresh `BLOODYMOD_FRAME_PROFILE` path and run `gradlew.bat runClientGameTest --offline --no-daemon` with the Blood terrain and shader DLLs configured. The three synthetic scenes share a single bedrock spawn layer far below the capture. Open uses a stone floor, woodland adds 40 trees, and cavern adds a deepslate roof, walls, pillars and torches. Each scene sweeps effective Minecraft render distances in 16, 8, 4 chunk order and sends each distance to the integrated server. It checks chunks in Minecraft's rounded view area, waits for the host's lighting and section compilation queues, and waits for Blood's terrain readiness. Then it warms up for 180 profiled frames, captures at least 300 stationary frames, and crosses a section boundary 12 times. It checks that the loaded chunk count decreases at each distance and restores the original render distance afterward.

Minecraft's render distance changes its off-screen host workload. Blood still uses its negotiated local region of at most 125 sections in every case. The metrics include the instrumented client frame and Blood's opaque and cutout terrain draws.

The RX 6800 XT sweep ran direct indexed draws at 854 × 480 with validation disabled. Each row has 303–305 stationary frames and 217–220 moving frames. Frame columns show median and p95 in milliseconds. Terrain GPU columns show the stationary and moving medians.

| Scene | Distance | Loaded chunks | Stationary frame | Moving frame | Terrain GPU |
| --- | ---: | ---: | ---: | ---: | ---: |
| Open | 16 | 1,057 | 8.35 / 9.74 | 8.33 / 11.44 | 0.0095 / 0.0092 |
| Open | 8 | 329 | 8.34 / 9.51 | 8.36 / 12.00 | 0.0099 / 0.0097 |
| Open | 4 | 117 | 8.36 / 9.38 | 8.35 / 12.09 | 0.0095 / 0.0092 |
| Woodland | 16 | 1,057 | 8.38 / 9.80 | 8.42 / 11.59 | 0.0274 / 0.0241 |
| Woodland | 8 | 329 | 8.37 / 9.62 | 8.30 / 11.62 | 0.0245 / 0.0228 |
| Woodland | 4 | 108 | 8.37 / 9.51 | 8.34 / 11.87 | 0.0652 / 0.0619 |
| Cavern | 16 | 1,057 | 8.34 / 9.67 | 8.26 / 10.70 | 0.0415 / 0.0390 |
| Cavern | 8 | 329 | 8.36 / 9.49 | 8.31 / 11.80 | 0.0420 / 0.0390 |
| Cavern | 4 | 108 | 8.36 / 9.42 | 8.33 / 11.86 | 0.0418 / 0.0388 |

Blood peaked at 15,520 triangles and 22.06 MiB of owned Vulkan allocations in open terrain, 52,064 triangles and 24.02 MiB in woodland, and 47,170 triangles and 23.99 MiB in the cavern. Each scene kept the same peak triangle count across the three distance settings. Every moving phase retained 1,200 section entries and evicted 300. Section geometry returned to zero after each scene.

A separate woodland sweep used the previous native DLL from `7eba6f3` with the same Java harness. Median CPU command recording across its six phases was 0.044–0.049 ms before caching and 0.042–0.050 ms afterward. The 8-chunk control finished with 318 loaded chunks versus 329 for the cached run. Woodland GPU medians varied across runs even where Blood drew the same geometry. The three-scene sweep characterizes the tested workloads and shows no clear frame-time gain from caching in this control.

The locked native build, native tests, check, lint with advisory findings, Win64 ABI smoke and Khronos header layout checks passed with Blood 0.0.26 (`2be6ca2d`, store vintage `33f2e756`). The standalone indexed probe passed. Direct and batched client lifecycle runs passed with Khronos Vulkan synchronization validation, including four resize, minimize and restore cycles and two geometry-release checks per mode.

## Streaming with an unavailable halo

The snapshot preflight checks the actual full-chunk entries in the Minecraft client cache. When a required neighbor is missing, Blood keeps the last resident mesh and the host postpones the section until a retry can read its halo. Pending sections inside the new region survive a camera move.

`bloodymod_terrain_section_generation` takes the render-thread surface token, three section-aligned block origins and an exclusive, 8-byte-aligned writable unsigned 64-bit slot. It writes the resident section's generation, or zero when absent. A successful upload gets a fresh generation even for an empty mesh. Retention keeps the existing generation. Status 0 indicates a valid lookup and 3 indicates an invalid token or origin. The output is cleared on failure. Check the Blood trap immediately on the same thread.

Set `BLOODYMOD_TEST_STREAMING=1` for the Fabric lifecycle game test. It removes a real chunk from the client cache, marks an overlapping section dirty and moves one section across the region boundary. It checks that the dirty overlapped section stays pending with its old generation, a clean overlap keeps its generation, and the incoming section remains absent. It then resends the chunk from the integrated server and checks that the new section uploads, the dirty generation changes, and terrain becomes ready again.

The test passed with both direct and batched terrain under Vulkan synchronization validation. Both runs also passed four resize, minimize and restore cycles, resource reload, block edits, dimension switches and two world exits that released all section geometry. The locked native tests, check, lint with advisory findings, builds and Win64 ABI smoke test passed with Blood 0.0.26 (`2be6ca2d`, store vintage `33f2e756`).

## Reusable frame scratch

The window owns one Blood slab arena for each of its two frame slots. A present borrows its slot's arena, waits for the slot fence when a submission is pending, then resets the arena before reusing its storage. The fence calls borrow a single stack handle. The arena holds temporary Vulkan call records and timestamp results. It stays with the same slot on presentation retries and is freed during surface teardown. Swapchain rebuilds preserve both arenas. Atlas, terrain upload and other calls outside presentation use their own scratch lifetimes.

The frame CSV now includes `native_present_ns`, the CPU time spent inside the native present call and its immediate trap check. This includes fence waits, acquire, command recording and Vulkan presentation. The before/after control uses the same Java build and dense woodland route with the original and updated DLLs.

The RX 6800 XT capture ran each direct indexed variant once with validation disabled. Values are in milliseconds.

| Phase | Scratch | Frames | Frame median | Frame p95 | Native present median | Native present p95 |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Stationary | Per present | 601 | 8.24 | 11.33 | 0.331 | 1.48 |
| Stationary | Per frame slot | 600 | 8.34 | 11.27 | 0.326 | 1.67 |
| Moving | Per present | 526 | 8.46 | 20.32 | 0.326 | 12.69 |
| Moving | Per frame slot | 518 | 8.50 | 19.84 | 0.300 | 12.46 |

Both moving captures retained 3,100 section entries and evicted 775. The original rebuilt 802 sections and the updated version rebuilt 786. The updated path eliminated per-present arena creation and release. Median native present time was lower in this capture, while overall frame times showed no clear improvement.

Direct and batched client lifecycle runs passed with Khronos Vulkan synchronization validation. Each exercised four resize, minimize and restore cycles, missing-halo recovery while moving, resource reload, dimension switching, world reopen and teardown. The locked Blood native tests, check, lint with advisory findings and builds passed on Blood 0.0.26 (`2be6ca2d`, store vintage `33f2e756`). The Win64 ABI smoke check and standalone indexed Vulkan probe also passed.

## Milestone exit verification

The final Windows x64 lifecycle runs used `gradlew.bat build runClientGameTest --offline --no-daemon` with Khronos synchronization validation. Both draw modes passed four resize, minimize and restore cycles, resource reload, a block edit, dimension switching, missing-halo recovery across a section boundary and two world exits that released all section geometry. The missing-halo test checked that the clean overlap kept its generation and that the dirty overlap kept its resident mesh until the missing chunk returned.

Across 532 stationary and moving samples, `idle_ns` stayed at zero. Each mode retained 700 section entries and evicted 175 across seven crossings, or 100 retained out of 125 per crossing. Pending sections peaked at 3 stationary and 28 moving with direct draws, and 5 stationary and 30 moving with batched draws. Background section updates still occur with a fixed camera. Command pools, fences and semaphores are reused each frame. Query pools and indirect buffers are created on first use in each applicable slot.

The final `native/build.ps1` run used Blood 0.0.26 (`2be6ca2d`, store vintage `33f2e756`) and the installed `std-store-0.0.26-99ce75448415` sysroot. All seven native tests, checks, lint with advisory findings and builds passed. The Win64 ABI smoke and Khronos Vulkan header layout checks passed.

The exit benchmark repeated the guarded `gradlew.bat runTerrainPassBenchmark --offline --no-daemon` fixture on the RX 6800 XT at 1280 × 720, with validation disabled. Each renderer issued 24 logical draws covering 85,596 indices and 28,532 triangles in every trial. Blood used 24 direct Vulkan draw calls. Vanilla submitted two calls containing the 24 draws. A matched whole-frame comparison remains pending while Blood presents only opaque and cutout terrain and Minecraft continues rendering off-screen in Blood mode.

| Renderer | Samples per trial | Median range (ms) | p95 range (ms) | p99 range (ms) |
| --- | ---: | ---: | ---: | ---: |
| Blood direct | 2,475 | 0.08696–0.08704 | 0.08892–0.08896 | 0.08960–0.09016 |
| Vanilla | 36,320–36,979 | 0.09508–0.09700 | 0.13708–0.14128 | 0.16628–0.17780 |

Blood's median GPU terrain pass was about 9% lower in this run. Earlier captures of the same fixture showed different median ranges, so report this result with the fixture and run conditions.
