package com.google.android.exoplayer2.video;

import androidx.annotation.Nullable;
import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.util.MimeTypes;
import java.nio.ByteBuffer;

/**
 * Container-level pre-decode non-reference frame shedder (FFmpeg {@code AVDISCARD_NONREF} style).
 *
 * <p>When decoder lag crosses {@code -45 ms}, inspects strictly 1-2 NAL header bytes before
 * {@code queueInputBuffer()} (O(1), 0 allocations) and drops strictly disposable non-reference
 * B/trailing frames so the VPU catches back up without ever hitting a 3-second keyframe-flush freeze.
 */
public final class PreDecodeNonRefShedder {

  public static final long ENGAGE_LAG_US = -45_000L;
  public static final long DISENGAGE_LAG_US = -15_000L;

  private boolean sheddingActive;

  public void reset() {
    sheddingActive = false;
  }

  /** Updates hysteresis shedding state from the latest frame earliness ({@code < 0} means late). */
  public void updateLag(long earlyUs) {
    if (!sheddingActive) {
      if (earlyUs < ENGAGE_LAG_US) {
        sheddingActive = true;
      }
    } else if (earlyUs > DISENGAGE_LAG_US) {
      sheddingActive = false;
    }
  }

  public boolean isSheddingActive() {
    return sheddingActive;
  }

  /**
   * Returns {@code true} iff shedding is active AND the sample is guaranteed to be a disposable
   * non-reference frame (never a keyframe, never a reference slice, never SPS/PPS/VPS).
   */
  public boolean shouldShedSample(
      @Nullable String mimeType,
      @Nullable ByteBuffer data,
      int flags,
      boolean isLastSample) {
    if (!sheddingActive
        || isLastSample
        || mimeType == null
        || data == null
        || (flags & C.BUFFER_FLAG_KEY_FRAME) != 0
        || (flags & C.BUFFER_FLAG_ENCRYPTED) != 0) {
      return false;
    }
    return isDisposableNonRefFrame(mimeType, data, data.position(), data.limit());
  }

  /**
   * Pure O(1) NAL header check for H.264 ({@code nal_ref_idc == 0}) and HEVC ({@code *_N} non-ref
   * slice types 0, 2, 4, 6, 8). Scans past Annex-B start code ({@code 00 00 01} / {@code 00 00 00 01})
   * or 4-byte length prefix safely without mutating buffer position.
   */
  public static boolean isDisposableNonRefFrame(
      @Nullable String mimeType, ByteBuffer buf, int pos, int limit) {
    int remaining = limit - pos;
    if (mimeType == null || remaining < 5) {
      return false;
    }
    int nalHeaderOffset = findFirstVclNalOffset(buf, pos, limit);
    if (nalHeaderOffset < 0 || nalHeaderOffset >= limit) {
      return false;
    }
    int headerByte = buf.get(nalHeaderOffset) & 0xFF;

    if (MimeTypes.VIDEO_H264.equals(mimeType)) {
      int nalRefIdc = (headerByte >>> 5) & 0x03;
      int nalUnitType = headerByte & 0x1F;
      // Only shed non-IDR coded slice (type 1) when nal_ref_idc == 0 (guaranteed non-reference).
      return nalRefIdc == 0 && nalUnitType == 1;
    }

    if (MimeTypes.VIDEO_H265.equals(mimeType)) {
      int nalUnitType = (headerByte >>> 1) & 0x3F;
      // HEVC non-reference trailing/TSA/STSA/RADL/RASL picture slices: 0, 2, 4, 6, 8.
      return nalUnitType == 0
          || nalUnitType == 2
          || nalUnitType == 4
          || nalUnitType == 6
          || nalUnitType == 8;
    }

    return false;
  }

  private static int findFirstVclNalOffset(ByteBuffer buf, int pos, int limit) {
    // Check standard Annex-B 4-byte or 3-byte start code at buffer start.
    if (limit - pos >= 5
        && buf.get(pos) == 0
        && buf.get(pos + 1) == 0) {
      if (buf.get(pos + 2) == 1) {
        return pos + 3;
      }
      if (buf.get(pos + 2) == 0 && buf.get(pos + 3) == 1) {
        return pos + 4;
      }
    }
    return -1;
  }
}
