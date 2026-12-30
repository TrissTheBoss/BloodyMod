# Milestone 2 terrain verification

## Section meshing checkpoint

The Fabric game test can extract baked model positions, atlas UVs, material layer, tint and light from the fixed-seed benchmark world and submit that snapshot to Blood. It samples 16 sections around and below the saved camera. Blood chooses which faces to keep, samples a face's neighboring light cell, triangulates the quads and generates separate opaque and cutout streams. The host supplies full-block occluders and a one-cell halo, so the mesh can cull faces across section boundaries. Partial occlusion shapes and per-vertex ambient occlusion still need parity checks.

`bloodymod_terrain_probe` borrows both input slices for one render-thread call. The grid contains exactly 5,832 cells, indexed in X, Z, Y order, including the halo. A cell is eight bytes with a quad start index, count, packed block/sky light and six-bit occlusion mask. A quad is 88 bytes with four position/UV corners, tint, layer, cull direction and reserved bytes. The cap is 65,536 quads per section. The writable eight-byte result contains opaque and cutout vertex counts. Status 0 means success and 3 means the snapshot failed validation. Check the Blood trap status immediately on the same thread. See the generated `bloodymod_surface.h` for layouts.

## Verification

- The native Blood suite ran three tests in the Vulkan package. The terrain tests cover the halo, opaque and cutout routing, light selection, and malformed range rejection.
- The generated-header C smoke test checked field offsets, a valid cutout quad and an invalid snapshot length.
- With `BLOODYMOD_TERRAIN_PROBE_DLL` set to the absolute path to `build/native/bloodymod_surface.dll`, `gradlew.bat runClientGameTest` produced 26,064 opaque and 5,568 cutout vertices from the fixed scene. This diagnostic run used Minecraft presentation with the surface takeover disabled.
- The standalone Vulkan probe uploaded a Blood-generated test mesh, bound its vertex buffer and completed the draw with rasterizer discard and the Khronos validation layer active.

The generated real-world terrain meshes still need a live draw path with atlas sampling, depth, camera transforms and chunk lifetime handling. Vanilla still owns all visible terrain in the game test. The mesh counts and standalone draw verify component behavior. Comparable render timings are pending.
