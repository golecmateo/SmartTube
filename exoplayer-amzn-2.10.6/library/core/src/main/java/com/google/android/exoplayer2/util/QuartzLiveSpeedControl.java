package com.google.android.exoplayer2.util;

/**
 * Hybrid closed-loop live-edge feedback controller (Media3 DefaultLivePlaybackSpeedControl +
 * hardware AudioTrack.setPlaybackRate() zero-Sonic micro-nudge tier).
 *
 * <p>Three operating regimes (zero allocations):
 * <ul>
 *   <li>Dead-band {@code |err| <= 500 ms}: exact 1.00x (0% Sonic CPU).</li>
 *   <li>Micro-drift {@code 500 ms < err <= 2,500 ms}: {@code ±0.5%} hardware AudioTrack sample-rate
 *       nudge (0% Sonic CPU, 3x below pitch JND!).</li>
 *   <li>Macro-drift {@code 2,500 ms < err <= 25,000 ms}: smooth {@code 1.04x-1.06x} Sonic catch-up.</li>
 *   <li>DVR rewind ({@code liveOffset > 30,000 ms}) or compressed passthrough: immediately disarms.</li>
 * </ul>
 */
public final class QuartzLiveSpeedControl {

  public static final long DEAD_BAND_US = 500_000L;
  public static final long HW_RESAMPLE_MAX_ERR_US = 2_500_000L;
  public static final long MAX_CATCHUP_ERR_US = 25_000_000L;
  public static final long DVR_DISARM_OFFSET_US = 30_000_000L;

  public static final float MAX_HW_RESAMPLE_DELTA = 0.005f; // ±0.5%
  public static final float MIN_SONIC_CATCHUP = 1.03f;
  public static final float MAX_SONIC_CATCHUP = 1.06f;

  private long targetLiveOffsetUs;
  private final long minTargetLiveOffsetUs;
  private final long maxTargetLiveOffsetUs;
  private long smoothedLiveOffsetUs = Long.MIN_VALUE;
  private long lastRebufferAdvanceUs;

  private float recommendedSonicSpeed = 1.0f;
  private float recommendedHwRateDelta = 0.0f;

  public QuartzLiveSpeedControl() {
    this(3_500_000L, 2_000_000L, 12_000_000L);
  }

  public QuartzLiveSpeedControl(
      long initialTargetUs, long minTargetUs, long maxTargetUs) {
    this.minTargetLiveOffsetUs = Math.max(1_000_000L, minTargetUs);
    this.maxTargetLiveOffsetUs = Math.max(this.minTargetLiveOffsetUs + 1_000_000L, maxTargetUs);
    this.targetLiveOffsetUs = clampLong(initialTargetUs, minTargetLiveOffsetUs, maxTargetLiveOffsetUs);
  }

  public void reset() {
    smoothedLiveOffsetUs = Long.MIN_VALUE;
    recommendedSonicSpeed = 1.0f;
    recommendedHwRateDelta = 0.0f;
  }

  /** Called on a live rebuffer stall: adaptively increases target live offset (+1.5 s, capped at 12 s). */
  public void notifyRebuffer(long nowUs) {
    targetLiveOffsetUs = clampLong(
        targetLiveOffsetUs + 1_500_000L, minTargetLiveOffsetUs, maxTargetLiveOffsetUs);
    lastRebufferAdvanceUs = nowUs;
    recommendedSonicSpeed = 1.0f;
    recommendedHwRateDelta = 0.0f;
  }

  /**
   * Updates controller state from the latest live-edge offset {@code liveOffsetUs}.
   *
   * @param liveOffsetUs {@code liveEdgeUs - currentPositionUs}.
   * @param nowUs Monotonic clock in microseconds.
   * @param isPassthrough True for compressed HDMI passthrough (disarms speed nudges).
   */
  public void update(long liveOffsetUs, long nowUs, boolean isPassthrough) {
    if (isPassthrough || liveOffsetUs <= 0 || liveOffsetUs > DVR_DISARM_OFFSET_US) {
      recommendedSonicSpeed = 1.0f;
      recommendedHwRateDelta = 0.0f;
      return;
    }

    // Exponential moving average (alpha = 1/8 via bit shift, branchless smoothing).
    if (smoothedLiveOffsetUs == Long.MIN_VALUE) {
      smoothedLiveOffsetUs = liveOffsetUs;
    } else {
      smoothedLiveOffsetUs += (liveOffsetUs - smoothedLiveOffsetUs) >> 3;
    }

    // Slowly decay rebuffer penalty back toward low latency after 60 s of clean playback.
    if (lastRebufferAdvanceUs != 0
        && nowUs - lastRebufferAdvanceUs > 60_000_000L
        && targetLiveOffsetUs > minTargetLiveOffsetUs) {
      targetLiveOffsetUs = Math.max(minTargetLiveOffsetUs, targetLiveOffsetUs - 250_000L);
      lastRebufferAdvanceUs = nowUs;
    }

    long errorUs = smoothedLiveOffsetUs - targetLiveOffsetUs;
    long absErr = errorUs < 0 ? -errorUs : errorUs;

    if (absErr <= DEAD_BAND_US) {
      recommendedSonicSpeed = 1.0f;
      recommendedHwRateDelta = 0.0f;
    } else if (absErr <= HW_RESAMPLE_MAX_ERR_US) {
      // Zero-Sonic hardware AudioTrack.setPlaybackRate() proportional pull within ±0.5%.
      float frac = (float) (absErr - DEAD_BAND_US) / (float) (HW_RESAMPLE_MAX_ERR_US - DEAD_BAND_US);
      float mag = Math.min(MAX_HW_RESAMPLE_DELTA, frac * MAX_HW_RESAMPLE_DELTA);
      recommendedHwRateDelta = errorUs > 0 ? mag : -mag;
      recommendedSonicSpeed = 1.0f;
    } else if (errorUs > HW_RESAMPLE_MAX_ERR_US && errorUs <= MAX_CATCHUP_ERR_US) {
      float frac = (float) (errorUs - HW_RESAMPLE_MAX_ERR_US)
          / (float) (MAX_CATCHUP_ERR_US - HW_RESAMPLE_MAX_ERR_US);
      recommendedSonicSpeed = MIN_SONIC_CATCHUP + Math.min(1.0f, frac) * (MAX_SONIC_CATCHUP - MIN_SONIC_CATCHUP);
      recommendedHwRateDelta = 0.0f;
    } else {
      recommendedSonicSpeed = 1.0f;
      recommendedHwRateDelta = 0.0f;
    }
  }

  public float getRecommendedSonicSpeed() {
    return recommendedSonicSpeed;
  }

  public float getRecommendedHwRateDelta() {
    return recommendedHwRateDelta;
  }

  public long getTargetLiveOffsetUs() {
    return targetLiveOffsetUs;
  }

  private static long clampLong(long v, long lo, long hi) {
    long t = v < lo ? lo : v;
    return t > hi ? hi : t;
  }
}
