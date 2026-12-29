# BloodyMod contributor rules

## Blood workflow

- Before any Blood work, read the upstream [Blood skill](https://github.com/anomalyco/blood/blob/847b0aadfce2107e6e375c7e89cea444bdc81331/skills/blood/SKILL.md) and its relevant references. On the original workstation, use the matching `../Bloody/skills/blood/SKILL.md` and the guides in `../Bloody/docs/guide/`. For upstream compiler changes, also read Blood's own `AGENTS.md` and compiler workflow.
- Start packages with Blood's documented scaffolding and use the Blood manifest and lock workflow. Before writing any reusable helper, run `blood pkg search <keyword>` and `blood map --sig 'std.*<keyword>*'`, then review the skill's existing-package list. Inspect candidate APIs with `blood map` and `blood show`.
- Work through Blood's ownership and effect system. Prefer views for borrowed data, use explicit moves for ownership transfers, and use typed failures internally. Declare item visibility explicitly, follow Blood naming conventions, and keep FFI capabilities and symbol grants narrow.
- Use `blood test` while iterating. Finish with `blood check`, `blood lint`, and the appropriate `blood build`. Run native tests for ABI and platform behavior. A filtered run with zero matching tests fails verification. Record the compiler and sysroot versions and the commands that ran.
- Give separate checkouts their own Blood store with `blood --db <directory>`. Keep the store, native build outputs, game files, and machine-local paths out of Git.

## Renderer and integration

- Keep renderer policy, rendering algorithms, resource ownership, GPU command recording, and presentation in Blood. Keep Java integration limited to Fabric hooks, host-state extraction, lifecycle, and transport. Treat any proposed change to this boundary as an architecture decision.
- For each native entrypoint, document layout, ownership, length limits, thread requirements and failure handling. Keep ABI headers generated from Blood, verify layout on both sides, and check the Blood trap status immediately on the calling thread.
- Gate each replacement pass on a reproducible baseline and Blood-path evidence. Keep experimental takeover opt-in until the milestone gates pass. Changes to lifecycle hooks require resize, resource reload, world switch, and shutdown verification as applicable.
- Keep work in small Git branches with focused commits. Put verification results, affected render passes, and any parity gaps in the GitHub pull request. Never commit game jars, unpacked game assets, credentials, or personal test data.
- After completing and verifying each milestone, commit its results, integrate the milestone branch into `main`, and push `main` to GitHub before starting the next milestone.
- Prioritize the shortest path to a meaningful benchmark. Measure vanilla early, then compare the first working Blood render path against equivalent vanilla work in a fixed scene. Report the work each path performs and any parity gaps alongside the timings.

## Delegation

The overseer owns the ABI, render-thread and GPU lifetime contracts, Minecraft hooks, integration tests, and merges. Once those contracts stabilize, delegate bounded Blood tasks only when the expected savings include review, rework, and integration time. Each delegate reads the Blood skill, uses an isolated checkout and store, and reports tests and assumptions. Use the pilot and decision criteria in the [plan](docs/PLAN.md).
