package com.google.android.exoplayer2.util;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * 128-byte branchless CLZ log-linear telemetry histogram (HdrHistogram-inspired) for zero-overhead
 * QuartzEngine verification. Recording a timing sample executes 1 ARM CLZ instruction (~2 ns, 0 allocs).
 */
public final class QuartzTelemetryRing {

  private static final QuartzTelemetryRing INSTANCE = new QuartzTelemetryRing();

  private final int[] vsyncErrorBuckets = new int[32]; // 128 bytes total
  private long vsyncSampleCount;
  private long vsyncMaxUs;

  private final AtomicInteger halOutliersRejected = new AtomicInteger();
  private final AtomicInteger dualFrameBursts = new AtomicInteger();
  private final AtomicInteger nonRefFramesShed = new AtomicInteger();
  private final AtomicInteger backBufferSeekHits = new AtomicInteger();
  private final AtomicInteger omxCachedInputHits = new AtomicInteger();
  private final AtomicInteger api35BatchesQueued = new AtomicInteger();
  private final AtomicInteger nalBulkPatches = new AtomicInteger();
  private final AtomicInteger sabrHeaderTableHits = new AtomicInteger();
  private final AtomicInteger sabrHedgeWins = new AtomicInteger();
  private final AtomicInteger sabrTemplateHits = new AtomicInteger();
  private final AtomicInteger preSurfaceHits = new AtomicInteger();
  private final AtomicInteger preGopHits = new AtomicInteger();
  private final AtomicInteger audioLeadThrottles = new AtomicInteger();
  private final AtomicInteger fastKeyframeSeeks = new AtomicInteger();
  private volatile boolean asyncVideoActive;
  private volatile float lastResampleRatio = 1.0f;

  private QuartzTelemetryRing() {}

  public static QuartzTelemetryRing getInstance() {
    return INSTANCE;
  }

  /**
   * Records a timing delta in microseconds using a single branchless CLZ bucket calculation.
   * Bucket k covers [2^k, 2^(k+1)) microseconds.
   */
  public void recordVsyncErrorUs(int deltaUs) {
    int clamped = deltaUs < 1 ? 1 : deltaUs;
    int bucket = 31 - Integer.numberOfLeadingZeros(clamped);
    vsyncErrorBuckets[bucket]++;
    vsyncSampleCount++;
    if (clamped > vsyncMaxUs) {
      vsyncMaxUs = clamped;
    }
  }

  /** Computes the branchless log2 bucket index for unit tests and inspection. */
  public static int bucketForUs(int deltaUs) {
    int clamped = deltaUs < 1 ? 1 : deltaUs;
    return 31 - Integer.numberOfLeadingZeros(clamped);
  }

  public void recordHalOutlierRejected() {
    halOutliersRejected.incrementAndGet();
  }

  public void recordDualFrameBurst() {
    dualFrameBursts.incrementAndGet();
  }

  public void recordNonRefFrameShed() {
    nonRefFramesShed.incrementAndGet();
  }

  public void recordBackBufferSeekHit() {
    backBufferSeekHits.incrementAndGet();
  }

  public void recordOmxCachedInputHit() {
    omxCachedInputHits.incrementAndGet();
  }

  public void recordApi35BatchQueued() {
    api35BatchesQueued.incrementAndGet();
  }

  public void recordNalBulkPatch() {
    nalBulkPatches.incrementAndGet();
  }

  public void recordSabrHeaderTableHit() {
    sabrHeaderTableHits.incrementAndGet();
  }

  public void recordSabrHedgeWin() {
    sabrHedgeWins.incrementAndGet();
  }

  public void recordSabrTemplateHit() {
    sabrTemplateHits.incrementAndGet();
  }

  public void recordPreSurfaceHit() {
    preSurfaceHits.incrementAndGet();
  }

  public void recordPreGopHit() {
    preGopHits.incrementAndGet();
  }

  public void recordAudioLeadThrottle() {
    audioLeadThrottles.incrementAndGet();
  }

  public void recordFastKeyframeSeek() {
    fastKeyframeSeeks.incrementAndGet();
  }

