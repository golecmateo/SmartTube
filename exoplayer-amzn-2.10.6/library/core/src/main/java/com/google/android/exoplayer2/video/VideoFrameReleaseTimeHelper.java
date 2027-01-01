/*
 * Copyright (C) 2016 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.google.android.exoplayer2.video;

import android.annotation.TargetApi;
import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Message;
import androidx.annotation.Nullable;
import android.view.Choreographer;
import android.view.Choreographer.FrameCallback;
import android.view.Display;
import android.view.WindowManager;
import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.util.QuartzTelemetryRing;
import com.google.android.exoplayer2.util.Util;

/**
 * Makes a best effort to adjust frame release timestamps for a smoother visual result.
 */
public final class VideoFrameReleaseTimeHelper {

  private static final long CHOREOGRAPHER_SAMPLE_DELAY_MILLIS = 1000;
  private static final long MAX_ALLOWED_DRIFT_NS = 20000000;

  private static final long VSYNC_OFFSET_PERCENTAGE = 80;
  private static final int MIN_FRAMES_FOR_ADJUSTMENT = 6;
  private static final long PULLDOWN_HYSTERESIS_NS = 4_000_000L; // ±4 ms 3:2 pulldown lock
  private static final float MAX_RESAMPLE_RATIO_DELTA = 0.005f; // ±0.5% (3x below pitch JND)

  private final WindowManager windowManager;
  private final VSyncSampler vsyncSampler;
  private final DefaultDisplayListener displayListener;

  private long vsyncDurationNs;
  private long vsyncOffsetNs;
  private long lastSnappedVsyncTimeNs = C.TIME_UNSET;

  // mpv-style 2-state Kalman VSync estimator: state x = [t_vsync_ns, T_vsync_ns]^T
  // fed by existing 1 Hz Choreographer callbacks (0 extra wakeups, 0 allocations).
  private long lastObservedChoreoVsyncNs = C.TIME_UNSET;
  private double kalmanPeriodNs;
  private double kalmanPhaseNs;
  private double kalmanP00 = 1e12;
  private double kalmanP01;
  private double kalmanP11 = 1e8;
  private boolean kalmanInitialized;

  private long lastFramePresentationTimeUs;
  private long adjustedLastFrameTimeNs;
  private long pendingAdjustedFrameTimeNs;

  private boolean haveSync;
  private long syncUnadjustedReleaseTimeNs;
  private long syncFramePresentationTimeNs;
  private long frameCount;

  /**
   * Constructs an instance that smooths frame release timestamps but does not align them with
   * the default display's vsync signal.
   */
  public VideoFrameReleaseTimeHelper() {
    this(null);
  }

  /**
   * Constructs an instance that smooths frame release timestamps and aligns them with the default
   * display's vsync signal.
   *
   * @param context A context from which information about the default display can be retrieved.
   */
  public VideoFrameReleaseTimeHelper(@Nullable Context context) {
    if (context != null) {
      context = context.getApplicationContext();
      windowManager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
    } else {
      windowManager = null;
    }
    if (windowManager != null) {
      displayListener = Util.SDK_INT >= 17 ? maybeBuildDefaultDisplayListenerV17(context) : null;
      vsyncSampler = VSyncSampler.getInstance();
    } else {
      displayListener = null;
      vsyncSampler = null;
    }
    vsyncDurationNs = C.TIME_UNSET;
    vsyncOffsetNs = C.TIME_UNSET;
  }

  /**
   * Enables the helper. Must be called from the playback thread.
   */
  public void enable() {
    haveSync = false;
    if (windowManager != null) {
      vsyncSampler.addObserver();
      if (displayListener != null) {
        displayListener.register();
      }
      updateDefaultDisplayRefreshRateParams();
    }
  }

  /**
   * Disables the helper. Must be called from the playback thread.
   */
  public void disable() {
    if (windowManager != null) {
      if (displayListener != null) {
        displayListener.unregister();
      }
      vsyncSampler.removeObserver();
    }
  }

