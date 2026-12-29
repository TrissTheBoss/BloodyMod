# BloodyMod

BloodyMod is a planned client-side Fabric mod for Minecraft Java Edition 26.4. Its goal is to replace the client renderer with a renderer implemented in Blood, from scene preparation through GPU submission and presentation. Java supplies the Fabric entrypoint, Minecraft state access, and the native call boundary.

Milestone 0 verified the Blood toolchain and the unchanged Fabric development client on Windows x64. The next milestone is a Blood shared library that the Fabric client can load and call.

- [Implementation plan](docs/PLAN.md)
- [Milestone 0 verification and renderer hooks](docs/MILESTONE-0.md)
- [Architecture and development workflow](docs/DEVELOPMENT.md)
- [Contributor and agent rules](AGENTS.md)
