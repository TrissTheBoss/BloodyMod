package dev.bloodymod.client;

import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.GpuFence;
import com.mojang.renderpearl.api.device.GpuSurface;
import com.mojang.renderpearl.api.device.SurfaceException;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import org.lwjgl.sdl.SDLProperties;
import org.lwjgl.sdl.SDLVideo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_DOUBLE;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

public final class BloodSurface implements GpuSurface {
    private static final Logger LOGGER = LoggerFactory.getLogger("BloodyMod");
    private static final int SUCCESS = 0;
    private static final int RECONFIGURE = 1;
    private static final int TERRAIN_UPLOAD_DEFERRED = 4;
    private static final boolean DRAIN_HOST_FOR_TIMING = Boolean.getBoolean("bloodymod.terrainPassFixture")
        && "1".equals(System.getenv("BLOODYMOD_BENCHMARK_DRAIN_HOST"));
    private final Runnable stopClient;
    private final MethodHandle threadEnter;
    private final MethodHandle threadLeave;
    private final MethodHandle trap;
    private final MethodHandle create;
    private final MethodHandle resize;
    private final MethodHandle present;
    private final MethodHandle destroy;
    private final MethodHandle uploadAtlas;
    private final MethodHandle uploadSection;
    private final MethodHandle buildMesh;
    private final MethodHandle uploadMesh;
    private final MethodHandle discardMesh;
    private final MethodHandle uploadCamera;
    private final MethodHandle clearTerrain;
    private final MethodHandle retainTerrain;
    private final MethodHandle terrainLimits;
    private final MethodHandle sectionGeneration;
    private final MethodHandle terrainTiming;
    private final boolean detailedTerrainTiming;
    private final MethodHandle profileCall;
    private final MethodHandle resourceProfileCall;
    private final MethodHandle bufferProfileCall;
    private final MethodHandle profileGpuCall;
    private BloodFrameProfile profile;
    private boolean profileGpuUnavailable;
    private long timingRevision;
    private long timingCandidate;
    private long timingCandidateSince;
    private BloodTerrain terrain;
    private long token;
    private Configuration configuration;
    private boolean registered;
    private boolean acquired;
    private boolean suboptimal;
    private boolean presented;
    private boolean failed;