  /**
   * Adjusts a frame release timestamp. Must be called from the playback thread.
   *
   * @param framePresentationTimeUs The frame's presentation time, in microseconds.
   * @param unadjustedReleaseTimeNs The frame's unadjusted release time, in nanoseconds and in
   *     the same time base as {@link System#nanoTime()}.
   * @return The adjusted frame release timestamp, in nanoseconds and in the same time base as
   *     {@link System#nanoTime()}.
   */
  public long adjustReleaseTime(long framePresentationTimeUs, long unadjustedReleaseTimeNs) {
    long framePresentationTimeNs = framePresentationTimeUs * 1000;

    // Until we know better, the adjustment will be a no-op.
    long adjustedFrameTimeNs = framePresentationTimeNs;
    long adjustedReleaseTimeNs = unadjustedReleaseTimeNs;

    if (haveSync) {
      // See if we've advanced to the next frame.
      if (framePresentationTimeUs != lastFramePresentationTimeUs) {
        frameCount++;
        adjustedLastFrameTimeNs = pendingAdjustedFrameTimeNs;
      }
      if (frameCount >= MIN_FRAMES_FOR_ADJUSTMENT) {
        // We're synced and have waited the required number of frames to apply an adjustment.
        // Calculate the average frame time across all the frames we've seen since the last sync.
        // This will typically give us a frame rate at a finer granularity than the frame times
        // themselves (which often only have millisecond granularity).
        long averageFrameDurationNs = (framePresentationTimeNs - syncFramePresentationTimeNs)
            / frameCount;
        // Project the adjusted frame time forward using the average.
        long candidateAdjustedFrameTimeNs = adjustedLastFrameTimeNs + averageFrameDurationNs;

        if (isDriftTooLarge(candidateAdjustedFrameTimeNs, unadjustedReleaseTimeNs)) {
          haveSync = false;
        } else {
          adjustedFrameTimeNs = candidateAdjustedFrameTimeNs;
          adjustedReleaseTimeNs = syncUnadjustedReleaseTimeNs + adjustedFrameTimeNs
              - syncFramePresentationTimeNs;
        }
      } else {
        // We're synced but haven't waited the required number of frames to apply an adjustment.
        // Check drift anyway.
        if (isDriftTooLarge(framePresentationTimeNs, unadjustedReleaseTimeNs)) {
          haveSync = false;
        }
      }
    }

    // If we need to sync, do so now.
    if (!haveSync) {
      syncFramePresentationTimeNs = framePresentationTimeNs;
      syncUnadjustedReleaseTimeNs = unadjustedReleaseTimeNs;
      frameCount = 0;
      haveSync = true;
    }

    lastFramePresentationTimeUs = framePresentationTimeUs;
    pendingAdjustedFrameTimeNs = adjustedFrameTimeNs;

    if (vsyncSampler == null || vsyncDurationNs == C.TIME_UNSET) {
      return adjustedReleaseTimeNs;
    }
    long sampledVsyncTimeNs = vsyncSampler.sampledVsyncTimeNs;
    if (sampledVsyncTimeNs == C.TIME_UNSET) {
      return adjustedReleaseTimeNs;
    }

    // Find the timestamp of the closest vsync using our Kalman-refined crystal period & phase.
    updateKalmanFromSample(sampledVsyncTimeNs);
    long effectivePeriodNs = kalmanInitialized ? Math.round(kalmanPeriodNs) : vsyncDurationNs;
    long effectivePhaseNs = kalmanInitialized ? Math.round(kalmanPhaseNs) : sampledVsyncTimeNs;

    long snappedTimeNs = closestVsyncWithHysteresis(
        adjustedReleaseTimeNs, effectivePhaseNs, effectivePeriodNs, lastSnappedVsyncTimeNs);
    lastSnappedVsyncTimeNs = snappedTimeNs;

    long phaseErrorUs = Math.abs(adjustedReleaseTimeNs - snappedTimeNs) / 1000L;
    if (phaseErrorUs < 100_000L) {
      QuartzTelemetryRing.getInstance().recordVsyncErrorUs((int) phaseErrorUs);
    }

    // Apply an offset so that we release before the target vsync, but after the previous one.
    return snappedTimeNs - ((effectivePeriodNs * VSYNC_OFFSET_PERCENTAGE) / 100L);
  }

