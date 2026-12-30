package dev.bloodymod.client;

import java.io.BufferedWriter;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import static java.lang.foreign.ValueLayout.JAVA_LONG;

final class BloodFrameProfile implements AutoCloseable {
    private static final int NATIVE_FIELDS = 9;
    private final Arena arena = Arena.ofConfined();
    final MemorySegment nativeSample = arena.allocate(NATIVE_FIELDS * 8L, 8);
    private final BufferedWriter writer;
    private long previous;
    private String phase = "unlabeled";
    long frames;
    long extractNs;
    long sectionCallNs;
    int rebuilt;

    BloodFrameProfile(Path output) throws IOException {
        try {
            writer = Files.newBufferedWriter(output, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            try {
                writer.write("phase,interval_ns,extract_ns,section_call_ns,rebuilt,mesh_ns,upload_ns,"
                    + "acquire_ns,setup_ns,record_ns,submit_ns,idle_ns,present_ns,slot_wait_ns\n");
            } catch (IOException failure) {
                writer.close();
                throw failure;
            }
        } catch (IOException | RuntimeException failure) {
            arena.close();
            throw failure;
        }
    }

    void phase(String value) {
        phase = value;
        previous = 0;
        frames = 0;
    }

    void record(boolean presented, long now) throws IOException {
        if (presented && previous != 0) {
            var line = new StringBuilder(160).append(phase).append(',').append(now - previous)
                .append(',').append(extractNs).append(',').append(sectionCallNs).append(',').append(rebuilt);
            for (int field = 0; field < NATIVE_FIELDS; field++) {
                line.append(',').append(nativeSample.getAtIndex(JAVA_LONG, field));
            }
            writer.write(line.append('\n').toString());
            frames++;
        }
        previous = presented ? now : 0;
        extractNs = 0;
        sectionCallNs = 0;
        rebuilt = 0;
    }

    @Override
    public void close() throws IOException {
        try {
            writer.close();
        } finally {
            arena.close();
        }
    }
}
