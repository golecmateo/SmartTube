package com.google.android.exoplayer2.trackselection;

/**
 * Holt double-exponential smoothing throughput predictor (Holt, 1957).
 *
 * <p>Tracks both smoothed bandwidth level {@code L_t} and bandwidth trend/slope {@code T_t}
 * ({@code dB/dt}) with zero heap allocations. When throughput trends downward on fluctuating Wi-Fi,
 * the forecast tightens ABR safety headroom before the playback buffer drains.
 */
public final class HoltThroughputEstimator {
  private final double alpha;
  private final double beta;
  private boolean initialized;
  private double levelBps;
  private double trendBps;

  public HoltThroughputEstimator() {
    this(0.35, 0.20);
  }

  public HoltThroughputEstimator(double alpha, double beta) {
    this.alpha = Math.max(0.05, Math.min(0.95, alpha));
    this.beta = Math.max(0.05, Math.min(0.95, beta));
  }

  public void reset() {
    initialized = false;
    levelBps = 0.0;
    trendBps = 0.0;
  }

  /**
   * Feeds a new bandwidth sample in bits/sec and returns the 1-step conservative forecast
   * {@code min(sample, max(0, level + trend))} when trending down, or {@code level} when stable/rising.
   */
  public long updateAndForecast(long sampleBps) {
    if (sampleBps <= 0L) {
      return initialized ? Math.max(0L, (long) levelBps) : 0L;
    }
    if (!initialized) {
      initialized = true;
      levelBps = (double) sampleBps;
      trendBps = 0.0;
      return sampleBps;
    }

    double prevLevel = levelBps;
    double prevTrend = trendBps;
    double nextLevel = alpha * (double) sampleBps + (1.0 - alpha) * (prevLevel + prevTrend);
    double nextTrend = beta * (nextLevel - prevLevel) + (1.0 - beta) * prevTrend;

    levelBps = Math.max(0.0, nextLevel);
    // Clamp runaway trend so brief burst pauses never drive forecast below 25% of level.
    double maxAbsTrend = levelBps * 0.5;
    if (nextTrend > maxAbsTrend) {
      nextTrend = maxAbsTrend;
    } else if (nextTrend < -maxAbsTrend) {
      nextTrend = -maxAbsTrend;
    }
    trendBps = nextTrend;

    // Asymmetric risk control: anticipate downward Wi-Fi fades 2 steps ahead, never overshoot upward.
    if (trendBps < 0.0) {
      double predicted = Math.max(levelBps * 0.4, levelBps + 2.0 * trendBps);
      return (long) Math.min((double) sampleBps, predicted);
    }
    return (long) Math.min((double) sampleBps, levelBps);
  }

  public double getLevelBps() {
    return levelBps;
  }

  public double getTrendBps() {
    return trendBps;
  }
}
