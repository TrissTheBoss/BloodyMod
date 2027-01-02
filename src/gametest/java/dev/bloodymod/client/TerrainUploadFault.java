package dev.bloodymod.client;

public final class TerrainUploadFault {
    static final int X = -16;
    static final int Y = 80;
    static final int Z = 0;
    static int attempts;
    static long firstRetryIntervalNs;
    private static boolean active;
    private static long firstAttemptNs;

    private TerrainUploadFault() {}

    static void arm() {
        attempts = 0;
        firstRetryIntervalNs = 0;
        active = true;
    }

    static void disarm() {
        active = false;
    }

    public static boolean defer(int x, int y, int z) {
        if (!active || x != X || y != Y || z != Z) {
            return false;
        }
        attempts++;
        if (attempts == 1) {
            firstAttemptNs = System.nanoTime();
        } else if (attempts == 2) {
            firstRetryIntervalNs = System.nanoTime() - firstAttemptNs;
        }
        return true;
    }
}