  /**
   * 2-state Kalman filter update on 1 Hz Choreographer VSync samples.
   * Converges to true sub-microsecond quartz VSync period even when Display.getRefreshRate()
   * reports a rounded nominal rate (e.g. 60.0 Hz vs true 59.94006 Hz).
   */
  public void updateKalmanFromSample(long sampledVsyncTimeNs) {
    if (sampledVsyncTimeNs == C.TIME_UNSET
        || sampledVsyncTimeNs == lastObservedChoreoVsyncNs
        || vsyncDurationNs <= 0L) {
      return;
    }
    lastObservedChoreoVsyncNs = sampledVsyncTimeNs;
    if (!kalmanInitialized) {
      kalmanPhaseNs = sampledVsyncTimeNs;
      kalmanPeriodNs = vsyncDurationNs;
      kalmanP00 = 1e10;
      kalmanP01 = 0.0;
      kalmanP11 = 1e7;
      kalmanInitialized = true;
      return;
    }
    double dt = sampledVsyncTimeNs - kalmanPhaseNs;
    if (dt <= 0.0 || dt > 10_000_000_000.0) {
      // Discontinuity / pause gap — re-anchor phase without throwing away period estimate.
      kalmanPhaseNs = sampledVsyncTimeNs;
      return;
    }
    long n = Math.max(1L, Math.round(dt / kalmanPeriodNs));
    double predictedPhase = kalmanPhaseNs + n * kalmanPeriodNs;
    double innovation = sampledVsyncTimeNs - predictedPhase;
    // Reject pathological OS scheduling stalls (> 0.45 VSync period).
    if (Math.abs(innovation) > kalmanPeriodNs * 0.45) {
      kalmanPhaseNs = sampledVsyncTimeNs;
      return;
    }
    // Predict covariance P = F P F^T + Q
    double qPhase = 2e8;
    double qPeriod = 1e2;
    double p00 = kalmanP00 + 2.0 * n * kalmanP01 + n * n * kalmanP11 + qPhase;
    double p01 = kalmanP01 + n * kalmanP11;
    double p11 = kalmanP11 + qPeriod;

    // Measurement update (H = [1, 0], R = 5e9 ns^2)
    double s = p00 + 5e9;
    double k0 = p00 / s;
    double k1 = p01 / s;

    kalmanPhaseNs = predictedPhase + k0 * innovation;
    double nextPeriod = kalmanPeriodNs + k1 * innovation;
    // Clamp period strictly within ±2% of nominal display period.
    double minP = vsyncDurationNs * 0.98;
    double maxP = vsyncDurationNs * 1.02;
    kalmanPeriodNs = Math.max(minP, Math.min(maxP, nextPeriod));

    kalmanP00 = (1.0 - k0) * p00;
    kalmanP01 = (1.0 - k0) * p01;
    kalmanP11 = Math.max(1.0, p11 - k1 * p01);
  }

  /** Returns the Kalman-refined VSync period in nanoseconds (or nominal if uninitialized). */
  public long getEstimatedVsyncDurationNs() {
    return kalmanInitialized ? Math.round(kalmanPeriodNs) : vsyncDurationNs;
  }

  /**
   * Computes mpv-style hardware {@code display-resample} fractional AudioTrack rate delta when the
   * display refresh rate lies within {@code ±0.5%} of an integer multiple of {@code videoFps}
   * (e.g. 59.94 fps on 60.00 Hz TV -> +0.001001, eliminating the 16.68 s beat-drift hiccup!).
   * Returns 0.0f if outside ±0.5% or invalid.
   */
  public float getRecommendedDisplayResampleDelta(float videoFps) {
    long periodNs = getEstimatedVsyncDurationNs();
    if (periodNs <= 0L || videoFps <= 1.0f) {
      return 0.0f;
    }
    return computeDisplayResampleDelta(1_000_000_000.0 / periodNs, videoFps);
  }

