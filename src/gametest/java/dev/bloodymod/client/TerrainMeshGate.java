package dev.bloodymod.client;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public final class TerrainMeshGate implements AutoCloseable {
    private static volatile TerrainMeshGate active;
    private final CountDownLatch first = new CountDownLatch(1);
    private final CountDownLatch second = new CountDownLatch(1);
    volatile int arrived;

    TerrainMeshGate() {
        active = this;
    }

    void releaseFirst() {
        first.countDown();
    }

    public static void pause(int x, int y, int z) {
        var gate = active;
        if (gate == null || x != TerrainUploadFault.X || y != TerrainUploadFault.Y || z != TerrainUploadFault.Z) {
            return;
        }
        int attempt = ++gate.arrived;
        if (attempt > 2) {
            return;
        }
        try {
            if (!(attempt == 1 ? gate.first : gate.second).await(20, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting to release the terrain mesh fixture");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Terrain mesh fixture interrupted", interrupted);
        }
    }

    @Override
    public void close() {
        active = null;
        first.countDown();
        second.countDown();
    }
}
