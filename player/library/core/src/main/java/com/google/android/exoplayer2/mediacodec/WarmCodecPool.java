package com.google.android.exoplayer2.mediacodec;

import android.media.MediaCodec;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.Surface;

import androidx.annotation.Nullable;

/**
 * Single-slot zero-blackout adaptive hardware {@link MediaCodec} reuse pool for consecutive
 * same-codec video transitions (Shorts flipping & playlist autoplay).
 *
 * <p>Keeps at most ONE flushed adaptive video codec warm for up to {@value #IDLE_EVICT_MS} ms
 * bound to the active {@link Surface}. If the next video starts within that window with the exact
 * same codec name, MIME type, compatible dimensions, and live Surface, reuse succeeds in < 1 ms
 * (skipping {@code createByCodecName}, {@code configure}, {@code start}, and DMA-buf reallocation).
 * Evicts deterministically on timeout or {@link #releaseAll()} so 0 codecs leak in Browse/Pause.
 */
public final class WarmCodecPool {
  public static final long IDLE_EVICT_MS = 3_500L;

  private static MediaCodec sCodec;
  private static String sCodecName;
  private static String sMimeType;
  private static int sMaxWidth;
  private static int sMaxHeight;
  private static int sSurfaceIdentityHash;
  private static long sStoredAtMs;
  private static int sHitCount;
  private static Handler sEvictHandler;

  private static final Runnable sEvictRunnable = WarmCodecPool::releaseAll;

  private WarmCodecPool() {}

  private static synchronized void ensureHandler() {
    if (sEvictHandler == null) {
      HandlerThread ht = new HandlerThread("warm-codec-evict");
      ht.setDaemon(true);
      ht.start();
      sEvictHandler = new Handler(ht.getLooper());
    }
  }

  /**
   * Attempts to park an already-running adaptive video codec after {@code flush()} for fast reuse.
   * Returns {@code true} if ownership was transferred to the pool (caller must NOT release it).
   */
  public static synchronized boolean offer(
      @Nullable MediaCodec codec,
      @Nullable String codecName,
      @Nullable String mimeType,
      int maxWidth,
      int maxHeight,
      @Nullable Surface surface) {
    if (codec == null || codecName == null || mimeType == null || surface == null || !surface.isValid()) {
      return false;
    }
    releaseLocked();
    try {
      codec.flush();
    } catch (Throwable t) {
      return false;
    }
    sCodec = codec;
    sCodecName = codecName;
    sMimeType = mimeType;
    sMaxWidth = maxWidth;
    sMaxHeight = maxHeight;
    sSurfaceIdentityHash = System.identityHashCode(surface);
    sStoredAtMs = SystemClock.elapsedRealtime();
    ensureHandler();
    sEvictHandler.removeCallbacks(sEvictRunnable);
    sEvictHandler.postDelayed(sEvictRunnable, IDLE_EVICT_MS);
    return true;
  }

  /**
   * Acquires the parked warm codec if codec name, MIME type, resolution envelope, and live Surface
   * all match within {@value #IDLE_EVICT_MS} ms. Returns {@code null} on any mismatch.
   */
  @Nullable
  public static synchronized MediaCodec acquire(
      @Nullable String codecName,
      @Nullable String mimeType,
      int width,
      int height,
      @Nullable Surface surface) {
    if (sCodec == null || codecName == null || mimeType == null || surface == null || !surface.isValid()) {
      return null;
    }
    long age = SystemClock.elapsedRealtime() - sStoredAtMs;
    boolean match = age <= IDLE_EVICT_MS
        && codecName.equals(sCodecName)
        && mimeType.equals(sMimeType)
        && width <= sMaxWidth
        && height <= sMaxHeight
        && System.identityHashCode(surface) == sSurfaceIdentityHash;
    if (!match) {
      releaseLocked();
      return null;
    }
    MediaCodec hit = sCodec;
    clearFieldsLocked();
    if (sEvictHandler != null) {
      sEvictHandler.removeCallbacks(sEvictRunnable);
    }
    sHitCount++;
    return hit;
  }

  /** Deterministically tears down any parked codec (called on surface destroy / Activity stop). */
  public static synchronized void releaseAll() {
    if (sEvictHandler != null) {
      sEvictHandler.removeCallbacks(sEvictRunnable);
    }
    releaseLocked();
  }

  public static synchronized int getHitCount() {
    return sHitCount;
  }

  private static void releaseLocked() {
    MediaCodec toClose = sCodec;
    clearFieldsLocked();
    if (toClose != null) {
      try {
        toClose.stop();
      } catch (Throwable ignored) {
      }
      try {
        toClose.release();
      } catch (Throwable ignored) {
      }
    }
  }

  private static void clearFieldsLocked() {
    sCodec = null;
    sCodecName = null;
    sMimeType = null;
    sMaxWidth = 0;
    sMaxHeight = 0;
    sSurfaceIdentityHash = 0;
    sStoredAtMs = 0L;
  }
}
