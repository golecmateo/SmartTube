package com.google.android.exoplayer2.util;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Fixed-capacity off-heap {@link ByteBuffer} slab pool keeping Dalvik {@code .Heap} flat during
 * high-bitrate 4K60 SABR/UMP streaming and avoiding JNI heap-pinning copies.
 *
 * <p>Holds at most 4 slabs (256 KB) on low-RAM TVs or 8 slabs (512 KB) on >= 2 GB TVs, and
 * supports deterministic {@link #trim()} on playback release.
 */
public final class DirectBufferPool {
  public static final int DEFAULT_SLAB_BYTES = 64 * 1024;

  private final ByteBuffer[] ring;
  private final int slabBytes;
  private int count;

  public DirectBufferPool(int maxSlabs, int slabBytes) {
    int cap = Math.max(1, Math.min(16, maxSlabs));
    this.ring = new ByteBuffer[cap];
    this.slabBytes = Math.max(4096, slabBytes);
  }

  public static DirectBufferPool createDefault(boolean isLowRamDevice) {
    return new DirectBufferPool(isLowRamDevice ? 4 : 8, DEFAULT_SLAB_BYTES);
  }

  public synchronized ByteBuffer acquire() {
    if (count > 0) {
      ByteBuffer buf = ring[--count];
      ring[count] = null;
      buf.clear();
      return buf;
    }
    return ByteBuffer.allocateDirect(slabBytes).order(ByteOrder.nativeOrder());
  }

  public synchronized void release(ByteBuffer buf) {
    if (buf == null || !buf.isDirect() || buf.capacity() != slabBytes) {
      return;
    }
    if (count < ring.length) {
      buf.clear();
      ring[count++] = buf;
    }
  }

  public synchronized void trim() {
    for (int i = 0; i < count; i++) {
      ring[i] = null;
    }
    count = 0;
  }

  public synchronized int pooledCount() {
    return count;
  }

  public int slabBytes() {
    return slabBytes;
  }
}
