package dev.bloodymod.client;

import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.Arrays;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_FLOAT;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_SHORT;

final class TerrainSectionSnapshot {
    private static final int HALO_EDGE = 18;
    private static final int HALO_CHUNKS = 3;
    private static final int CACHED_TINT_INDICES = 8;
    static final int CELL_COUNT = HALO_EDGE * HALO_EDGE * HALO_EDGE;
    static final int CELL_SIZE = 8;
    static final int QUAD_SIZE = 88;
    static final int MAX_QUADS = 65536;
    private static final Direction[] FACES = {
        Direction.DOWN, Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST
    };

    private final LevelChunk[] chunks = new LevelChunk[HALO_CHUNKS * HALO_CHUNKS];
    private final BlockPos.MutableBlockPos position = new BlockPos.MutableBlockPos();
    private final RandomSource random = RandomSource.create();
    private final ArrayList<BlockStateModelPart> parts = new ArrayList<>();
    private final int[] blockTints = new int[CACHED_TINT_INDICES];

    static boolean hasHalo(ClientLevel level, int sectionX, int sectionZ) {
        for (int z = sectionZ - 1; z <= sectionZ + 1; z++) {
            for (int x = sectionX - 1; x <= sectionX + 1; x++) {
                if (level.getChunk(x, z, ChunkStatus.FULL, false) == null) {
                    return false;
                }
            }
        }
        return true;
    }

    int extract(Minecraft client, int sectionX, int sectionY, int sectionZ,
                MemorySegment cells, MemorySegment quads) {
        var level = client.level;
        int firstX = SectionPos.blockToSectionCoord(sectionX - 1);
        int lastX = SectionPos.blockToSectionCoord(sectionX + 16);
        int firstZ = SectionPos.blockToSectionCoord(sectionZ - 1);
        int lastZ = SectionPos.blockToSectionCoord(sectionZ + 16);
        try {
            for (int z = firstZ; z <= lastZ; z++) {
                for (int x = firstX; x <= lastX; x++) {
                    if (!(level.getChunk(x, z, ChunkStatus.FULL, false) instanceof LevelChunk chunk)) {
                        return -1;
                    }
                    chunks[(z - firstZ) * HALO_CHUNKS + x - firstX] = chunk;
                }
            }
            return writeSnapshot(client, sectionX, sectionY, sectionZ, firstX, firstZ, cells, quads);
        } finally {
            Arrays.fill(chunks, null);
            parts.clear();
        }
    }

    private int writeSnapshot(Minecraft client, int sectionX, int sectionY, int sectionZ,
                              int firstChunkX, int firstChunkZ, MemorySegment cells, MemorySegment quads) {
        var level = client.level;
        var models = client.getModelManager().getBlockStateModelSet();
        var colors = client.getBlockColors();
        int cursor = 0;
        for (int y = -1; y <= 16; y++) {
            for (int z = -1; z <= 16; z++) {
                int worldZ = sectionZ + z;
                int row = (SectionPos.blockToSectionCoord(worldZ) - firstChunkZ) * HALO_CHUNKS;
                for (int x = -1; x <= 16; x++) {
                    int worldX = sectionX + x;
                    position.set(worldX, sectionY + y, worldZ);
                    var chunk = chunks[row + SectionPos.blockToSectionCoord(worldX) - firstChunkX];
                    // Match Level's bounds behavior when reading directly from the preflighted chunk.
                    var state = level.isInValidBounds(position)
                        ? chunk.getBlockState(position) : Blocks.VOID_AIR.defaultBlockState();
                    int light = level.getBrightness(LightLayer.BLOCK, position)
                        | level.getBrightness(LightLayer.SKY, position) << 4;
                    int first = cursor;
                    if (x >= 0 && x < 16 && y >= 0 && y < 16 && z >= 0 && z < 16
                        && state.getRenderShape() == RenderShape.MODEL) {
                        parts.clear();
                        random.setSeed(state.getSeed(position));
                        models.get(state).collectParts(random, parts);
                        var offset = state.getOffset(position);
                        // Tint sources can read the world at this block position.
                        int cachedTints = 0;
                        for (var part : parts) {
                            for (int face = 0; face <= FACES.length; face++) {
                                for (var quad : part.getQuads(face < FACES.length ? FACES[face] : null)) {
                                    var material = quad.materialInfo();
                                    if (material.layer() == ChunkSectionLayer.TRANSLUCENT) {
                                        continue;
                                    }
                                    int tint = 0xffffffff;
                                    if (material.isTinted()) {
                                        int index = material.tintIndex();
                                        if (index < 0 || index >= CACHED_TINT_INDICES) {
                                            tint = colors.getTintSource(state, index).colorInWorld(state, level, position);
                                        } else {
                                            int bit = 1 << index;
                                            if ((cachedTints & bit) == 0) {
                                                blockTints[index] = colors.getTintSource(state, index)
                                                    .colorInWorld(state, level, position);
                                                cachedTints |= bit;
                                            }
                                            tint = blockTints[index];
                                        }
                                    }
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

}
