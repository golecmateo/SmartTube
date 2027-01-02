package app.magora.sharedutils.helpers;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Lock-free cross-module gate indicating whether fullscreen media playback is active.
 * Background jobs (e.g. WorkManager channel syncs, #6234) check this gate to defer
 * SQLite/network/JSON work until playback ends, avoiding CPU/GC contention during decode.
 */
public final class PlaybackQuiescenceGate {
    private static final AtomicBoolean sPlaybackActive = new AtomicBoolean(false);

    private PlaybackQuiescenceGate() {
    }

    public static void setPlaybackActive(boolean active) {
        sPlaybackActive.set(active);
    }

    public static boolean isPlaybackActive() {
        return sPlaybackActive.get();
    }
}
