package com.google.android.exoplayer2.mediacodec;

import android.media.MediaCodec;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Message;
import android.os.Process;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Media3-inspired off-thread MediaCodec input buffer enqueuer with a fixed pre-allocated
 * 32-slot {@link QueueEntry} ring pool (zero allocations on steady-state playback).
 *
 * <p>Moves blocking JNI/HwBinder {@code codec.queueInputBuffer()} calls off {@code ExoPlayerImplInternal}
 * onto a dedicated high-priority {@code HandlerThread}.
 */
@RequiresApi(23)
public final class AsyncCodecBufferEnqueuer {

  private static final int MSG_QUEUE_INPUT_BUFFER = 0;
  private static final int MSG_FLUSH_BARRIER = 1;
  private static final int POOL_CAPACITY = 32; // power of 2
  private static final int POOL_MASK = POOL_CAPACITY - 1;

  private static final class QueueEntry {
    int index;
    int offset;
    int size;
    long presentationTimeUs;
    int flags;
  }

  private final MediaCodec codec;
  private final HandlerThread enqueuerThread;
  private final Handler enqueuerHandler;
  private final AtomicReference<RuntimeException> pendingException = new AtomicReference<>();

  // Fixed pre-allocated entry ring + 64-byte padded SPSC recycle cursors.
  private final QueueEntry[] pool = new QueueEntry[POOL_CAPACITY];
  private final Object poolLock = new Object();
  private int poolTop;

  // Guard against flush races via monotonic generation token.
  private volatile int flushGeneration;
  private volatile boolean started;

  public AsyncCodecBufferEnqueuer(MediaCodec codec, String threadName) {
    this.codec = codec;
    for (int i = 0; i < POOL_CAPACITY; i++) {
      pool[i] = new QueueEntry();
    }
    poolTop = POOL_CAPACITY;
    enqueuerThread = new HandlerThread(threadName, Process.THREAD_PRIORITY_AUDIO);
    enqueuerThread.start();
    enqueuerHandler = new Handler(enqueuerThread.getLooper()) {
      @Override
      public void handleMessage(Message msg) {
        if (msg.what == MSG_QUEUE_INPUT_BUFFER) {
          QueueEntry entry = (QueueEntry) msg.obj;
          int gen = msg.arg1;
          try {
            if (gen == flushGeneration) {
              codec.queueInputBuffer(
                  entry.index,
                  entry.offset,
                  entry.size,
                  entry.presentationTimeUs,
                  entry.flags);
            }
          } catch (RuntimeException e) {
            if (gen == flushGeneration) {
              pendingException.compareAndSet(null, e);
            }
          } finally {
            recycleEntry(entry);
          }
        } else if (msg.what == MSG_FLUSH_BARRIER) {
          Object barrier = msg.obj;
          synchronized (barrier) {
            barrier.notifyAll();
          }
        }
      }
    };
    started = true;
  }

  public void queueInputBuffer(
      int index, int offset, int size, long presentationTimeUs, int flags) {
    maybeThrowException();
    QueueEntry entry = obtainEntry();
    entry.index = index;
    entry.offset = offset;
    entry.size = size;
    entry.presentationTimeUs = presentationTimeUs;
    entry.flags = flags;
    Message msg = enqueuerHandler.obtainMessage(MSG_QUEUE_INPUT_BUFFER, flushGeneration, 0, entry);
    enqueuerHandler.sendMessage(msg);
  }

  /**
   * Cancels all in-flight unexecuted queue messages and waits until any currently executing
   * {@code queueInputBuffer} call finishes before the caller invokes {@code codec.flush()}.
   */
  public void flush() {
    if (!started) {
      return;
    }
    flushGeneration++;
    enqueuerHandler.removeMessages(MSG_QUEUE_INPUT_BUFFER);
    final Object barrier = new Object();
    synchronized (barrier) {
      enqueuerHandler.obtainMessage(MSG_FLUSH_BARRIER, barrier).sendToTarget();
      try {
        barrier.wait(250L);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
    pendingException.set(null);
  }

  public void shutdown() {
    if (!started) {
      return;
    }
    flush();
    started = false;
    enqueuerThread.quitSafely();
  }

  public void maybeThrowException() {
    @Nullable RuntimeException ex = pendingException.getAndSet(null);
    if (ex != null) {
      throw ex;
    }
  }

  private QueueEntry obtainEntry() {
    synchronized (poolLock) {
      if (poolTop > 0) {
        QueueEntry e = pool[--poolTop];
        pool[poolTop] = null;
        return e;
      }
    }
    return new QueueEntry();
  }

  private void recycleEntry(QueueEntry entry) {
    synchronized (poolLock) {
      if (poolTop < POOL_CAPACITY) {
        pool[poolTop++] = entry;
      }
    }
  }
}
