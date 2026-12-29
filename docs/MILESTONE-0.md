# Milestone 0 verification

## Windows x64 toolchain

- Blood 0.0.26, compiler `2be6ca2d`, store vintage `33f2e756`. The release sysroot is `std-store-0.0.26-99ce75448415`. Its `sysroot.k2` SHA-256 is `05e380ea85e8e08d84b704626e422ca90f207af7a0f12d9355c1bbb428621269`.
- Clang and LLD 23.1.7. MSVC tools 14.44.35207 and Windows SDK 10.0.26100.0 were installed on the verification host.
- Minecraft 26.4, Fabric Loader 0.20.1, Fabric API `0.169.4+26.4`, Loom 1.19.7, and Gradle 9.8.2. The wrapper verifies the distribution checksum. Minecraft and the Gradle Java toolchain both require Java 25. The verified runtime was Temurin 25.0.5.1+2.

### Blood example

In a scratch directory, run `blood new hello`. Replace the generated `hello/main.blood` with `skills/blood/examples/hello.blood` from the [pinned Blood documentation checkout](https://github.com/anomalyco/blood/tree/847b0aadfce2107e6e375c7e89cea444bdc81331/skills/blood/examples). From the scaffolded package, run:

```powershell
blood --version
blood --db ../store test --engine native
blood --db ../store check
blood --db ../store lint
blood --db ../store build hello.main -o ../hello.exe
../hello.exe
```

One native test ran and passed. Check and lint succeeded with zero lint findings. The executable printed `hello, world` and exited with status 0.

### Fabric launch

`./gradlew.bat build runClient --no-daemon` loaded Minecraft 26.4 with the pinned Fabric artifacts and opened the development client window. The render thread reported Vulkan with AMD driver 26.12.1 and Vulkan version 1.4.315 on a Radeon RX 6800 XT. Startup loaded the block and GUI atlases. Closing the window produced the client shutdown log and a successful Gradle exit. The development session logged an HTTP 401 from an online service and continued startup. This launch covered startup resources and the client window. In-world rendering and lifecycle scenarios remain future validation work.

## Renderer and lifecycle hooks

The inventory comes from `javap -p -c` against Mojang's [Minecraft 26.4 client artifact](https://piston-data.mojang.com/v1/objects/4c2bf9e253762186ec9d85a4583ace96caa2a82e/client.jar), verified at SHA-1 `4c2bf9e253762186ec9d85a4583ace96caa2a82e`, and the modules shipped with the pinned Fabric API. These are inspection findings. Hook installation and takeover behavior are milestone 1 work.

| Area | Minecraft 26.4 call sites and Fabric extension points |
| --- | --- |
| Initialization | The `Minecraft` constructor selects and loads a `GpuBackend`, creates a `GpuDevice`, initializes `RenderSystem`, and creates the window's `GpuSurface`. Fabric's `ClientLifecycleEvents.CLIENT_STARTED` is suitable for a native ABI smoke check after initialization. Device or surface takeover would require an earlier seam. |
| Extraction | `Minecraft.renderFrame(boolean)` calls `GameRenderer.extract(DeltaTracker, boolean)` before rendering. It extracts window, options, lightmap, camera, level, player and GUI state. `LevelExtractor.extract` and Fabric's `LevelExtractionEvents.END_EXTRACTION` cover world state. The panorama screenshot path also calls extraction and `renderLevel` directly. |
| World passes | `GameRenderer.renderLevel` calls `LevelRenderer.render` and then renders the 3D HUD. `LevelRenderer` builds sky, clouds and main frame-graph passes. Its main pass orchestrates solid terrain and features, transparency (classic or OIT), water masks and outlines. Fabric exposes `COLLECT_SUBMITS`, before/after render-pass events, and main-pass callbacks including `AFTER_OPAQUE_TERRAIN`, `AFTER_SOLID_FEATURES` and the translucent feature and terrain boundaries. Fabric Renderer API and Indigo extend model rendering and affect terrain compatibility. |
| Frame and UI | `GameRenderer.render()` drives lightmap and level work, blits outlines, and invokes `GuiRenderer.render()`. With no world, it clears the target before GUI rendering. Fabric's `HudElementRegistry` and screen APIs extend the GUI path. |
| Submission and presentation | `Minecraft.renderFrame` configures and acquires the window surface, runs frame rendering, blits the main target, submits a command encoder and calls `GpuSurface.present()`. `VulkanDevice.createSurface` can select `VulkanGpuSurface` (which uses `vkQueuePresentKHR`) or `D3D12GpuSurface` (which uses DXGI presentation). The baseline enabled the optional DXGI Surface feature. Surface acquire, blit, submit and present all need consideration when choosing a single presentation owner. |
| Resize | SDL window events reach `Window.onFramebufferResize` and `Minecraft.framebufferSizeChanged`. The frame loop checks surface configuration against the framebuffer dimensions. `GameRenderer.render` calls `resize` as needed, which resizes its render targets and the level renderer. |
| Resource reload | `Minecraft.reloadResourcePacks` starts a reload through `ReloadableResourceManager.createReload`, also used on startup. Fabric's client-resource `ResourceLoader` exposes ordered reload listeners for integration with asset preparation. |
| World switch and teardown | `Minecraft.setLevel` and `disconnect` reach `updateLevelInEngines`, which updates `GameRenderer.setLevel`. Fabric's `CLIENT_STOPPING` is a teardown candidate. `Minecraft.close` closes the surface, shuts down the renderer, closes the window, and quits SDL. |
