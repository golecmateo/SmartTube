package com.google.android.exoplayer2.trackselection;

/**
 * Control-theoretic BOLA-E (Buffer Occupancy based Lyapunov Algorithm Enhanced) ABR controller
 * (Spiteri, Urgaonkar, Sitaraman — IEEE/ACM Transactions on Networking 2020).
 *
 * <p>Maximizes time-averaged logarithmic perceptual utility {@code v_m = ln(S_m / S_min)} subject
 * to provable rebuffer avoidance using buffer occupancy {@code Q}, enhanced with BOLA-E virtual
 * placeholder buffer during startup so cold starts ramp cleanly without waiting for full buffer
 * fill. Zero heap allocations on {@link #selectBitrateIndex(int[], long, int, long)}.
 */
public final class BolaAbrController {

  private final double minBufferSec;
  private final double maxBufferSec;
  private final double gammaP;
  private final HoltThroughputEstimator holtEstimator = new HoltThroughputEstimator();
  private double placeholderBufferSec;

  /**
   * @param minBufferSec Safe lower buffer reservoir in seconds (e.g. 2.0 s).
   * @param maxBufferSec Target steady-state buffer capacity in seconds (e.g. 10.0 s on low-RAM TVs).
   * @param gammaP Rebuffer-avoidance weight (Spiteri et al. recommend 5.0 s).
   */
  public BolaAbrController(double minBufferSec, double maxBufferSec, double gammaP) {
    this.minBufferSec = Math.max(0.5, minBufferSec);
    this.maxBufferSec = Math.max(this.minBufferSec + 1.0, maxBufferSec);
    this.gammaP = Math.max(1.0, gammaP);
  }

  public static BolaAbrController createDefault(boolean isLowRamDevice) {
    return isLowRamDevice
        ? new BolaAbrController(2.0, 9.0, 5.0)
        : new BolaAbrController(3.0, 20.0, 5.0);
  }

  /**
   * Selects the optimal representation index from {@code bitratesBps} (arbitrary order, positive
   * values) given current buffer level {@code bufferedDurationUs}, current selected index
   * {@code currentIndex}, and optional measured bandwidth {@code measuredBps} (for BOLA-O
   * oscillation damping; pass {@code <= 0} if unknown).
   */
  public int selectBitrateIndex(
      int[] bitratesBps,
      long bufferedDurationUs,
      int currentIndex,
      long measuredBps) {
    int count = bitratesBps == null ? 0 : bitratesBps.length;
    if (count <= 1) {
      return 0;
    }

    // Find min and max positive bitrates without allocating or sorting.
    int minBps = Integer.MAX_VALUE;
    int maxBps = 1;
    int minIdx = 0;
    for (int i = 0; i < count; i++) {
      int bps = bitratesBps[i];
      if (bps > 0) {
        if (bps < minBps) {
          minBps = bps;
          minIdx = i;
        }
        if (bps > maxBps) {
          maxBps = bps;
        }
      }
    }
    if (minBps == Integer.MAX_VALUE || minBps >= maxBps) {
      return minIdx;
    }

    double qSec = Math.max(0.0, bufferedDurationUs * 1e-6);
    // BOLA-E virtual placeholder buffer: smoothly decays as real buffer grows past minBufferSec.
    if (qSec < minBufferSec && measuredBps > 0L) {
      double targetPlaceholder = Math.max(0.0, (minBufferSec * 1.5) - qSec);
      placeholderBufferSec = Math.max(placeholderBufferSec * 0.75, targetPlaceholder);
    } else {
      placeholderBufferSec *= 0.5;
      if (placeholderBufferSec < 0.05) {
        placeholderBufferSec = 0.0;
      }
    }
    double qEff = Math.min(maxBufferSec, qSec + placeholderBufferSec);
    double vMax = Math.log((double) maxBps / (double) minBps);
    double vParam = (maxBufferSec - minBufferSec) / (vMax + gammaP);

    int bestIdx = minIdx;
    double bestScore = Double.NEGATIVE_INFINITY;
    for (int i = 0; i < count; i++) {
      int bps = bitratesBps[i];
      if (bps <= 0) {
        continue;
      }
      double utility = Math.log((double) bps / (double) minBps);
      double score = (vParam * (utility + gammaP) - qEff) / (double) bps;
      if (score > bestScore) {
        bestScore = score;
        bestIdx = i;
      }
    }

    // Holt double-exponential throughput forecast: anticipates downward Wi-Fi fades before buffer drains.
    long forecastBps = measuredBps > 0L ? holtEstimator.updateAndForecast(measuredBps) : measuredBps;

    // BOLA-O oscillation damping: when stepping up, cap step-up to forecasted sustainable throughput
    // (when known) so we never overshoot and bounce back down on the next segment.
    if (currentIndex >= 0
        && currentIndex < count
        && forecastBps > 0
        && bitratesBps[bestIdx] > bitratesBps[currentIndex]) {
      long safeBps = (long) (forecastBps * 0.85);
      if (bitratesBps[bestIdx] > safeBps) {
        int cappedIdx = currentIndex;
        int cappedBps = bitratesBps[currentIndex];
        for (int i = 0; i < count; i++) {
          int bps = bitratesBps[i];
          if (bps > cappedBps && bps <= safeBps && bps <= bitratesBps[bestIdx]) {
            cappedBps = bps;
            cappedIdx = i;
          }
        }
        bestIdx = cappedIdx;
      }
    }

    return bestIdx;
  }

  /**
   * Computes the Lyapunov optimal buffer target in microseconds for a given bitrate ladder.
   */
  public long getMaxBufferUs() {
    return (long) (maxBufferSec * 1_000_000.0);
  }
}
