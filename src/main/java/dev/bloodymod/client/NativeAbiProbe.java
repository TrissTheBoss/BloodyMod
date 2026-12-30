package dev.bloodymod.client;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;

import static java.lang.foreign.MemoryLayout.PathElement.groupElement;
import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

final class NativeAbiProbe {
    private static final int ABI_VERSION = 1;
    private static final int BAD_INPUT = 1;
    private static final int BAD_HANDLE = 2;
    private static final MemoryLayout FRAME = MemoryLayout.structLayout(
        JAVA_INT.withName("size"),
        JAVA_INT.withName("version"),
        JAVA_LONG.withName("sequence"),
        JAVA_INT.withName("width"),
        JAVA_INT.withName("height")
    );

    private NativeAbiProbe() {}

    static void run(Path dll, int width, int height) throws Exception {
        verifyFrameLayout();
        try (Arena arena = Arena.ofConfined()) {
            // Blood registers Windows thread-exit callbacks whose code lives in this DLL.
            NativeAbiProbe.runInArena(SymbolLookup.libraryLookup(dll.toAbsolutePath(), Arena.global()), arena, width, height);
        } catch (Error error) {
            throw error;
        } catch (Throwable failure) {
            throw new IllegalStateException("Blood ABI verification failed", failure);
        }
    }

    private static void runInArena(SymbolLookup symbols, Arena arena, int width, int height) throws Throwable {
        MethodHandle enter = bind(symbols, "blood_thread_enter", FunctionDescriptor.of(JAVA_INT));
        MethodHandle leave = bind(symbols, "blood_thread_leave", FunctionDescriptor.ofVoid());
        MethodHandle trap = bind(symbols, "blood_last_trap_code", FunctionDescriptor.of(JAVA_INT));
        MethodHandle version = bind(symbols, "bloodymod_abi_version", FunctionDescriptor.of(JAVA_INT));
        MethodHandle create = bind(symbols, "bloodymod_create", FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS));
        MethodHandle submit = bind(symbols, "bloodymod_submit", FunctionDescriptor.of(JAVA_INT, JAVA_LONG, ADDRESS));
        MethodHandle destroy = bind(symbols, "bloodymod_destroy", FunctionDescriptor.of(JAVA_INT, JAVA_LONG));
        MethodHandle probeTrap = bind(symbols, "bloodymod_probe_trap", FunctionDescriptor.of(JAVA_INT, JAVA_INT));

        int entered = (int) enter.invokeExact();
        require(entered == 0, "Blood thread registration failed");
        try {
            requireResult((int) version.invokeExact(), trap, ABI_VERSION, "ABI version");
            var handleOut = arena.allocate(JAVA_LONG);
            requireResult((int) create.invokeExact(ABI_VERSION + 1, handleOut), trap, BAD_INPUT, "unsupported version");
            require(handleOut.get(JAVA_LONG, 0) == 0L, "Rejected creation returned a handle");
            requireResult((int) create.invokeExact(ABI_VERSION, handleOut), trap, 0, "create");
            long handle = handleOut.get(JAVA_LONG, 0);
            require(handle != 0L, "Creation returned an empty handle");
            try {
                var frame = arena.allocate(FRAME);
                frame.set(JAVA_INT, FRAME.byteOffset(groupElement("size")), (int) FRAME.byteSize());
                frame.set(JAVA_INT, FRAME.byteOffset(groupElement("version")), ABI_VERSION);
                frame.set(JAVA_LONG, FRAME.byteOffset(groupElement("sequence")), 1L);
                frame.set(JAVA_INT, FRAME.byteOffset(groupElement("width")), width);
                frame.set(JAVA_INT, FRAME.byteOffset(groupElement("height")), height);
                requireResult((int) submit.invokeExact(handle, frame), trap, 0, "submit frame");
                requireResult((int) submit.invokeExact(handle, frame), trap, BAD_INPUT, "duplicate frame");
                int sentinel = (int) probeTrap.invokeExact(0);
                int trapCode = (int) trap.invokeExact();
                require(sentinel == 0 && trapCode != 0, "Missing trap for division by zero");
                requireResult((int) probeTrap.invokeExact(2), trap, 0, "valid zero result after trap");
            } finally {
                requireResult((int) destroy.invokeExact(handle), trap, 0, "destroy");
            }
            requireResult((int) destroy.invokeExact(handle), trap, BAD_HANDLE, "stale handle");
        } finally {
            leave.invokeExact();
        }
    }

    private static MethodHandle bind(SymbolLookup symbols, String name, FunctionDescriptor descriptor) {
        return Linker.nativeLinker().downcallHandle(symbols.findOrThrow(name), descriptor);
    }

    private static void requireResult(int result, MethodHandle trap, int expected, String operation) throws Throwable {
        int trapCode = (int) trap.invokeExact();
        require(trapCode == 0 && result == expected, operation + " returned " + result + ", trap " + trapCode);
    }

    private static void verifyFrameLayout() {
        require(FRAME.byteSize() == 24 && FRAME.byteAlignment() == 8
            && FRAME.byteOffset(groupElement("size")) == 0
            && FRAME.byteOffset(groupElement("version")) == 4
            && FRAME.byteOffset(groupElement("sequence")) == 8
            && FRAME.byteOffset(groupElement("width")) == 16
            && FRAME.byteOffset(groupElement("height")) == 20, "Frame layout differs from generated C ABI");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException(message);
        }
    }
}
