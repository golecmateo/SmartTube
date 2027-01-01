package com.google.android.exoplayer2.trackselection;

/**
 * Control-theoretic BOLA (Buffer Occupancy based Lyapunov Algorithm) ABR controller
 * (Spiteri, Urgaonkar, Sitaraman — IEEE INFOCOM 2016).
 *
 * <p>Maximizes time-averaged logarithmic perceptual utility {@code v_m = ln(S_m / S_min)} subject
 * to provable rebuffer avoidance using buffer occupancy {@code Q}, with zero heap allocations
 * on {@link #selectBitrateIndex(int[], long, int, long)} and branchless clamping.
 */
public final class BolaAbrController {

  private final double minBufferSec;
  private final double maxBufferSec;
  private final double gammaP;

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
      double score = (vParam * (utility + gammaP) - qSec) / (double) bps;
      if (score > bestScore) {
        bestScore = score;
        bestIdx = i;
      }
    }

    // BOLA-O oscillation damping: when stepping up, cap step-up to measured sustainable throughput
    // (when known) so we never overshoot and bounce back down on the next segment.
    if (currentIndex >= 0
        && currentIndex < count
        && measuredBps > 0
        && bitratesBps[bestIdx] > bitratesBps[currentIndex]) {
      long safeBps = (long) (measuredBps * 0.85);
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
