# Milestone 2 terrain verification

## Section meshing checkpoint

The Fabric game test can extract baked model positions, atlas UVs, material layer, tint and light from the fixed-seed benchmark world and submit that snapshot to Blood. It samples 16 sections around and below the saved camera. Blood chooses which faces to keep, samples a face's neighboring light cell, triangulates the quads and generates separate opaque and cutout streams. The host supplies full-block occluders and a one-cell halo, so the mesh can cull faces across section boundaries. Partial occlusion shapes and per-vertex ambient occlusion still need parity checks.

`bloodymod_terrain_probe` borrows both input slices for one render-thread call. The grid contains exactly 5,832 cells, indexed in X, Z, Y order, including the halo. A cell is eight bytes with a quad start index, count, packed block/sky light and six-bit occlusion mask. A quad is 88 bytes with four position/UV corners, tint, layer, cull direction and reserved bytes. The cap is 65,536 quads per section. The writable eight-byte result contains opaque and cutout vertex counts. Status 0 means success and 3 means the snapshot failed validation. Check the Blood trap status immediately on the same thread. See the generated `bloodymod_surface.h` for layouts.

## Verification

- The native Blood suite ran three tests in the Vulkan package. The terrain tests cover the halo, opaque and cutout routing, light selection, and malformed range rejection.
- The generated-header C smoke test checked field offsets, a valid cutout quad and an invalid snapshot length.
- With `BLOODYMOD_TERRAIN_PROBE_DLL` set to the absolute path to `build/native/bloodymod_surface.dll`, `gradlew.bat runClientGameTest` produced 26,064 opaque and 5,568 cutout vertices from the fixed scene. This diagnostic run used Minecraft presentation with the surface takeover disabled.
- The standalone Vulkan probe uploaded a Blood-generated test mesh, bound its vertex buffer and completed the draw with rasterizer discard and the Khronos validation layer active.

## Live terrain checkpoint

Set `BLOODYMOD_TERRAIN=1` alongside the surface and shader DLL paths from [milestone 1](MILESTONE-1.md), then run `gradlew.bat runBenchmark`. Minecraft supplies its baked models, the base-level sprite pixels and the camera. Sprite copies use the baked UV origin inside the padded atlas allocation. Blood owns the atlas image, depth buffer, both terrain passes, per-section GPU buffers, frustum culling and draw commands. The host queues up to two snapshots per frame from a 5 × 5 × 5 section region around the camera. It refreshes snapshots after block changes, retains overlapping entries when the camera crosses a section boundary, and resets the region when the world changes.

All live terrain exports use the surface token and run on the thread that entered the Blood surface runtime. All input slices are borrowed for the call. The native renderer owns the resulting GPU resources and releases them on replacement, clear or surface destruction. After every call, check the thread-local Blood trap status before inspecting the return value. Status 0 indicates success, 2 indicates native resource or Vulkan failure, and 3 indicates invalid input or token. The host stops the opt-in renderer on failures reported as 2 or 3. Section upload can also return 4 to defer a replacement after device-memory exhaustion.

| Export | Input and lifetime |
| --- | --- |
| `bloodymod_terrain_atlas_upload` | Width and height in 1–4,096 pixels and exactly `width × height × 4` bytes of tightly packed RGBA8 rows. Replaces the previous texture. |
| `bloodymod_terrain_section_upload` | Block origins aligned to 16, plus the same bounded cell and quad slices as the mesh probe. Replaces buffers at that origin on success. Status 4 means every compatible memory allocation attempt for a section buffer was exhausted. Partial replacement buffers are released and any resident generation remains valid. The native cache holds up to 128 section entries. |
| `bloodymod_terrain_camera` | Camera origin in three world-space doubles and exactly 32 floats. The first 16 are the column-major projection matrix and the next 16 are the column-major view rotation matrix. The origin and combined matrix persist until replaced or cleared. |
| `bloodymod_terrain_clear` | Releases resident section buffers and resets the camera. The block atlas stays loaded for reuse. |
| `bloodymod_terrain_retain` | Takes the new camera section's block origin, aligned to 16, and borrows an exclusive, aligned 32-bit retained-count slot. Keeps native cache entries in the current 5 × 5 × 5 window (two sections in either horizontal direction, three below and one above) and releases outgoing buffers. Returns 3 for a misaligned origin or invalid token. Uses the existing synchronous presentation contract, which completes queue work before resource retirement. |
| `bloodymod_terrain_timing` | Borrows one writable, 8-byte-aligned unsigned nanosecond slot. Consumes the preceding sample, or writes zero if none is ready. Arms one sample for the next terrain draw. Returns 2 on queues without timestamp support. |