    private BloodSurface(Path dll, Runnable stopClient) {
        this.stopClient = stopClient;
        // Blood registers Windows thread-exit callbacks whose code lives in this DLL.
        SymbolLookup exports = SymbolLookup.libraryLookup(dll.toAbsolutePath(), Arena.global());
        threadEnter = bind(exports, "bloody_surface_thread_enter", FunctionDescriptor.of(JAVA_INT));
        threadLeave = bind(exports, "bloody_surface_thread_leave", FunctionDescriptor.ofVoid());
        trap = bind(exports, "bloody_surface_last_trap_code", FunctionDescriptor.of(JAVA_INT));
        create = bind(exports, "bloodymod_surface_create",
            FunctionDescriptor.of(JAVA_INT, JAVA_LONG, JAVA_LONG, ADDRESS, JAVA_LONG, ADDRESS));
        resize = bind(exports, "bloodymod_surface_resize", FunctionDescriptor.of(JAVA_INT, JAVA_LONG, JAVA_INT, JAVA_INT));
        present = bind(exports, "bloodymod_surface_present", FunctionDescriptor.of(JAVA_INT, JAVA_LONG));
        destroy = bind(exports, "bloodymod_surface_destroy", FunctionDescriptor.of(JAVA_INT, JAVA_LONG));
        uploadAtlas = bind(exports, "bloodymod_terrain_atlas_upload",
            FunctionDescriptor.of(JAVA_INT, JAVA_LONG, JAVA_INT, JAVA_INT, ADDRESS, JAVA_LONG));
        uploadSection = bind(exports, "bloodymod_terrain_section_upload",
            FunctionDescriptor.of(JAVA_INT, JAVA_LONG, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS, JAVA_LONG, ADDRESS, JAVA_LONG));
        boolean asyncMeshing = "worker".equals(System.getenv("BLOODYMOD_TERRAIN_MESHING"))
            && exports.find("bloodymod_terrain_mesh_build").isPresent();
        buildMesh = asyncMeshing ? bind(exports, "bloodymod_terrain_mesh_build",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_LONG, ADDRESS, JAVA_LONG, ADDRESS)) : null;
        uploadMesh = asyncMeshing ? bind(exports, "bloodymod_terrain_mesh_upload",
            FunctionDescriptor.of(JAVA_INT, JAVA_LONG, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_LONG)) : null;
        discardMesh = asyncMeshing ? bind(exports, "bloodymod_terrain_mesh_discard",
            FunctionDescriptor.of(JAVA_INT, JAVA_LONG)) : null;
        uploadCamera = bind(exports, "bloodymod_terrain_camera",
            FunctionDescriptor.of(JAVA_INT, JAVA_LONG, JAVA_DOUBLE, JAVA_DOUBLE, JAVA_DOUBLE, ADDRESS, JAVA_LONG));
        clearTerrain = bind(exports, "bloodymod_terrain_clear", FunctionDescriptor.of(JAVA_INT, JAVA_LONG));
        retainTerrain = bind(exports, "bloodymod_terrain_retain",
            FunctionDescriptor.of(JAVA_INT, JAVA_LONG, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS));
        terrainLimits = "1".equals(System.getenv("BLOODYMOD_TERRAIN")) ? bind(exports, "bloodymod_terrain_limits",
            FunctionDescriptor.of(JAVA_INT, JAVA_LONG, ADDRESS)) : null;
        boolean testSectionGenerations = "1".equals(System.getenv("BLOODYMOD_TEST_STREAMING"))
            || "1".equals(System.getenv("BLOODYMOD_TEST_MEMORY_PRESSURE"));
        sectionGeneration = testSectionGenerations ? bind(exports,
            "bloodymod_terrain_section_generation",
            FunctionDescriptor.of(JAVA_INT, JAVA_LONG, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS)) : null;
        detailedTerrainTiming = TerrainPassBenchmark.bloodEnabled() && exports.find("bloodymod_terrain_draw_sample").isPresent();
        terrainTiming = TerrainPassBenchmark.bloodEnabled() ? bind(exports,
            detailedTerrainTiming ? "bloodymod_terrain_draw_sample" : "bloodymod_terrain_workload",
            FunctionDescriptor.of(JAVA_INT, JAVA_LONG, JAVA_LONG, JAVA_LONG, ADDRESS)) : null;
        profileCall = System.getenv("BLOODYMOD_FRAME_PROFILE") == null ? null : bind(exports,
            "bloodymod_frame_profile", FunctionDescriptor.of(JAVA_INT, JAVA_LONG, ADDRESS));
        resourceProfileCall = profileCall == null ? null : bind(exports, "bloodymod_frame_resources",
            FunctionDescriptor.of(JAVA_INT, JAVA_LONG, ADDRESS));
        bufferProfileCall = profileCall == null || exports.find("bloodymod_terrain_buffer_profile").isEmpty() ? null
            : bind(exports, "bloodymod_terrain_buffer_profile", FunctionDescriptor.of(JAVA_INT, JAVA_LONG, ADDRESS));
        profileGpuCall = profileCall == null || terrainTiming != null ? null : bind(exports, "bloodymod_terrain_draw_sample",
            FunctionDescriptor.of(JAVA_INT, JAVA_LONG, JAVA_LONG, JAVA_LONG, ADDRESS));
    }

    public static GpuSurface tryOpen(Window window, Runnable stopClient) {
        String dll = System.getenv("BLOODYMOD_SURFACE_DLL");
        if (dll == null || dll.isBlank()) {
            return null;
        }
        String shaderPath = System.getenv("BLOODYMOD_SHADERC_DLL");
        if (shaderPath == null || shaderPath.isBlank()) {
            LOGGER.warn("Blood surface requested. Set BLOODYMOD_SHADERC_DLL to the local shaderc DLL.");
            return null;
        }
        BloodSurface surface = null;
        try {
            surface = new BloodSurface(Path.of(dll), stopClient);
            surface.open(window, Path.of(shaderPath).toAbsolutePath().toString());
            if (surface.profileCall != null) {
                surface.profile = new BloodFrameProfile(Path.of(System.getenv("BLOODYMOD_FRAME_PROFILE")));
                surface.readFrameProfile();
            }
            if (surface.terrainLimits != null) {
                surface.terrain = surface.openTerrain();
            }
            LOGGER.info("Blood owns Minecraft window presentation");
            return surface;
        } catch (Throwable failure) {
            if (surface != null) {
                surface.close();
            }
            LOGGER.warn("Blood surface startup failed. Using Minecraft presentation.", failure);
            return null;
        }
    }

    private BloodTerrain openTerrain() throws Throwable {
        try (var scratch = Arena.ofConfined()) {
            var output = scratch.allocate(4L * Integer.BYTES, Integer.BYTES);
            int status = checked((int) terrainLimits.invokeExact(token, output), "terrain limits");
            if (status != SUCCESS) {
                throw new IllegalStateException("Blood terrain limits returned " + status);
            }
            return new BloodTerrain(this, buildMesh != null, output.getAtIndex(JAVA_INT, 0), output.getAtIndex(JAVA_INT, 1),
                output.getAtIndex(JAVA_INT, 2), output.getAtIndex(JAVA_INT, 3));
        }
    }

    private void open(Window window, String shaderPath) throws Throwable {
        int properties = SDLVideo.SDL_GetWindowProperties(window.handle());
        long hwnd = SDLProperties.SDL_GetPointerProperty(properties, SDLVideo.SDL_PROP_WINDOW_WIN32_HWND_POINTER, 0);
        long instance = SDLProperties.SDL_GetPointerProperty(properties, SDLVideo.SDL_PROP_WINDOW_WIN32_INSTANCE_POINTER, 0);
        if (hwnd == 0 || instance == 0 || !StandardCharsets.US_ASCII.newEncoder().canEncode(shaderPath)) {
            throw new IllegalStateException("The Blood surface requires Win32 handles and an ASCII shaderc path");
        }
        byte[] path = shaderPath.getBytes(StandardCharsets.US_ASCII);
        if (path.length > 4096) {
            throw new IllegalStateException("Shaderc path exceeds the Blood ABI limit");
        }
        if ((int) threadEnter.invokeExact() != 0) {
            throw new IllegalStateException("Blood surface thread registration failed");
        }
        registered = true;
        try (Arena scratch = Arena.ofConfined()) {
            var bytes = scratch.allocateFrom(JAVA_BYTE, path);
            var output = scratch.allocate(JAVA_LONG);
            int status = checked((int) create.invokeExact(hwnd, instance, bytes, (long) path.length, output), "create");
            if (status != SUCCESS) {
                throw new IllegalStateException("Blood surface creation returned " + status);
            }
            token = output.get(JAVA_LONG, 0);
        }
        var size = window.queryFramebufferSize();
        applyConfiguration(new Configuration(size.width(), size.height(), PresentMode.FIFO));
    }

    @Override public boolean isDXGI() { return false; }
    @Override public Collection<PresentMode> supportedPresentModes() { return List.of(PresentMode.FIFO); }
    @Override public Optional<Configuration> currentConfiguration() { return Optional.ofNullable(configuration); }
    @Override public boolean isSuboptimal() { return suboptimal; }
    @Override public boolean isAcquired() { return acquired; }

    void uploadTerrainAtlas(int width, int height, MemorySegment pixels) {
        try {
            int status = checked((int) uploadAtlas.invokeExact(token, width, height, pixels, pixels.byteSize()), "atlas upload");
            if (status != SUCCESS) {
                throw new IllegalStateException("Blood atlas upload returned " + status);
            }
        } catch (Throwable failure) {
            throw new IllegalStateException("Blood could not upload the block atlas", failure);
        }
    }

    public void updateTerrain(Minecraft client) {
        if (terrain != null && !failed) {
            try {
                terrain.update(client);
            } catch (RuntimeException failure) {
                fail(failure);
            }
        }
    }

    long terrainReadyRevision() {
        return terrain == null || failed ? 0 : terrain.readyRevision();
    }

    int lastRetainedTerrainSections() {
        return terrain == null ? 0 : terrain.lastRetained();
    }

    BloodFrameProfile frameProfile() {
        return profile;
    }

    private void readFrameProfile() throws Throwable {
        int status = checked((int) profileCall.invokeExact(token, profile.nativeSample), "frame profile");
        if (status != SUCCESS) {
            throw new IllegalStateException("Blood frame profile returned " + status);
        }
        int resourceStatus = checked((int) resourceProfileCall.invokeExact(token, profile.resources), "frame resources");
        if (resourceStatus != SUCCESS) {
            throw new IllegalStateException("Blood frame resources returned " + resourceStatus);
        }
        if (bufferProfileCall != null) {
            int bufferStatus = checked((int) bufferProfileCall.invokeExact(token, profile.buffers), "terrain buffers");
            if (bufferStatus != SUCCESS) {
                throw new IllegalStateException("Blood terrain buffer profile returned " + bufferStatus);
            }
        }
    }

    public void markTerrainDirty(int x, int y, int z) {
        if (terrain != null && !failed) {
            terrain.markDirty(x, y, z);
        }
    }

    boolean uploadTerrainSection(int x, int y, int z, MemorySegment cells, MemorySegment quads, long count) {
        try {
            long start = profile == null ? 0 : System.nanoTime();
            int status = callTerrainSectionUpload(x, y, z, cells, quads, count);
            return terrainUploadResult(status, start);
        } catch (Throwable failure) {
            throw new IllegalStateException("Blood could not upload a terrain section", failure);
        }
    }

    private boolean terrainUploadResult(int status, long start) {
        if (profile != null) {
            profile.sectionCallNs += System.nanoTime() - start;
        }
        if (status == TERRAIN_UPLOAD_DEFERRED) {
            return false;
        }
        if (status != SUCCESS) {
            throw new IllegalStateException("Blood section upload returned " + status);
        }
        if (profile != null) {
            profile.rebuilt++;
        }
        return true;
    }

    record BuiltMesh(long token, long bytes, long elapsedNs) {}

    BuiltMesh buildTerrainMesh(int x, int y, int z, MemorySegment cells, MemorySegment quads, long count) {
        long start = System.nanoTime();
        try (var scratch = Arena.ofConfined()) {
            if ((int) threadEnter.invokeExact() != SUCCESS) {
                throw new IllegalStateException("Blood mesh worker thread entry failed");
            }
            try {
                var output = scratch.allocate(2L * Long.BYTES, Long.BYTES);
                int status = checked((int) buildMesh.invokeExact(cells, (long) TerrainSectionSnapshot.CELL_COUNT,
                    quads, count, output), "mesh build");
                if (status != SUCCESS) {
                    throw new IllegalStateException("Blood mesh build returned " + status);
                }
                long mesh = output.get(JAVA_LONG, 0);
                if (mesh == 0) {
                    throw new IllegalStateException("Blood mesh build returned an empty handle");
                }
                return new BuiltMesh(mesh, output.getAtIndex(JAVA_LONG, 1), System.nanoTime() - start);
            } finally {
                threadLeave.invokeExact();
            }
        } catch (Throwable failure) {
            throw new IllegalStateException("Blood could not build terrain mesh at " + x + ", " + y + ", " + z, failure);
        }
    }

    boolean uploadTerrainMesh(int x, int y, int z, long mesh) {
        int status = -1;
        try {
            long start = profile == null ? 0 : System.nanoTime();
            status = callTerrainMeshUpload(x, y, z, mesh);
            return terrainUploadResult(status, start);
        } catch (Throwable failure) {
            throw new IllegalStateException("Blood could not upload a completed mesh", failure);
        } finally {
            if (status != SUCCESS) {
                discardTerrainMesh(mesh);
            }
        }
    }

    private int callTerrainMeshUpload(int x, int y, int z, long mesh) throws Throwable {
        return checked((int) uploadMesh.invokeExact(token, x, y, z, mesh), "mesh upload");
    }

    void discardTerrainMesh(long mesh) {
        try {
            int status = checked((int) discardMesh.invokeExact(mesh), "mesh discard");
            if (status != SUCCESS && status != 3) {
                throw new IllegalStateException("Blood mesh discard returned " + status);
            }
        } catch (Throwable failure) {
            throw new IllegalStateException("Blood could not discard a terrain mesh", failure);
        }
    }

    private int callTerrainSectionUpload(int x, int y, int z, MemorySegment cells, MemorySegment quads, long count)
        throws Throwable {
        return checked((int) uploadSection.invokeExact(token, x, y, z, cells,
            (long) TerrainSectionSnapshot.CELL_COUNT, quads, count), "section upload");
    }

    void uploadTerrainCamera(double x, double y, double z, MemorySegment matrices) {
        try {
            int status = checked((int) uploadCamera.invokeExact(token, x, y, z, matrices, 32L), "camera");
            if (status != SUCCESS) {
                throw new IllegalStateException("Blood camera update returned " + status);
            }
        } catch (Throwable failure) {
            throw new IllegalStateException("Blood could not update the terrain camera", failure);
        }
    }

    int retainTerrain(int x, int y, int z) {
        try (var scratch = Arena.ofConfined()) {
            var retained = scratch.allocate(JAVA_INT);
            int status = checked((int) retainTerrain.invokeExact(token, x, y, z, retained), "retain terrain");
            if (status != SUCCESS) {
                throw new IllegalStateException("Blood terrain retain returned " + status);
            }
            return retained.get(JAVA_INT, 0);
        } catch (Throwable failure) {
            throw new IllegalStateException("Blood could not retain terrain sections", failure);
        }
    }

    long terrainSectionGeneration(int x, int y, int z) {
        try (var scratch = Arena.ofConfined()) {
            var output = scratch.allocate(JAVA_LONG);
            int status = checked((int) sectionGeneration.invokeExact(token, x, y, z, output), "terrain section generation");
            if (status != SUCCESS) {
                throw new IllegalStateException("Blood section generation returned " + status);
            }
            return output.get(JAVA_LONG, 0);
        } catch (Throwable failure) {
            throw new IllegalStateException("Blood could not read terrain section generation", failure);
        }
    }

    boolean isTerrainSectionPending(int x, int y, int z) {
        return terrain != null && terrain.isSectionPending(x, y, z);
    }

    void clearTerrain() {
        try {
            int status = checked((int) clearTerrain.invokeExact(token), "clear terrain");
            if (status != SUCCESS) {
                throw new IllegalStateException("Blood terrain clear returned " + status);
            }
        } catch (Throwable failure) {
            throw new IllegalStateException("Blood could not clear terrain sections", failure);
        }
    }

    @Override
    public void configure(Configuration desired) throws SurfaceException {
        try {
            applyConfiguration(desired);
        } catch (SurfaceException retry) {
            throw retry;
        } catch (Throwable failure) {
            fail(failure);
            throw new SurfaceException(failure);
        }
    }

    private void applyConfiguration(Configuration desired) throws Throwable {
        if (timingRevision != 0 && configuration != null
            && (desired.width() != configuration.width() || desired.height() != configuration.height())) {
            TerrainPassBenchmark.invalidate("the framebuffer changed");
        }
        int status = checked((int) resize.invokeExact(token, desired.width(), desired.height()), "resize");
        if (status == RECONFIGURE) {
            if (timingRevision != 0) {
                TerrainPassBenchmark.invalidate("the surface became temporarily unavailable");
            }
            suboptimal = true;
            throw new SurfaceException("Blood swapchain needs reconfiguration");
        }
        if (status != SUCCESS) {
            throw new IllegalStateException("Blood surface resize returned " + status);
        }
        configuration = desired;
        suboptimal = false;
        LOGGER.info("Blood swapchain configured at {}x{}", desired.width(), desired.height());
    }

    @Override
    public void acquireNextTexture() throws SurfaceException {
        if (failed || configuration == null) {
            throw new SurfaceException("Blood surface is unavailable");
        }
        acquired = true;
    }

    @Override
    public void blitFromTexture(CommandEncoder encoder, GpuTextureView texture) {
        // The native probe renders its own frame in present().
    }

    @Override
    public void present() {
        acquired = false;
        try {
            long elapsedNs = 0;
            long submittedNs = 0;
            TerrainPassBenchmark.Workload workload = null;
            long revision = terrainReadyRevision();
            if (timingRevision != 0 && timingRevision != revision) {
                TerrainPassBenchmark.invalidate("terrain readiness or revision changed");
            }
            if (terrainTiming != null && TerrainPassBenchmark.bloodEnabled()
                && TerrainPassBenchmark.cameraReady() && stableTerrainForTiming(revision)) {
                timingRevision = revision;
                if (DRAIN_HOST_FOR_TIMING) {
                    // This control runs after Minecraft submits its off-screen frame.
                    var encoder = RenderSystem.getDevice().createCommandEncoder();
                    try (var fence = encoder.createFence()) {
                        encoder.submit();
                        fence.awaitCompletion(GpuFence.NO_TIMEOUT);
                    }
                }
                try (var scratch = Arena.ofConfined()) {
                    var result = scratch.allocate((detailedTerrainTiming ? 7L : 5L) * Long.BYTES, Long.BYTES);
                    int timingStatus = checked((int) terrainTiming.invokeExact(token, System.nanoTime(), revision, result),
                        "terrain timing");
                    if (timingStatus != SUCCESS) {
                        throw new IllegalStateException("Blood terrain timing returned " + timingStatus);
                    }
                    if (result.get(JAVA_LONG, Long.BYTES) == revision) {
                        submittedNs = result.get(JAVA_LONG, 0);
                        elapsedNs = result.get(JAVA_LONG, 2L * Long.BYTES);
                        long calls = result.get(JAVA_LONG, 3L * Long.BYTES);
                        long drawsOrVertices = result.get(JAVA_LONG, 4L * Long.BYTES);
                        workload = detailedTerrainTiming
                            ? new TerrainPassBenchmark.Workload(calls, drawsOrVertices, result.get(JAVA_LONG, 5L * Long.BYTES),
                                result.get(JAVA_LONG, 6L * Long.BYTES), true)
                            : new TerrainPassBenchmark.Workload(calls, calls, drawsOrVertices, drawsOrVertices, false);
                    }
                }
            }
            if (profileGpuCall != null && !profileGpuUnavailable && profile.measuresGpu()) {
                // This diagnostic samples streaming frames, including partially rebuilt terrain.
                int gpuStatus = checked((int) profileGpuCall.invokeExact(token, System.nanoTime(), 1L, profile.drawSample),
                    "profile GPU timing");
                if (gpuStatus == 2) {
                    profileGpuUnavailable = true;
                    LOGGER.info("Blood GPU profile timestamps are unavailable on this queue");
                } else if (gpuStatus != SUCCESS) {
                    throw new IllegalStateException("Blood GPU timing returned " + gpuStatus);
                }
            }
            long presentStart = profile == null ? 0 : System.nanoTime();
            int status = checked((int) present.invokeExact(token), "present");
            if (profile != null) {
                long now = System.nanoTime();
                readFrameProfile();
                profile.record(status == SUCCESS, now, now - presentStart,
                    terrain == null ? 0 : terrain.pendingSections());
            }
            if (status == RECONFIGURE) {
                if (timingRevision != 0) {
                    TerrainPassBenchmark.invalidate("the swapchain needed reconfiguration");
                }
                suboptimal = true;
            } else if (status != SUCCESS) {
                throw new IllegalStateException("Blood surface present returned " + status);
            } else if (!presented) {
                presented = true;
                LOGGER.info("Blood presented its first Minecraft window frame");
            }
            if (status == SUCCESS && elapsedNs > 0) {
                TerrainPassBenchmark.sample(elapsedNs, submittedNs, workload);
            }
        } catch (Throwable failure) {
            fail(failure);
        }
    }

    private boolean stableTerrainForTiming(long revision) {
        if (timingRevision != 0) {
            return revision == timingRevision;
        }
        long now = System.nanoTime();
        if (revision != timingCandidate) {
            timingCandidate = revision;
            timingCandidateSince = now;
        }
        return revision != 0 && now - timingCandidateSince >= 1_000_000_000L;
    }

    @Override
    public void close() {
        try {
            if (token != 0) {
                int status = checked((int) destroy.invokeExact(token), "destroy");
                token = 0;
                if (status != SUCCESS) {
                    LOGGER.error("Blood surface destroy returned {}", status);
                } else {
                    LOGGER.info("Blood surface disposed");
                }
            }
        } catch (Throwable failure) {
            LOGGER.error("Blood surface disposal failed", failure);
        } finally {
            if (profile != null) {
                try {
                    profile.close();
                } catch (java.io.IOException failure) {
                    LOGGER.error("Blood could not close the frame profile", failure);
                }
                profile = null;
            }
            if (terrain != null) {
                terrain.close();
                terrain = null;
            }
            leaveThread();
        }
    }

    private void leaveThread() {
        if (registered) {
            registered = false;
            try {
                threadLeave.invokeExact();
            } catch (Throwable failure) {
                LOGGER.error("Blood surface thread cleanup failed", failure);
            }
        }
    }

    private int checked(int status, String operation) throws Throwable {
        int code = (int) trap.invokeExact();
        if (code != 0) {
            throw new IllegalStateException("Blood surface " + operation + " trapped with code " + code);
        }
        return status;
    }

    private void fail(Throwable failure) {
        if (!failed) {
            failed = true;
            LOGGER.error("Blood presentation failed. Stopping Minecraft.", failure);
            stopClient.run();
        }
    }

    private static MethodHandle bind(SymbolLookup symbols, String name, FunctionDescriptor descriptor) {
        return Linker.nativeLinker().downcallHandle(symbols.findOrThrow(name), descriptor);
    }
}
