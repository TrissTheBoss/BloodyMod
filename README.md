# BloodyMod

BloodyMod is a planned client-side Fabric mod for Minecraft Java Edition 26.4. Its goal is to replace the client renderer with a renderer implemented in Blood, from scene preparation through GPU submission and presentation. Java supplies the Fabric entrypoint, Minecraft state access, and the native call boundary.

This repository currently contains the design and contributor rules. The first implementation milestone is a Blood shared library that the Fabric client can load and call on Windows x64.

- [Implementation plan](docs/PLAN.md)
- [Architecture and development workflow](docs/DEVELOPMENT.md)
- [Contributor and agent rules](AGENTS.md)
