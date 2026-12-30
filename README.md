# BloodyMod

BloodyMod is a planned client-side Fabric mod for Minecraft Java Edition 26.4. Its goal is to replace the client renderer with a renderer implemented in Blood, from scene preparation through GPU submission and presentation. Java supplies the Fabric entrypoint, Minecraft state access, and the native call boundary.

Milestone 1 verified the Blood ABI and opt-in Vulkan presentation on Windows x64. Blood can draw and present a triangle in the Minecraft window. The next milestone is to render opaque and cutout terrain and measure comparable passes against vanilla.

- [Implementation plan](docs/PLAN.md)
- [Milestone 0 verification and renderer hooks](docs/MILESTONE-0.md)
- [Milestone 1 verification and vanilla baseline](docs/MILESTONE-1.md)
- [Architecture and development workflow](docs/DEVELOPMENT.md)
- [Contributor and agent rules](AGENTS.md)
