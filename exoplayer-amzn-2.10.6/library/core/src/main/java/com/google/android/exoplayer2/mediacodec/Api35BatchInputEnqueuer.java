package com.google.android.exoplayer2.mediacodec;

import android.media.MediaCodec;
import androidx.annotation.Nullable;
import com.google.android.exoplayer2.util.QuartzTelemetryRing;
import com.google.android.exoplayer2.util.Util;
import java.lang.reflect.Method;
import java.util.ArrayDeque;

/**
 * Android 15 (API 35+) {@code MediaCodec.queueInputBuffers(int, ArrayDeque<BufferInfo>)} batch
 * enqueuer using cached reflection (zero compileSdk bump, zero overhead on API < 35).
 *
 * <p>Pre-allocates a reusable {@link MediaCodec.BufferInfo} pool and {@link ArrayDeque} so
 * submitting multi-access-unit batches (e.g. AAC/Opus audio frames) allocates 0 objects per call.
 */
public final class Api35BatchInputEnqueuer {

  private static final int MAX_BATCH_SUBSAMPLES = 8;

  @Nullable private static final Method QUEUE_INPUT_BUFFERS_METHOD;
  private static final boolean SUPPORTED;

  static {
    Method m = null;
    if (Util.SDK_INT >= 35) {
      try {
        m = MediaCodec.class.getMethod("queueInputBuffers", int.class, ArrayDeque.class);
      } catch (Throwable ignored) {
        m = null;
      }
    }
    QUEUE_INPUT_BUFFERS_METHOD = m;
    SUPPORTED = (m != null);
  }

  private final MediaCodec.BufferInfo[] infoPool = new MediaCodec.BufferInfo[MAX_BATCH_SUBSAMPLES];
  private final ArrayDeque<MediaCodec.BufferInfo> batchInfos = new ArrayDeque<>(MAX_BATCH_SUBSAMPLES);
  private int pendingCount;

  public Api35BatchInputEnqueuer() {
    for (int i = 0; i < MAX_BATCH_SUBSAMPLES; i++) {
      infoPool[i] = new MediaCodec.BufferInfo();
    }
  }

  /** Returns true strictly on Android 15+ devices exposing {@code MediaCodec.queueInputBuffers}. */
  public static boolean isSupported() {
    return SUPPORTED;
  }

  public void reset() {
    batchInfos.clear();
    pendingCount = 0;
  }

  public int getPendingCount() {
    return pendingCount;
  }

  public boolean canAddSubsample() {
    return pendingCount < MAX_BATCH_SUBSAMPLES;
  }

  /** Appends a subsample descriptor to the current batch with zero heap allocations. */
  public boolean addSubsample(int offset, int size, long presentationTimeUs, int flags) {
    if (pendingCount >= MAX_BATCH_SUBSAMPLES) {
      return false;
    }
    MediaCodec.BufferInfo info = infoPool[pendingCount++];
    info.set(offset, size, presentationTimeUs, flags);
    batchInfos.addLast(info);
    return true;
  }

  /**
   * Flushes all accumulated subsamples into {@code codec} in a single Binder transaction on API 35+.
   * Returns {@code true} if batched submission succeeded; {@code false} if caller should fall back
   * to single-buffer {@code queueInputBuffer}.
   */
  public boolean submitBatch(MediaCodec codec, int inputBufferIndex) {
    if (!SUPPORTED || QUEUE_INPUT_BUFFERS_METHOD == null || pendingCount == 0) {
      return false;
    }
    try {
      QUEUE_INPUT_BUFFERS_METHOD.invoke(codec, inputBufferIndex, batchInfos);
      QuartzTelemetryRing.getInstance().recordApi35BatchQueued();
      reset();
      return true;
    } catch (Throwable ignored) {
      reset();
      return false;
    }
  }
}
