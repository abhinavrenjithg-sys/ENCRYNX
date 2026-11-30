package com.encrynx.app.mesh;

/**
 * Battery policy for the BLE mesh (Phase 1). Pure Java so it can be unit-tested.
 *
 * <p>The mesh used to scan continuously in balanced mode and announce every 20 seconds, even with
 * the app in the background and nothing happening. Now it works at three levels:</p>
 * <ul>
 *   <li><b>Active</b> — an ENCRYNX screen is open: balanced scanning, announce every 20 s.</li>
 *   <li><b>Background, recently busy</b> — a message or a new peer in the last 2 minutes:
 *       low-power scanning (continuous), announce every 20 s.</li>
 *   <li><b>Background, idle</b> — low-power scanning in a 10 s on / 20 s off cycle,
 *       announce every 60 s.</li>
 * </ul>
 * Announcements are skipped entirely while there are no links, because nobody would receive them.
 */
public final class MeshPowerPolicy {

    public static final long ANNOUNCE_ACTIVE_MS = 20_000;
    public static final long ANNOUNCE_IDLE_MS = 60_000;
    /** How long after the last message or new peer the mesh stays in "recently busy" mode. */
    public static final long BUSY_WINDOW_MS = 2 * 60_000;
    public static final long SCAN_ON_MS = 10_000;
    public static final long SCAN_OFF_MS = 20_000;

    public enum Level { ACTIVE, BACKGROUND_BUSY, BACKGROUND_IDLE }

    public enum ScanMode { BALANCED, LOW_POWER }

    public static final class Plan {
        public final Level level;
        public final ScanMode scanMode;
        public final boolean dutyCycleScan;
        public final long announceIntervalMs;

        Plan(Level level, ScanMode scanMode, boolean dutyCycleScan, long announceIntervalMs) {
            this.level = level;
            this.scanMode = scanMode;
            this.dutyCycleScan = dutyCycleScan;
            this.announceIntervalMs = announceIntervalMs;
        }
    }

    private MeshPowerPolicy() {
    }

    public static Plan plan(boolean foreground, long nowMs, long lastActivityMs) {
        if (foreground) {
            return new Plan(Level.ACTIVE, ScanMode.BALANCED, false, ANNOUNCE_ACTIVE_MS);
        }
        if (lastActivityMs > 0 && nowMs - lastActivityMs <= BUSY_WINDOW_MS) {
            return new Plan(Level.BACKGROUND_BUSY, ScanMode.LOW_POWER, false, ANNOUNCE_ACTIVE_MS);
        }
        return new Plan(Level.BACKGROUND_IDLE, ScanMode.LOW_POWER, true, ANNOUNCE_IDLE_MS);
    }

    /** Whether the scanner should be on at this moment of a duty cycle that started at cycleStartMs. */
    public static boolean scanOnInCycle(long nowMs, long cycleStartMs) {
        long t = Math.max(0, nowMs - cycleStartMs) % (SCAN_ON_MS + SCAN_OFF_MS);
        return t < SCAN_ON_MS;
    }

    public static boolean shouldAnnounce(int linkCount) {
        return linkCount > 0;
    }
}
