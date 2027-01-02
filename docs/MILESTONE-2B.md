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