  /** Pure math helper for unit testing and production display-resample calculation. */
  public static float computeDisplayResampleDelta(double displayHz, double videoFps) {
    if (displayHz <= 1.0 || videoFps <= 1.0) {
      return 0.0f;
    }
    double ratio = displayHz / videoFps;
    double nearestInt = Math.max(1.0, Math.round(ratio));
    double targetVideoFps = displayHz / nearestInt;
    double delta = (targetVideoFps - videoFps) / videoFps;
    if (Math.abs(delta) <= MAX_RESAMPLE_RATIO_DELTA && Math.abs(delta) >= 0.0001) {
      return (float) delta;
    }
    return 0.0f;
  }

  private static long closestVsyncWithHysteresis(
      long releaseTime, long sampledVsyncTime, long vsyncDuration, long lastSnapped) {
    long snapped = closestVsync(releaseTime, sampledVsyncTime, vsyncDuration);
    // ±4 ms pulldown dead-band prevents AudioTrack clock jitter from flipping 3:2 -> 3:3:1:2.
    if (lastSnapped != C.TIME_UNSET && snapped == lastSnapped) {
      long deltaToNext = (lastSnapped + vsyncDuration) - releaseTime;
      if (deltaToNext > 0 && deltaToNext < (vsyncDuration / 2) + PULLDOWN_HYSTERESIS_NS) {
        return lastSnapped + vsyncDuration;
      }
    }
    return snapped;
  }

  @TargetApi(17)
  private DefaultDisplayListener maybeBuildDefaultDisplayListenerV17(Context context) {
    DisplayManager manager = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
    return manager == null ? null : new DefaultDisplayListener(manager);
  }

  private void updateDefaultDisplayRefreshRateParams() {
    // Note: If we fail to update the parameters, we leave them set to their previous values.
    Display defaultDisplay = windowManager.getDefaultDisplay();
    if (defaultDisplay != null) {
      double defaultDisplayRefreshRate = defaultDisplay.getRefreshRate();
      vsyncDurationNs = (long) (C.NANOS_PER_SECOND / defaultDisplayRefreshRate);
      vsyncOffsetNs = (vsyncDurationNs * VSYNC_OFFSET_PERCENTAGE) / 100;
      // Reset Kalman covariance cleanly on AFR / display mode transitions.
      kalmanInitialized = false;
      lastObservedChoreoVsyncNs = C.TIME_UNSET;
      lastSnappedVsyncTimeNs = C.TIME_UNSET;
    }
  }

  private boolean isDriftTooLarge(long frameTimeNs, long releaseTimeNs) {
    long elapsedFrameTimeNs = frameTimeNs - syncFramePresentationTimeNs;
    long elapsedReleaseTimeNs = releaseTimeNs - syncUnadjustedReleaseTimeNs;
    return Math.abs(elapsedReleaseTimeNs - elapsedFrameTimeNs) > MAX_ALLOWED_DRIFT_NS;
  }

  private static long closestVsync(long releaseTime, long sampledVsyncTime, long vsyncDuration) {
    long vsyncCount = (releaseTime - sampledVsyncTime) / vsyncDuration;
    long snappedTimeNs = sampledVsyncTime + (vsyncDuration * vsyncCount);
    long snappedBeforeNs;
    long snappedAfterNs;
    if (releaseTime <= snappedTimeNs) {
      snappedBeforeNs = snappedTimeNs - vsyncDuration;
      snappedAfterNs = snappedTimeNs;
    } else {
      snappedBeforeNs = snappedTimeNs;
      snappedAfterNs = snappedTimeNs + vsyncDuration;
    }
    long snappedAfterDiff = snappedAfterNs - releaseTime;
    long snappedBeforeDiff = releaseTime - snappedBeforeNs;
    return snappedAfterDiff < snappedBeforeDiff ? snappedAfterNs : snappedBeforeNs;
  }

