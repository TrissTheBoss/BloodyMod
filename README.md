# BloodyMod

BloodyMod is a planned client-side Fabric mod for Minecraft Java Edition 26.4. Its goal is to replace the client renderer with a renderer implemented in Blood, from scene preparation through GPU submission and presentation. Java supplies the Fabric entrypoint, Minecraft state access, and the native call boundary.

Milestone 2 verified opt-in Blood rendering for opaque and cutout terrain on Windows x64 and measured comparable terrain passes against vanilla. Milestone 2A verified incremental section streaming and reusable Vulkan resources with two frames in flight. Milestone 2B verified bounded worker meshing, terrain buffer reuse and up to 405 resident terrain sections. Milestone 3 begins with translucent blocks and fluids.

- [Implementation plan](docs/PLAN.md)
- [Milestone 0 verification and renderer hooks](docs/MILESTONE-0.md)
- [Milestone 1 verification and vanilla baseline](docs/MILESTONE-1.md)
- [Milestone 2 terrain verification and benchmark](docs/MILESTONE-2.md)
- [Milestone 2B terrain pipeline and coverage benchmarks](docs/MILESTONE-2B.md)
- [Architecture and development workflow](docs/DEVELOPMENT.md)
- [Contributor and agent rules](AGENTS.md)