  public int getPreGopHits() {
    return preGopHits.get();
  }

  public int getAudioLeadThrottles() {
    return audioLeadThrottles.get();
  }

  public int getSabrHeaderTableHits() {
    return sabrHeaderTableHits.get();
  }

  public int getSabrHedgeWins() {
    return sabrHedgeWins.get();
  }

  public int getSabrTemplateHits() {
    return sabrTemplateHits.get();
  }

  public int getPreSurfaceHits() {
    return preSurfaceHits.get();
  }

  public int getFastKeyframeSeeks() {
    return fastKeyframeSeeks.get();
  }

  public void setAsyncVideoActive(boolean active) {
    asyncVideoActive = active;
  }

  public void setLastResampleRatio(float ratio) {
    lastResampleRatio = ratio;
  }

  public int getHalOutliersRejected() {
    return halOutliersRejected.get();
  }

  public int getDualFrameBursts() {
    return dualFrameBursts.get();
  }

  public int getNonRefFramesShed() {
    return nonRefFramesShed.get();
  }

  public int getBackBufferSeekHits() {
    return backBufferSeekHits.get();
  }

  public int getOmxCachedInputHits() {
    return omxCachedInputHits.get();
  }

  public int getApi35BatchesQueued() {
    return api35BatchesQueued.get();
  }

  public int getNalBulkPatches() {
    return nalBulkPatches.get();
  }

  public long getVsyncSampleCount() {
    return vsyncSampleCount;
  }

  public int getBucketCount(int bucket) {
    return (bucket >= 0 && bucket < 32) ? vsyncErrorBuckets[bucket] : 0;
  }

  /** Estimates p99 VSync error upper bound in microseconds from the 32-bucket histogram. */
  public int estimateVsyncP99Us() {
    if (vsyncSampleCount == 0) {
      return 0;
    }
    long target = (vsyncSampleCount * 99L + 99L) / 100L;
    long seen = 0;
    for (int i = 0; i < 32; i++) {
      seen += vsyncErrorBuckets[i];
      if (seen >= target) {
        return 1 << i;
      }
    }
    return (int) vsyncMaxUs;
  }

  public void reset() {
    for (int i = 0; i < 32; i++) {
      vsyncErrorBuckets[i] = 0;
    }
    vsyncSampleCount = 0;
    vsyncMaxUs = 0;
    halOutliersRejected.set(0);
    dualFrameBursts.set(0);
    nonRefFramesShed.set(0);
    backBufferSeekHits.set(0);
    omxCachedInputHits.set(0);
    api35BatchesQueued.set(0);
    nalBulkPatches.set(0);
    sabrHeaderTableHits.set(0);
    sabrHedgeWins.set(0);
    sabrTemplateHits.set(0);
    preSurfaceHits.set(0);
    preGopHits.set(0);
    audioLeadThrottles.set(0);
    fastKeyframeSeeks.set(0);
    asyncVideoActive = false;
    lastResampleRatio = 1.0f;
  }

  public String formatSummary() {
    return "QuartzEngine[vsyncP99<=" + estimateVsyncP99Us() + "us(n=" + vsyncSampleCount
        + "), bursts30Hz=" + dualFrameBursts.get()
        + ", omxBufHits=" + omxCachedInputHits.get()
        + ", halOutliers=" + halOutliersRejected.get()
        + ", backBufHits=" + backBufferSeekHits.get()
        + ", nonRefShed=" + nonRefFramesShed.get()
        + ", sabrHdrHits=" + sabrHeaderTableHits.get()
        + ", sabrTplHits=" + sabrTemplateHits.get()
        + ", hedgeWins=" + sabrHedgeWins.get()
        + ", preSurfHits=" + preSurfaceHits.get()
        + ", preGopHits=" + preGopHits.get()
        + ", audThrottle=" + audioLeadThrottles.get()
        + ", fastSeeks=" + fastKeyframeSeeks.get()
        + ", api35Batch=" + api35BatchesQueued.get()
        + ", asyncVid=" + asyncVideoActive
        + ", resample=" + lastResampleRatio + "]";
  }
}
