# Architecture and development

## Ownership

```text
Minecraft and Fabric
  -> Java lifecycle hooks and version-specific state extraction
  -> Versioned native ABI with batched snapshots and updates
  -> Blood asset preparation, meshing, culling and frame planning
  -> Blood GPU resources, command submission and presentation
  -> Vulkan loader and platform driver
```

Java reads gameplay and UI state from the host and marshals it into stable records. Blood owns render inputs after transfer, prepares geometry and materials, manages caches, and chooses and executes passes. Platform libraries and the graphics driver supply system primitives. Prove a Blood shader source or Blood-authored generation path that produces valid Vulkan shader binaries in milestone 1. The upstream shader package documents WGSL and MSL work, so Vulkan output requires its own proof. Likewise, Blood's `gpu` package offers resource and command primitives and a simulation layer. The hardware backend is separate. [Blood GPU package](https://github.com/anomalyco/blood/tree/847b0aadfce2107e6e375c7e89cea444bdc81331/pkg/gpu) · [Blood shader package](https://github.com/anomalyco/blood/tree/847b0aadfce2107e6e375c7e89cea444bdc81331/pkg/shader)

## Native boundary

- First choice is Java's Foreign Function and Memory API calling a Blood `cdylib` via its generated C header. Verify launcher native-access configuration. Evaluate the documented Blood JNI package if FFM proves unsuitable. [Java FFM guide](https://docs.oracle.com/en/java/javase/25/core/foreign-function-and-memory-api.html) · [Blood FFI guide](https://github.com/anomalyco/blood/blob/847b0aadfce2107e6e375c7e89cea444bdc81331/docs/guide/ffi.md)
- Begin with an ABI version handshake, opaque renderer handle, explicit status codes, and versioned buffer records. Verify field offsets, signedness, alignment, lengths and target-width values against the generated header. Batch chunk, resource and frame updates. Borrow input for the duration of a call or explicitly transfer ownership. Never retain JVM references in Blood.
- Use the Blood header's thread and trap facilities. Consume trap status immediately on the same thread, especially where a zero return could also be valid. Keep render-thread ownership explicit. Worker jobs process owned snapshots, and GPU resource retirement follows completed fences.
- Borrow the Minecraft window under a documented lifecycle contract and establish a single owner of the device, surface or context, and presentation. Validate the takeover seam before suppressing vanilla. A startup failure before takeover should leave vanilla usable. After takeover, a fatal failure should produce an actionable error and shut down safely. Restore vanilla in-process only once a handback protocol has been validated.

## Toolchain and workflow

The inspected Blood source checkout is `847b0aadfce2107e6e375c7e89cea444bdc81331`. Treat it as the documentation reference until the first milestone pins a matching working compiler and sysroot. Windows x64 is experimental upstream. Blood documents Clang 16+, `lld-link`, the Visual Studio C++ desktop tools, and a Windows SDK for native Windows builds. Use a matching official release if available or follow Blood's bootstrap guide. [Blood Windows bootstrap](https://github.com/anomalyco/blood/blob/847b0aadfce2107e6e375c7e89cea444bdc81331/docs/windows-bootstrap.md)

From the future Blood package directory, the standard workflow will be:

```text
blood --version
blood pkg search <keyword>
blood map --sig 'std.*<keyword>*'
blood test
blood check
blood lint
blood build <package> --emit cdylib --emit-header <output-header> -o <output-library>
```

The Fabric side will use the Gradle wrapper for client launch and packaging once scaffolded. Produce the native binary from source in CI and bundle it for the matching platform. Run pure Blood checks on each change and native ABI smoke tests on Windows. Use a GPU-equipped run for visual and presentation checks. Keep GPU and clean-client release verification explicit when hosted CI cannot perform them.
