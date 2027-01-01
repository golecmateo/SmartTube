package com.google.android.exoplayer2.upstream;

import android.os.SystemClock;
import androidx.annotation.Nullable;
import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.util.QuartzTelemetryRing;
import java.io.ByteArrayInputStream;
import java.io.InputStream;

/**
 * Net-Zero-RAM 1-Slot First-GOP Pre-Buffer Cache (<= 900 KB).
 *
 * <p>Populated strictly during the final draining tail of Video N (when Video N's own ExoPlayer
 * buffer has drained ~4-5 MB down toward 0) so peak RAM stays flat while Video N+1's first
 * init+GOP range is served in < 0.1 ms with 0 TCP/TLS RTT. Cleared immediately on full consume,
 * TTL expiry, or memory trim.
 */
public final class PreStagedGopCache {

  public static final int MAX_GOP_BYTES = 900 * 1024;
  public static final long TTL_MS = 45_000L;

  private static final Object LOCK = new Object();
  @Nullable private static String sUrl;
  @Nullable private static byte[] sData;
  private static int sLength;
  private static long sStoredAtMs;

  private PreStagedGopCache() {}

  public static final class Slice {
    public final InputStream stream;
    public final int length;

    Slice(InputStream stream, int length) {
      this.stream = stream;
      this.length = length;
    }
  }

  /** Stores up to {@link #MAX_GOP_BYTES} of initial bytes (offset 0) for one upcoming media URL. */
  public static boolean put(@Nullable String url, @Nullable byte[] data, int length) {
    if (url == null || url.isEmpty() || data == null || length <= 0 || length > MAX_GOP_BYTES || length > data.length) {
      return false;
    }
    synchronized (LOCK) {
      sUrl = url;
      sData = data;
      sLength = length;
      sStoredAtMs = SystemClock.elapsedRealtime();
      return true;
    }
  }

  /**
   * Returns a zero-network {@link Slice} if {@code url} matches the staged 1-slot buffer and the
   * requested range {@code [position, position + length)} lies entirely within {@code [0, sLength)}.
   * Releases the underlying buffer once a read reaches the end of the staged window.
   */
  @Nullable
  public static Slice consumeSlice(@Nullable String url, long position, long length) {
    if (url == null || position < 0L || length == C.LENGTH_UNSET || length <= 0L) {
      return null;
    }
    synchronized (LOCK) {
      if (sData == null || sUrl == null || !sUrl.equals(url)) {
        return null;
      }
      long ageMs = SystemClock.elapsedRealtime() - sStoredAtMs;
      if (ageMs < 0L || ageMs > TTL_MS) {
        clearLocked();
        return null;
      }
      long end = position + length;
      if (end > sLength) {
        return null;
      }
      byte[] buf = sData;
      int off = (int) position;
      int len = (int) length;
      if (end >= sLength) {
        // Consumed through end of staged window — release reference immediately for zero tail RAM.
        clearLocked();
      }
      QuartzTelemetryRing.getInstance().recordPreGopHit();
      return new Slice(new ByteArrayInputStream(buf, off, len), len);
    }
  }

  public static int getCachedBytes() {
    synchronized (LOCK) {
      return sData != null ? sLength : 0;
    }
  }

  public static void clear() {
    synchronized (LOCK) {
      clearLocked();
    }
  }

  private static void clearLocked() {
    sUrl = null;
    sData = null;
    sLength = 0;
    sStoredAtMs = 0L;
  }
}
