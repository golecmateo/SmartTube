package com.liskovsoft.smartyoutubetv2.common.misc;

/**
 * #5941 / #6009 / #5548: Control-theory live-edge drift catch-up controller (Media3-inspired).
 * Smoothly nudges playback speed to 1.04x-1.08x when a Wi-Fi hiccup leaves a live stream 3s-25s
 * behind the live edge (never touching intentional DVR rewinds > 30s), returning cleanly to 1.00x
 * once back inside the target live window. Zero hard seeks, zero codec flushes, zero rubber-banding.
 */
public final class LiveEdgeCatchupController {
    private static final long MIN_TARGET_OFFSET_MS = 4_000L;
    private static final long MAX_TARGET_OFFSET_MS = 12_000L;
    private static final long CATCHUP_DEADBAND_MS = 2_500L;
    private static final long DVR_REWIND_GUARD_MS = 30_000L;
    private static final float MAX_CATCHUP_SPEED = 1.08f;

    private long mTargetLiveOffsetMs = MIN_TARGET_OFFSET_MS;
    private boolean mCatchupActive;

    public void reset() {
        mTargetLiveOffsetMs = MIN_TARGET_OFFSET_MS;
        mCatchupActive = false;
    }

    /** Adaptively raise target live offset by +1.5s (up to 12s) on live rebuffer stalls (#6009). */
    public void onLiveStall() {
        mTargetLiveOffsetMs = Math.min(MAX_TARGET_OFFSET_MS, mTargetLiveOffsetMs + 1_500L);
    }

    public long getTargetLiveOffsetMs() {
        return mTargetLiveOffsetMs;
    }

    /**
     * Computes the desired live playback speed given current lag behind live edge and user's base speed.
     * Only operates when user's base speed is ~1.0x and lag is within [target+2.5s, 30s].
     */
    public float computePlaybackSpeed(long liveLagMs, float userBaseSpeed) {
        if (Math.abs(userBaseSpeed - 1.0f) > 0.02f || liveLagMs < 0L || liveLagMs > DVR_REWIND_GUARD_MS) {
            mCatchupActive = false;
            return userBaseSpeed;
        }
        long excessMs = liveLagMs - mTargetLiveOffsetMs;
        if (excessMs > CATCHUP_DEADBAND_MS) {
            mCatchupActive = true;
            // Proportional nudge: +0.01x per 3s excess, clamped to [1.04x, 1.08x] (visually imperceptible).
            float boost = Math.min(MAX_CATCHUP_SPEED - 1.0f, Math.max(0.04f, (excessMs / 3_000f) * 0.01f));
            return 1.0f + boost;
        }
        if (mCatchupActive && excessMs > 500L) {
            return 1.04f; // Smooth hysteresis back into target window
        }
        mCatchupActive = false;
        return 1.0f;
    }
}