Blood 0.0.26 (`2be6ca2d`, store vintage `33f2e756`) passed `native/build.ps1`, including four Vulkan package tests, check, lint with advisory findings, and both native builds. The Win64 C ABI executable and Vulkan layout compilation checks passed. With Khronos validation active, `gradlew.bat build runClientGameTest` passed the live atlas and section rebuild after an in-world resource reload, a block update, the Overworld–Nether round trip, reopening the Overworld, and shutdown. A desktop window capture verified textured terrain after resize.

## Fixed-scene comparison

The saved seed-2604 scene shows the same nearby leaf silhouettes and cliff geometry from both renderers. Blood renders opaque blocks and alpha-tested vegetation in the local region. Vanilla covers the full configured view distance, water, sky, entities and UI. In Blood mode Minecraft still runs its off-screen renderer for this prototype. Blood currently uses one atlas mip, picks a static frame for animated sprites, and approximates lighting without per-vertex ambient occlusion or vanilla fog.

The [vanilla baseline](MILESTONE-1.md) measured 0.531–0.534 ms median and 0.754–0.789 ms p95 between presents. Blood presents in FIFO mode and waits for the queue each frame, so application present intervals describe different workloads and synchronization. The benchmark below compares the GPU terrain draws on a separate fixture. Keep the terrain route opt-in while the rest of the visible frame is still missing.

### Terrain pass benchmark procedure

1. Set `BLOODYMOD_TERRAIN_PASS_FIXTURE=1` and run `gradlew.bat runClientGameTest`. Copy the generated `BloodyMod Terrain Pass Benchmark` save under `build/run/clientGameTest/saves` into `build/run/terrainPassBenchmark/saves` with that exact folder name, using the new save if the generator adds a numeric suffix.
2. Use the same fixture save and options for both runs. Keep the saved camera stationary at `(0.5, 84, 0.5)`, yaw 0°, pitch 45°, in a 1280 × 720 window. Use Fancy graphics, render distance 16, simulation distance 12, VSync off, the 260 FPS setting, no resource packs, and pause on focus loss disabled. Close any other benchmark client and keep Vulkan validation disabled for timing.
3. Set `BLOODYMOD_TERRAIN_TIMING=vanilla` with the Blood surface opt-in variables unset and run `gradlew.bat runTerrainPassBenchmark`. Close the client after the third trial. Set `BLOODYMOD_TERRAIN_TIMING=blood`, the two native DLL paths and `BLOODYMOD_TERRAIN=1`, then repeat.

The empty Overworld contains a 49 × 32 stone floor with 24 oak-log trunks and cutout canopies. The whole fixture fits within the shared section coverage. Both timers use graphics-queue timestamps around the opaque and cutout draw commands, excluding uploads, CPU submission waits, and presentation. Each renderer reports three 15-second samples with 10 seconds of warm-up before each. In Blood mode Minecraft still renders off-screen on its own device, which can affect GPU scheduling and clocks during the test.

### Results

Measured on the same Windows 11, Ryzen 5 5600X and Radeon RX 6800 XT host as milestone 1, using AMD driver 26.12.1. Window captures confirmed the floor and forest aligned at the saved camera. Blood's leaf alpha coverage, texture filtering, and lighting differ from vanilla. The benchmark compares equivalent scene content and pass scope with those implementation differences.

