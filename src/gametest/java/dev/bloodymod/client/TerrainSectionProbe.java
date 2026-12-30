package dev.bloodymod.client;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;
import java.util.ArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.RenderShape;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_FLOAT;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;
import static java.lang.foreign.ValueLayout.JAVA_SHORT;

final class TerrainSectionProbe {
    private static final int HALO_EDGE = 18;
    private static final int CELL_SIZE = 8;
    private static final int QUAD_SIZE = 88;
    private static final int MAX_QUADS = 65536;
    private static final Direction[] FACES = {
        Direction.DOWN, Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST
    };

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
        int cellsCount = HALO_EDGE * HALO_EDGE * HALO_EDGE;
        try (var arena = Arena.ofConfined()) {
            var cells = arena.allocate((long) cellsCount * CELL_SIZE, 4);
            var quads = arena.allocate((long) MAX_QUADS * QUAD_SIZE, 4);
            var output = arena.allocate(8, 4);
            // Samples the sections below the fixed benchmark camera, including both sides of the valley.
            for (int y = baseY - 48; y <= baseY; y += 16) {
                for (int z = 0; z <= 16; z += 16) {
                    for (int x = -16; x <= 0; x += 16) {
                        long count = extract(client, x, y, z, cells, quads);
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

    private static int extract(Minecraft client, int sectionX, int sectionY, int sectionZ,
                               MemorySegment cells, MemorySegment quads) {
        var level = client.level;
        var models = client.getModelManager().getBlockStateModelSet();
        var position = new BlockPos.MutableBlockPos();
        var random = RandomSource.create();
        var parts = new ArrayList<BlockStateModelPart>();
        int cursor = 0;
        for (int y = -1; y <= 16; y++) {
            for (int z = -1; z <= 16; z++) {
                for (int x = -1; x <= 16; x++) {
                    position.set(sectionX + x, sectionY + y, sectionZ + z);
                    if (!level.hasChunk(Math.floorDiv(position.getX(), 16), Math.floorDiv(position.getZ(), 16))) {
                        throw new IllegalStateException("Terrain snapshot crosses an unloaded chunk at " + position);
                    }
                    var state = level.getBlockState(position);
                    int light = level.getBrightness(LightLayer.BLOCK, position)
                        | level.getBrightness(LightLayer.SKY, position) << 4;
                    int first = cursor;
                    if (x >= 0 && x < 16 && y >= 0 && y < 16 && z >= 0 && z < 16
                        && state.getRenderShape() == RenderShape.MODEL) {
                        parts.clear();
                        random.setSeed(state.getSeed(position));
                        models.get(state).collectParts(random, parts);
                        var offset = state.getOffset(position);
                        for (var part : parts) {
                            for (int face = 0; face <= FACES.length; face++) {
                                for (var quad : part.getQuads(face < FACES.length ? FACES[face] : null)) {
                                    var material = quad.materialInfo();
                                    if (material.layer() == ChunkSectionLayer.TRANSLUCENT) {
                                        continue;
                                    }
                                    int tint = material.isTinted()
                                        ? client.getBlockColors().getTintSource(state, material.tintIndex())
                                            .colorInWorld(state, level, position)
                                        : 0xffffffff;
                                    if (cursor >= MAX_QUADS) {
                                        throw new IllegalStateException("Terrain section exceeds the quad limit");
                                    }
                                    writeQuad(quads, (long) cursor++ * QUAD_SIZE, quad, face, tint, offset);
                                }
                            }
                        }
                    }
                    int count = cursor - first;
                    if (count > 0xffff) {
                        throw new IllegalStateException("Terrain cell exceeds the quad limit");
                    }
                    long cell = ((y + 1L) * HALO_EDGE * HALO_EDGE + (z + 1L) * HALO_EDGE + x + 1L) * CELL_SIZE;
                    cells.set(JAVA_INT, cell, first);
                    cells.set(JAVA_SHORT, cell + 4, (short) count);
                    cells.set(JAVA_BYTE, cell + 6, (byte) light);
                    cells.set(JAVA_BYTE, cell + 7, (byte) (state.isSolidRender() ? 63 : 0));
                }
            }
        }
        return cursor;
    }

    private static void writeQuad(MemorySegment data, long start, BakedQuad quad, int face, int tint,
                                  net.minecraft.world.phys.Vec3 offset) {
        for (int index = 0; index < 4; index++) {
            long vertex = start + 20L * index;
            var p = quad.position(index);
            long uv = quad.packedUV(index);
            data.set(JAVA_FLOAT, vertex, p.x() + (float) offset.x());
            data.set(JAVA_FLOAT, vertex + 4, p.y() + (float) offset.y());
            data.set(JAVA_FLOAT, vertex + 8, p.z() + (float) offset.z());
            data.set(JAVA_FLOAT, vertex + 12, UVPair.unpackU(uv));
            data.set(JAVA_FLOAT, vertex + 16, UVPair.unpackV(uv));
        }
        data.set(JAVA_INT, start + 80, tint);
        data.set(JAVA_BYTE, start + 84, (byte) (quad.materialInfo().layer() == ChunkSectionLayer.CUTOUT ? 1 : 0));
        data.set(JAVA_BYTE, start + 85, (byte) face);
        data.set(JAVA_SHORT, start + 86, (short) 0);
    }

    private static MethodHandle bind(SymbolLookup symbols, String name, FunctionDescriptor descriptor) {
        return Linker.nativeLinker().downcallHandle(symbols.findOrThrow(name), descriptor);
    }
}
