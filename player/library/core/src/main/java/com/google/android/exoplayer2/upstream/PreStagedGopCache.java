package com.google.android.exoplayer2.upstream;

import android.os.SystemClock;
import androidx.annotation.Nullable;
import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.util.QuartzTelemetryRing;
import java.io.ByteArrayInputStream;
import java.io.InputStream;

/**
 * Net-Zero-RAM 1-Slot First-GOP & SABR Pre-Buffer Cache (<= 900 KB shared ceiling).
 *
 * <p>Supports both direct/DASH range prefixes (for Video N+1 autoplay) and complete-UMP-boundary
 * SABR POST responses (for Video N+1 SABR autoplay and RTT-adaptive SponsorBlock post-skip
 * pre-buffering). Both paths share a single {@link #MAX_GOP_BYTES} slot so total staged memory
 * never exceeds 900 KB and is released immediately on consume, TTL expiry, or memory trim.
 */
public final class PreStagedGopCache {

  public static final int MAX_GOP_BYTES = 900 * 1024;
  public static final long TTL_MS = 45_000L;
  public static final long SABR_TTL_MS = 30_000L;

  private static final Object LOCK = new Object();
  @Nullable private static String sUrl;
  @Nullable private static byte[] sData;
  private static int sLength;
  private static long sStoredAtMs;
  private static boolean sIsSabrSlot;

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
      sIsSabrSlot = false;
      return true;
    }
  }

  /**
   * Stores a SABR UMP response (trimmed cleanly to the last complete UMP part within {@code length}
   * and <= {@link #MAX_GOP_BYTES}) keyed by {@code cacheKey}.
   */
  public static boolean putSabr(@Nullable String cacheKey, @Nullable byte[] umpBytes, int length) {
    if (cacheKey == null || cacheKey.isEmpty() || umpBytes == null || length <= 0
        || length > MAX_GOP_BYTES || length > umpBytes.length) {
      return false;
    }
    int cleanLen = trimToCompleteUmpBoundary(umpBytes, length);
    if (cleanLen <= 0) {
      return false;
    }
    synchronized (LOCK) {
      sUrl = cacheKey;
      sData = umpBytes;
      sLength = cleanLen;
      sStoredAtMs = SystemClock.elapsedRealtime();
      sIsSabrSlot = true;
      return true;
    }
  }

  /**
   * Consumes a pre-staged SABR UMP response matching {@code cacheKey} in 0 ms (single-use; evicts
   * the underlying byte array immediately for zero tail RAM).
   */
  @Nullable
  public static Slice consumeSabr(@Nullable String cacheKey) {
    if (cacheKey == null || cacheKey.isEmpty()) {
      return null;
    }
    synchronized (LOCK) {
      if (!sIsSabrSlot || sData == null || sUrl == null || !sUrl.equals(cacheKey)) {
        return null;
      }
      long ageMs = SystemClock.elapsedRealtime() - sStoredAtMs;
      if (ageMs < 0L || ageMs > SABR_TTL_MS) {
        clearLocked();
        return null;
      }
      byte[] buf = sData;
      int len = sLength;
      clearLocked();
      QuartzTelemetryRing.getInstance().recordPreGopHit();
      return new Slice(new ByteArrayInputStream(buf, 0, len), len);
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
      if (sIsSabrSlot || sData == null || sUrl == null || !sUrl.equals(url)) {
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

  /**
   * Walks YouTube UMP part headers ({@code varint(partId), varint(partSize), payload[partSize]})
   * with zero allocations and returns the byte offset immediately after the last complete UMP part
   * inside {@code [0, length)}. Guarantees {@code UMPDecoder} never sees a truncated mid-part EOF.
   */
  public static int trimToCompleteUmpBoundary(@Nullable byte[] buf, int length) {
    if (buf == null || length <= 0 || length > buf.length) {
      return 0;
    }
    int pos = 0;
    int lastCompleteEnd = 0;
    while (pos < length) {
      int idLen = umpVarIntSize(buf[pos] & 0xFF);
      if (pos + idLen > length) {
        break;
      }
      pos += idLen;
      if (pos >= length) {
        break;
      }
      int sizeLen = umpVarIntSize(buf[pos] & 0xFF);
      if (pos + sizeLen > length) {
        break;
      }
      long partSize = decodeUmpVarInt(buf, pos, sizeLen);
      pos += sizeLen;
      if (partSize < 0L || partSize > (length - pos)) {
        break;
      }
      pos += (int) partSize;
      lastCompleteEnd = pos;
    }
    return lastCompleteEnd;
  }

  private static int umpVarIntSize(int firstByte) {
    int clz = Integer.numberOfLeadingZeros(~((firstByte & 0xFF) << 24));
    return clz >= 4 ? 5 : (clz + 1);
  }

  private static long decodeUmpVarInt(byte[] buf, int offset, int size) {
    int first = buf[offset] & 0xFF;
    if (size == 1) {
      return first;
    }
    long result = 0L;
    int shift = 0;
    if (size != 5) {
      shift = 8 - size;
      result = first & ((1 << shift) - 1);
    }
    for (int i = 1; i < size; i++) {
      result |= ((long) (buf[offset + i] & 0xFF)) << shift;
      shift += 8;
    }
    return result;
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
    sIsSabrSlot = false;
  }
}