| Trial | Vanilla samples | Vanilla median (ms) | Vanilla p95 (ms) | Blood samples | Blood median (ms) | Blood p95 (ms) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 1 | 37,835 | 0.0900 | 0.1442 | 2,475 | 0.2138 | 0.2199 |
| 2 | 38,375 | 0.0911 | 0.1439 | 2,476 | 0.2138 | 0.2203 |
| 3 | 40,521 | 0.0849 | 0.1374 | 2,476 | 0.2143 | 0.2212 |

Across the three trials, Blood's median GPU pass time was 2.35–2.52 times vanilla's. These timings cover the terrain passes on this fixture. Whole-frame performance remains unmeasured on an equivalent workload.

### Back-face culling audit

The original Blood terrain pipeline rasterized both windings. Minecraft's terrain pipeline uses back-face culling. Enabling back-face culling for Blood's terrain pipeline preserved the fixture's front-facing floor, trunks, and canopies in a window capture and reduced the cost of the same draws.

| Trial | Samples with culling | Median (ms) | p95 (ms) |
| --- | ---: | ---: | ---: |
| 1 | 2,476 | 0.1474 | 0.1607 |
| 2 | 2,475 | 0.1470 | 0.1575 |
| 3 | 2,475 | 0.1470 | 0.1582 |

Compared with the stationary milestone 2 runs above, the Blood median fell by about 31%, leaving it roughly 1.6–1.7 times vanilla's. A repeat with the original DLL was discarded because the player moved. The benchmark launcher now checks the saved spectator pose and invalidates a run if it changes after timing starts.

Both timers cover GPU commands emitted through Vulkan. Minecraft's Java code records and submits native backend work. The original measurements therefore compare GPU workloads and execution conditions. They do not measure Blood against JVM execution speed.

The remaining GPU cost has not been attributed to individual causes. Blood expands each quad into six vertex records and keeps per-section vertex buffers in host-visible, coherent memory. Minecraft uses indexed quad drawing and supports terrain multi-draw. Blood also uses a single-level atlas and runs alongside Minecraft's off-screen renderer. Queue waits and object creation outside the timestamp interval affect frame throughput independently of the measured pass.

### Vertex memory audit

On the Radeon RX 6800 XT, the first memory type matching `HOST_VISIBLE | HOST_COHERENT` for the terrain vertex buffer was type 1, backed by system memory. A Vulkan probe verified that the same vertex-buffer usage supported type 2, which also has `DEVICE_LOCAL` and is backed by the GPU's local heap. Both types were available for the tested buffer sizes from 28 bytes to 10.5 MiB. The terrain uploader now prefers the mapped device-local type and falls back to the original host-visible choice when no compatible type has all three flags. Atlas staging and readback use the original selection.

The comparison uses the same opaque and cutout fixture, with back-face culling enabled in both Blood binaries. The binaries differ in their vertex memory preference. The before and after Blood window captures of the fixture were byte-identical.

| Vertex memory | Trial | Samples | Median (ms) | p95 (ms) |
| --- | ---: | ---: | ---: | ---: |
| Device-local | 1 | 2,458 | 0.0235 | 0.0658 |
| Device-local | 2 | 2,456 | 0.0227 | 0.0241 |
| Device-local | 3 | 2,461 | 0.0227 | 0.0244 |
| System | 1 | 2,462 | 0.0882 | 0.1141 |

Two later system-memory trials were discarded after the integrated server paused. The earlier unpaused system-memory run measured about 0.147 ms. The clean same-session system-memory repeat remained roughly 3.8 times as expensive as the device-local draws in the first paired trials. The device-local medians were also below the original vanilla range of 0.085–0.091 ms. These are steady-state pass measurements. Upload speed and full-frame throughput require separate tests.

The benchmark launcher suppresses mouse look so startup pointer motion cannot invalidate the camera. The benchmark invalidates a run if the camera moves, the spectator leaves, or the game pauses after timing starts.
