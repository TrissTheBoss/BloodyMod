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
