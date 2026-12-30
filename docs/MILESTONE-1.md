# Milestone 1 native renderer verification

The Windows x64 probe uses Blood 0.0.26 and the [milestone 0 toolchain](MILESTONE-0.md). The two DLLs serve different purposes. `bloodymod.dll` verifies the versioned Fabric-to-Blood transport. `bloodymod_surface.dll` owns the experimental Vulkan presentation path. Build both with `native/build.ps1`. Its per-checkout stores, generated headers, and binaries are in `build/native`.

## Run the probes

From the repository root in PowerShell, with Blood and the documented Windows native toolchain available:

```powershell
& .\native\build.ps1
$env:BLOODYMOD_ABI_PROBE_DLL = (Resolve-Path build/native/bloodymod.dll).Path
$env:BLOODYMOD_SURFACE_DLL = (Resolve-Path build/native/bloodymod_surface.dll).Path
$env:BLOODYMOD_SHADERC_DLL = (Resolve-Path 'path/to/shaderc.dll').Path
& build/native/vulkan_probe.exe $env:BLOODYMOD_SHADERC_DLL
.\gradlew.bat runClientGameTest
```

Provide a local Windows x64 shaderc DLL. Verification used the shaderc DLL in Minecraft 26.4's LWJGL 3.4.3 Mojang Windows natives. With the Khronos validation layer available, set `VK_ADD_LAYER_PATH` to its manifest directory, `VK_INSTANCE_LAYERS=VK_LAYER_KHRONOS_validation`, and `VK_LOADER_DEBUG=layer` to confirm it was loaded. The isolated verification run uses `VK_LOADER_LAYERS_DISABLE=~implicit~`. These settings are local to the test process and its children.

The development client selects the experimental surface only when its DLL and shader compiler paths are supplied. It replaces the surface at creation time, before Minecraft creates its own presentation surface. Blood creates and owns its Vulkan device and swapchain, clears to dark blue, records a draw for an orange triangle, and presents the result. Minecraft continues to handle gameplay, event dispatch, and its own off-screen rendering. Startup failure releases the attempted Blood surface and restores Minecraft's normal startup path. A fatal failure after takeover stops the client. The probe serializes submission and presentation for verification. Terrain performance comparisons belong to the next milestone.

## Native entrypoints

Generated headers are the C ABI contract. The ABI smoke executable checks the generated frame layout and trap behavior on Windows. The layout test checks representative Vulkan records against the x64 sizes independently checked with the Vulkan-Headers 1.4.309 C headers. Java checks its FFM frame layout before calling Blood.

Run all native calls on the registered render thread. A token is owned by that thread until destruction. Use the thread-enter and thread-leave functions declared by the respective generated header, and keep both DLLs loaded for the process lifetime so registered Windows thread-exit callbacks can safely run. After each application export, read the corresponding trap code immediately on the same thread, before making another application call. A trap can return the same zero sentinel as a valid result.

| Export | Layout, ownership and result |
| --- | --- |
| `bloodymod_abi_version` | Returns the unsigned 32-bit ABI version. Initial version is 1. |
| `bloodymod_create` | Takes the ABI version and a writable, aligned 64-bit token slot. Blood owns the resulting state. Returns 1 for an unsupported version or 3 for allocation failure. The slot is zeroed on ordinary failure. |
| `bloodymod_submit` | Borrows one aligned, read-only 24-byte frame record until return. Offsets 0 and 4 carry 32-bit size and version, offset 8 carries a 64-bit sequence, and offsets 16 and 20 carry 32-bit width and height. Dimensions and the first sequence are nonzero. Returns 1 for invalid input or a nonincreasing sequence and 2 for an invalid token. |
| `bloodymod_destroy` | Consumes the owned state referenced by a 64-bit token. Returns 2 for an invalid or stale token. |
| `bloodymod_probe_trap` | Diagnostic only. Takes an unsigned 32-bit divisor and returns the quotient of 1 divided by it. Zero deliberately traps. |
| `bloodymod_surface_create` | Borrows the SDL window's Win32 HWND and HINSTANCE and a shaderc path slice for this call. The path is absolute ASCII, 1–4096 bytes, with no embedded NUL. The caller supplies an exclusive, aligned, 64-bit output slot. Blood owns its Vulkan state. The caller keeps the window alive until destruction. |
| `bloodymod_surface_resize` | Takes a 64-bit token and two unsigned 32-bit dimensions. Recreates the FIFO swapchain and pipeline on the owning thread. A zero dimension requests a retry. |
| `bloodymod_surface_present` | Takes the 64-bit token. Acquires, clears, draws, submits and presents synchronously. A changed or unavailable swapchain requests reconfiguration. |
| `bloodymod_surface_destroy` | Takes and retires the 64-bit token, disposes Blood GPU state, and returns before Minecraft destroys the window. |