  @TargetApi(17)
  private final class DefaultDisplayListener implements DisplayManager.DisplayListener {

    private final DisplayManager displayManager;

    public DefaultDisplayListener(DisplayManager displayManager) {
      this.displayManager = displayManager;
    }

    public void register() {
      displayManager.registerDisplayListener(this, null);
    }

    public void unregister() {
      displayManager.unregisterDisplayListener(this);
    }

    @Override
    public void onDisplayAdded(int displayId) {
      // Do nothing.
    }

    @Override
    public void onDisplayRemoved(int displayId) {
      // Do nothing.
    }

    @Override
    public void onDisplayChanged(int displayId) {
      if (displayId == Display.DEFAULT_DISPLAY) {
        // MOD: swallow an exception
        try {
          updateDefaultDisplayRefreshRateParams();
        } catch (IllegalStateException e) {
          // IllegalStateException: Unable to locate mode -1
          e.printStackTrace();
        }
      }
    }

  }

  /**
   * Samples display vsync timestamps. A single instance using a single {@link Choreographer} is
   * shared by all {@link VideoFrameReleaseTimeHelper} instances. This is done to avoid a resource
   * leak in the platform on API levels prior to 23. See [Internal: b/12455729].
   */
  private static final class VSyncSampler implements FrameCallback, Handler.Callback {

    public volatile long sampledVsyncTimeNs;

    private static final int CREATE_CHOREOGRAPHER = 0;
    private static final int MSG_ADD_OBSERVER = 1;
    private static final int MSG_REMOVE_OBSERVER = 2;

    private static final VSyncSampler INSTANCE = new VSyncSampler();

    private final Handler handler;
    private final HandlerThread choreographerOwnerThread;
    private Choreographer choreographer;
    private int observerCount;

    public static VSyncSampler getInstance() {
      return INSTANCE;
    }

    private VSyncSampler() {
      sampledVsyncTimeNs = C.TIME_UNSET;
      choreographerOwnerThread = new HandlerThread("ChoreographerOwner:Handler");
      choreographerOwnerThread.start();
      handler = Util.createHandler(choreographerOwnerThread.getLooper(), /* callback= */ this);
      handler.sendEmptyMessage(CREATE_CHOREOGRAPHER);
    }

    /**
     * Notifies the sampler that a {@link VideoFrameReleaseTimeHelper} is observing
     * {@link #sampledVsyncTimeNs}, and hence that the value should be periodically updated.
     */
    public void addObserver() {
      handler.sendEmptyMessage(MSG_ADD_OBSERVER);
    }

    /**
     * Notifies the sampler that a {@link VideoFrameReleaseTimeHelper} is no longer observing
     * {@link #sampledVsyncTimeNs}.
     */
    public void removeObserver() {
      handler.sendEmptyMessage(MSG_REMOVE_OBSERVER);
    }

    @Override
    public void doFrame(long vsyncTimeNs) {
      sampledVsyncTimeNs = vsyncTimeNs;
      choreographer.postFrameCallbackDelayed(this, CHOREOGRAPHER_SAMPLE_DELAY_MILLIS);
    }

    @Override
    public boolean handleMessage(Message message) {
      switch (message.what) {
        case CREATE_CHOREOGRAPHER: {
          createChoreographerInstanceInternal();
          return true;
        }
        case MSG_ADD_OBSERVER: {
          addObserverInternal();
          return true;
        }
        case MSG_REMOVE_OBSERVER: {
          removeObserverInternal();
          return true;
        }
        default: {
          return false;
        }
      }
    }

    private void createChoreographerInstanceInternal() {
      choreographer = Choreographer.getInstance();
    }

    private void addObserverInternal() {
      observerCount++;
      if (observerCount == 1) {
        choreographer.postFrameCallback(this);
      }
    }

    private void removeObserverInternal() {
      observerCount--;
      if (observerCount == 0) {
        choreographer.removeFrameCallback(this);
        sampledVsyncTimeNs = C.TIME_UNSET;
      }
    }

  }

}
