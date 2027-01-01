package com.liskovsoft.smartyoutubetv2.common.misc;

import android.app.Activity;
import android.view.Window;
import android.view.WindowManager;
import androidx.annotation.Nullable;

import com.liskovsoft.smartyoutubetv2.common.app.models.playback.manager.PlayerEngine;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;

/**
 * Gentle 30-second Sleep-Timer Audio Fade-Out & Screen Dimmer.
 *
 * <p>Uses 0% CPU and 0 timers whenever Sleep Timer is disabled or more than 30 s away.
 * Inside the final 30 s window, smoothly ramps volume along a perceptual quadratic curve
 * ({@code factor = (rem / 30s)^2}) and gently dims window brightness, restoring both exact
 * user volume and window brightness immediately on remote key press, pause completion, or exit.
 */
public final class SleepTimerFadeController {
    public static final long FADE_WINDOW_MS = 30_000L;
    private static final long STEP_INTERVAL_MS = 1_000L;
    private static final float MIN_BRIGHTNESS = 0.08f;

    private boolean mFading;
    private float mSavedVolume = 1.0f;
    private float mSavedBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
    private long mDeadlineMs;
    @Nullable private Runnable mStepRunnable;

    /** Pure perceptual quadratic fade factor in [0.0f, 1.0f] for the final 30 s window. */
    public static float computeFadeFactor(long remainingMs) {
        if (remainingMs <= 0L) {
            return 0.0f;
        }
        if (remainingMs >= FADE_WINDOW_MS) {
            return 1.0f;
        }
        float linear = remainingMs / (float) FADE_WINDOW_MS;
        return linear * linear;
    }

    /** Pure helper mapping fade factor [0,1] to dimmed window brightness in [MIN_BRIGHTNESS, 1.0]. */
    public static float computeTargetBrightness(float fadeFactor, float originalBrightness) {
        float base = (originalBrightness > 0f && originalBrightness <= 1f) ? originalBrightness : 0.85f;
        float clamped = fadeFactor < 0f ? 0f : (fadeFactor > 1f ? 1f : fadeFactor);
        return MIN_BRIGHTNESS + (base - MIN_BRIGHTNESS) * clamped;
    }

    public boolean isFading() {
        return mFading;
    }

    /**
     * Begins the 30-second gentle fade toward {@code deadlineEpochMs}. When the deadline elapses,
     * restores user volume + brightness cleanly and invokes {@code onComplete}.
     */
    public void startFade(
            long deadlineEpochMs,
            @Nullable PlayerEngine player,
            @Nullable Activity activity,
            @Nullable Runnable onComplete) {
        if (player == null) {
            return;
        }
        if (!mFading) {
            mFading = true;
            mSavedVolume = player.getVolume();
            if (mSavedVolume <= 0f) {
                mSavedVolume = 1.0f;
            }
            if (activity != null && activity.getWindow() != null) {
                mSavedBrightness = activity.getWindow().getAttributes().screenBrightness;
            } else {
                mSavedBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
            }
        }
        mDeadlineMs = deadlineEpochMs;
        if (mStepRunnable != null) {
            Utils.removeCallbacks(mStepRunnable);
        }
        mStepRunnable = () -> step(player, activity, onComplete);
        step(player, activity, onComplete);
    }

    private void step(
            @Nullable PlayerEngine player,
            @Nullable Activity activity,
            @Nullable Runnable onComplete) {
        if (!mFading || player == null) {
            return;
        }
        long remainingMs = mDeadlineMs - System.currentTimeMillis();
        if (remainingMs <= 0L) {
            cancelAndRestore(player, activity);
            if (onComplete != null) {
                onComplete.run();
            }
            return;
        }
        float factor = computeFadeFactor(remainingMs);
        player.setVolume(mSavedVolume * factor);
        applyWindowBrightness(activity, computeTargetBrightness(factor, mSavedBrightness));
        if (mStepRunnable != null) {
            Utils.postDelayed(mStepRunnable, Math.min(STEP_INTERVAL_MS, remainingMs));
        }
    }

    /** Immediately aborts an active fade and restores original volume + window brightness. */
    public void cancelAndRestore(@Nullable PlayerEngine player, @Nullable Activity activity) {
        if (mStepRunnable != null) {
            Utils.removeCallbacks(mStepRunnable);
            mStepRunnable = null;
        }
        if (!mFading) {
            return;
        }
        mFading = false;
        if (player != null) {
            player.setVolume(mSavedVolume);
        }
        applyWindowBrightness(activity, mSavedBrightness);
    }

    private static void applyWindowBrightness(@Nullable Activity activity, float brightness) {
        if (activity == null || activity.isFinishing()) {
            return;
        }
        Window window = activity.getWindow();
        if (window == null) {
            return;
        }
        WindowManager.LayoutParams lp = window.getAttributes();
        if (lp != null && lp.screenBrightness != brightness) {
            lp.screenBrightness = brightness;
            window.setAttributes(lp);
        }
    }
}
