package dev.bloodymod.client;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

final class TerrainSectionProbe {
    record Counts(long opaque, long cutout) {}

    static Counts run(Minecraft client, Path dll) {
        var symbols = SymbolLookup.libraryLookup(dll.toAbsolutePath(), Arena.global());
        var enter = bind(symbols, "bloody_surface_thread_enter", FunctionDescriptor.of(JAVA_INT));
        var leave = bind(symbols, "bloody_surface_thread_leave", FunctionDescriptor.ofVoid());
        var trap = bind(symbols, "bloody_surface_last_trap_code", FunctionDescriptor.of(JAVA_INT));
        var mesh = bind(symbols, "bloodymod_terrain_probe",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_LONG, ADDRESS, JAVA_LONG, ADDRESS));
        try {
            if ((int) enter.invokeExact() != 0) {
                throw new IllegalStateException("Blood terrain thread entry failed");
            }
            try {
                return sample(client, mesh, trap);
            } finally {
                leave.invokeExact();
            }
        } catch (Throwable failure) {
            throw new IllegalStateException("Blood terrain snapshot probe failed", failure);
        }
    }

    private static Counts sample(Minecraft client, MethodHandle mesh, MethodHandle trap) throws Throwable {
        long opaque = 0;
        long cutout = 0;
        int baseY = Math.floorDiv(client.player.blockPosition().getY(), 16) * 16;
        int cellsCount = TerrainSectionSnapshot.CELL_COUNT;
        var snapshot = new TerrainSectionSnapshot();
        try (var arena = Arena.ofConfined()) {
            var cells = arena.allocate((long) cellsCount * TerrainSectionSnapshot.CELL_SIZE, 4);
            var quads = arena.allocate((long) TerrainSectionSnapshot.MAX_QUADS * TerrainSectionSnapshot.QUAD_SIZE, 4);
            var output = arena.allocate(8, 4);
            // Samples the sections below the fixed benchmark camera, including both sides of the valley.
            for (int y = baseY - 48; y <= baseY; y += 16) {
                for (int z = 0; z <= 16; z += 16) {
                    for (int x = -16; x <= 0; x += 16) {
                        long count = snapshot.extract(client, x, y, z, cells, quads);
                        if (count < 0) {
                            throw new IllegalStateException("Benchmark snapshot halo is unavailable");
                        }
                        int status = (int) mesh.invokeExact(cells, (long) cellsCount, quads, count, output);
                        int trapCode = (int) trap.invokeExact();
                        if (status != 0 || trapCode != 0) {
                            throw new IllegalStateException("Terrain status " + status + ", trap " + trapCode);
                        }
                        opaque += Integer.toUnsignedLong(output.get(JAVA_INT, 0));
                        cutout += Integer.toUnsignedLong(output.get(JAVA_INT, 4));
                    }
                }
            }
        }
        return new Counts(opaque, cutout);
    }

    private static MethodHandle bind(SymbolLookup symbols, String name, FunctionDescriptor descriptor) {
        return Linker.nativeLinker().downcallHandle(symbols.findOrThrow(name), descriptor);
    }
}