Surface status codes are 0 for success, 1 for retry or reconfigure, 2 for a native Vulkan or shader operation failure, and 3 for invalid input or an invalid token.

## Verification commands

- `native/build.ps1` runs the locked native Blood tests, checks, lints and builds. Both packages ran one native test. The lints completed with advisory findings for copyable records.
- Build and run `native/abi_smoke.c` using Clang C17 against the generated headers and the two DLL import libraries. Compile `native/probe/layout_smoke.c` with `-fsyntax-only` and the Vulkan-Headers include directory.
- Run the standalone probe with validation active. It created a Vulkan 1.2 instance and device, compiled both Blood-authored shader stages to SPIR-V, and completed a rasterizer-discard draw.
- Run `gradlew.bat build runClientGameTest` with both native DLLs enabled. The client passed the render-thread ABI probe, presented through Blood, explicitly reloaded resources, left and reopened the fixed-seed test world, and shut down. The Khronos validation layer reported no validation errors in the passing run.
- A desktop resize from 854 × 480 to 1034 × 651 recreated the swapchain. Window readback after resize showed the expected orange center pixel and dark blue corner pixel.
- A client game test with a nonexistent shaderc path reported startup fallback and successfully joined, left, reopened, and exited with Minecraft presentation.

The C checks can be repeated from a Windows x64 Developer PowerShell with LLVM on the path:

```powershell
clang -std=c17 -Wall -Wextra -Werror -fuse-ld=lld -I build/native native/abi_smoke.c build/native/bloodymod.lib build/native/bloodymod_surface.lib -o build/native/abi_smoke.exe
& build/native/abi_smoke.exe
clang -std=c17 -Wall -Wextra -Werror -fsyntax-only -I $VulkanHeadersInclude native/probe/layout_smoke.c
```

## Vanilla baseline procedure

The client game test creates a local `BloodyMod Terrain Benchmark` save under `build/run/clientGameTest/saves` with the normal Overworld preset, seed `2604`, structures disabled, and a spectator 24 blocks above the surface at the origin with yaw and pitch both 45°. It adds a small oak log and leaves fixture and fixes the time at noon and the weather at clear. Copy the generated save into `build/run/benchmark/saves/BloodyMod Terrain Benchmark` while the test client is closed. If the test generated a numbered folder, use that folder as the copy source and the unnumbered name as the destination.

Use the Fancy preset, 16-chunk render distance, 12-chunk simulation distance, windowed 1280 × 720, VSync off, the 260 FPS setting, no resource packs, and pause on focus loss disabled. Keep the scene stationary. Launch `gradlew.bat runBenchmark` with the Blood opt-in environment variables unset. After the world loads, run `native/measure-vanilla.ps1 -PresentMon <exe> -ClientProcessId <pid>` with [PresentMon 2.6.1](https://github.com/GameTechDev/PresentMon/releases/tag/v2.6.1). The script records three 15-second samples with 10 seconds of warm-up before each and measures intervals between application presents. It disables display, GPU and input tracking for this measurement and rejects captures with reported event loss. The raw CSV stays under `build/benchmark`.

The verification host ran Windows 11 build 26200, a Ryzen 5 5600X, and a Radeon RX 6800 XT with AMD driver 26.12.1. The client reported Vulkan 1.4.315. Window readback confirmed visible terrain, cutout foliage and water at the saved camera. Capture timings cover the entire vanilla frame, including water. Use matching terrain-pass timings when the Blood renderer first covers only opaque and cutout terrain.

| Trial | Application present intervals | Median (ms) | 95th percentile (ms) |
| --- | ---: | ---: | ---: |
| 1 | 25,998 | 0.533 | 0.789 |
| 2 | 26,271 | 0.534 | 0.772 |
| 3 | 26,722 | 0.531 | 0.754 |

These are application-present timings from three captures without reported ETW loss. An earlier capture with additional tracking reported loss and was discarded.
