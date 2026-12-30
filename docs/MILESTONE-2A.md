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

## Verification and remaining gates

The locked native Blood build, tests, check and lint completed with advisory lint findings. The regenerated Win64 ABI smoke test passed. The Fabric lifecycle suite passed with Khronos Vulkan validation, including a resize from 854 × 480 to 1064 × 660 with resident terrain, an in-world reload, a block update, a one-section move retaining 100 entries, a dimension switch, reopening the world and shutdown. The run logged no Vulkan validation errors.

The milestone still needs broader scene and resource-counter captures, full camera and projection validation for timing, and repeated resize and minimize coverage. The diagnostic runs establish a before/after baseline for this route. A matched whole-frame comparison against vanilla remains pending.
