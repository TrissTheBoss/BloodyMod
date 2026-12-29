# Implementation plan

Target Minecraft Java Edition **26.4** on Fabric. Start with **Windows x64 and Vulkan 1.2**, since Windows is the development host and Vulkan is the game's default backend. Mojang also supports OpenGL fallback. Track platform and backend coverage separately from feature parity. Fabric's published starting versions are Loom 1.19, Gradle 9.8.0 and Loader 0.20.1. Verify and pin exact artifact versions during the first milestone. [Mojang 26.4 release notes](https://www.minecraft.net/en-us/article/minecraft-java-edition-26-4) · [Fabric 26.4 guidance](https://www.fabricmc.net/2026/12/08/264.html)

The immediate goal is the first reproducible vanilla-versus-Blood benchmark. Capture the vanilla baseline during milestone 1 while proving the native path. In milestone 2, prioritize a fixed scene with opaque and cutout terrain, matching visible work and settings across both paths. Run a fixed warm-up and repeated samples on the same hardware, and report median and 95th-percentile frame times, the passes measured, and any parity gaps. Use whole-frame timings for performance comparisons once both paths do equivalent work. Until then, report timings for comparable passes. Continue broader scene and feature coverage after this first measurement.

After each milestone passes its exit gate, commit the verification record, integrate the milestone branch into `main`, and push `main` to GitHub before starting the next milestone.

| Milestone | Work and exit gate |
| --- | --- |
| 0. Toolchain and hook inventory | Run the chosen Blood compiler and standard library together, build a documented example and record the versions. Pin Fabric dependencies and toolchain. Launch an unchanged development client and inventory 26.4 initialization, extraction, rendering, presentation and reload hooks against the actual game. Record which passes and extension points each hook controls. |
| 1. Native feasibility | Build a standalone Blood DLL with a generated header. Load it in the Fabric client and verify ABI version, structured input, thread entry/exit, trap reporting and explicit disposal. In a standalone Blood draw probe, exercise Vulkan loader dispatch, representative structure layouts, shader compilation, and a validated draw. Then prove clear, draw, and present in the Minecraft window under an opt-in hook. Confirm a single presentation owner, resize, shutdown, and startup fallback. |
| 2. First playable route | Render opaque and cutout terrain with Blood-generated meshes, atlas textures, camera transforms, culling and light sampling. Handle chunk updates and dimension changes. Compare a fixed scene against vanilla. Write down any passes still routed to vanilla in the experimental mode. |
| 3. Complete world renderer | Add transparent blocks and fluids, sky and weather, entities and block entities, particles, shadows and effects, first-person hands, and post-processing. Test ordering, light and fog settings, and resource-pack reloads. Remove vanilla ownership pass by pass as each passes its checks. |
| 4. Complete client renderer | Cover HUD, text, menus, tooltips, overlays and debug views. Ship the Blood UI settings overhaul described below. Test GUI scale, accessibility visuals, screenshots, window modes, and teardown. Trace a menu frame and an in-world frame to confirm Blood owns rendering and presentation end to end. |
| 5. Release validation | Package the native library with the mod and test install on a clean client without Blood installed. Run parity, stability, and performance checks. Publish the exact support matrix and compatibility limits. Evaluate Linux, macOS and OpenGL against the same ownership and acceptance gates before advertising them. |

## Validation

- Use fixed worlds, camera positions, settings and resource packs. Capture vanilla and Blood images on the same hardware. Set per-scene visual tolerances using baseline variation and review meaningful differences manually.
- Record median and 95th-percentile frame times, chunk rebuild time, allocations and GPU memory. Define release budgets from the vanilla baseline before tuning.
- Run repeated startup, resize, fullscreen, resource reload, world join and leave, and shutdown loops. Check Vulkan validation output, lost-device handling where testable, and resource retirement after completed GPU work.
- Maintain a pass and hook checklist that includes resource packs and Fabric rendering integrations. Advertise integrations only after testing them. A backend-only swap or a terrain-only demo does not meet the full renderer goal.

## Blood UI settings overhaul

Start after the first comparable terrain benchmark. Build the in-game settings screen with Blood's `pkg/ui`, using its scene, layout, widgets and focus handling inside the existing Minecraft window. The upstream Windows desktop host owns a separate Win32 and D3D12 stack. Prototype the lower-level `ui.Scene` path and a Blood adapter that routes drawing into the game's Vulkan frame and supplies text measurement and input. The first gate is a responsive embedded screen at multiple GUI scales with keyboard and pointer input and Escape returning to the previous screen. [Blood UI package](https://github.com/anomalyco/blood/tree/847b0aadfce2107e6e375c7e89cea444bdc81331/pkg/ui)

1. Start with video and renderer settings. Blood owns the settings layout, navigation, validation, and Apply, Cancel and reset behavior. Java opens and closes the screen, translates input and viewport changes, and reads or applies Minecraft options on the client thread through versioned records. Minecraft remains the persistence owner for its options. Blood owns BloodyMod's renderer preferences.
2. Verify keyboard-only operation, focus order, localized text, resizing and UI scaling with headless Blood UI tests and in-client checks. Test applying and cancelling changes, loading existing options, restarting, and recovering from failed resource or display changes. Provide a timed confirmation and rollback for display-mode changes.
3. Keep the new screen opt-in until those checks pass. Cover the remaining settings categories during milestone 4, with vanilla options available as the fallback during the transition.

## Agent cost pilot

Keep milestones 0 and 1 with the overseer because changes to the ABI, window ownership or hooks can invalidate parallel work. After milestone 1, check available model pricing and pilot one bounded Blood task with explicit inputs, tests, and file ownership. Candidates include frustum math, mesh fixtures, and texture upload layout. Compare total cost through accepted merge, including review and fixes, with an equivalent directly implemented task. Expand delegation only when the pilot saves cost and passes the same verification gates. Keep dependent changes with the overseer until their shared contract is stable.
