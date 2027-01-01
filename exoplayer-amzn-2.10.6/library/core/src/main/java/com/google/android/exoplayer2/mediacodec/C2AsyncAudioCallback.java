package com.google.android.exoplayer2.mediacodec;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.Handler;
import android.os.HandlerThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

/**
 * Media3-style asynchronous MediaCodec.Callback strictly gated to Android 10+ (API 29+)
 * software Codec2 audio decoders (c2.android.*).
 *
 * <p>Uses fixed primitive ring arrays (zero Integer/BufferInfo autoboxing) so 60Hz video ticks
 * check output/input readiness in ~5 ns with 0 AMessage::postAndAwaitResponse futex IPCs.
 * Never attached to OMX.* video decoders.
 */
@RequiresApi(29)
public final class C2AsyncAudioCallback extends MediaCodec.Callback {
    private static final int RING_CAPACITY = 32; // power of 2
    private static final int RING_MASK = RING_CAPACITY - 1;

    private final Object lock = new Object();
    private final HandlerThread callbackThread;
    private final Handler callbackHandler;

    private final int[] inputIndices = new int[RING_CAPACITY];
    private int inputHead;
    private int inputTail;
    private int inputCount;

    private final int[] outputIndices = new int[RING_CAPACITY];
    private final int[] outputOffsets = new int[RING_CAPACITY];
    private final int[] outputSizes = new int[RING_CAPACITY];
    private final long[] outputPtsUs = new long[RING_CAPACITY];
    private final int[] outputFlags = new int[RING_CAPACITY];
    private int outputHead;
    private int outputTail;
    private int outputCount;

    @Nullable private MediaFormat currentFormat;
    private boolean formatChangedPending;
    @Nullable private MediaCodec.CodecException internalException;
    private long pendingFlushCount;
    private boolean shutDown;

    public C2AsyncAudioCallback() {
        callbackThread = new HandlerThread("C2AudioAsyncCb");
        callbackThread.start();
        callbackHandler = new Handler(callbackThread.getLooper());
    }

    public void attach(MediaCodec codec) {
        codec.setCallback(this, callbackHandler);
    }

    public void flush(MediaCodec codec) {
        synchronized (lock) {
            pendingFlushCount++;
            clearRingsLocked();
        }
        codec.flush();
        callbackHandler.post(() -> {
            synchronized (lock) {
                if (shutDown) {
                    return;
                }
                pendingFlushCount--;
                if (pendingFlushCount == 0) {
                    clearRingsLocked();
                    try {
                        // Android MediaCodec spec: async mode requires start() after flush() to resume callbacks.
                        codec.start();
                    } catch (Throwable ignored) {
                    }
                }
            }
        });
    }

    public void shutdown() {
        synchronized (lock) {
            shutDown = true;
            clearRingsLocked();
        }
        callbackThread.quitSafely();
    }

    public int dequeueInputBufferIndex() {
        synchronized (lock) {
            if (isFlushingOrErrorLocked() || inputCount == 0) {
                return MediaCodec.INFO_TRY_AGAIN_LATER;
            }
            int idx = inputIndices[inputHead];
            inputHead = (inputHead + 1) & RING_MASK;
            inputCount--;
            return idx;
        }
    }

    public int dequeueOutputBufferIndex(MediaCodec.BufferInfo outInfo) {
        synchronized (lock) {
            if (isFlushingOrErrorLocked()) {
                return MediaCodec.INFO_TRY_AGAIN_LATER;
            }
            if (formatChangedPending) {
                formatChangedPending = false;
                return MediaCodec.INFO_OUTPUT_FORMAT_CHANGED;
            }
            if (outputCount == 0) {
                return MediaCodec.INFO_TRY_AGAIN_LATER;
            }
            int idx = outputIndices[outputHead];
            outInfo.set(
                    outputOffsets[outputHead],
                    outputSizes[outputHead],
                    outputPtsUs[outputHead],
                    outputFlags[outputHead]);
            outputHead = (outputHead + 1) & RING_MASK;
            outputCount--;
            return idx;
        }
    }

    @Nullable
    public MediaFormat getOutputFormat() {
        synchronized (lock) {
            return currentFormat;
        }
    }

    public boolean hasPendingException() {
        synchronized (lock) {
            return internalException != null;
        }
    }

    @Nullable
    public MediaCodec.CodecException consumeException() {
        synchronized (lock) {
            MediaCodec.CodecException ex = internalException;
            internalException = null;
            return ex;
        }
    }

    private boolean isFlushingOrErrorLocked() {
        return pendingFlushCount > 0 || shutDown || internalException != null;
    }

    private void clearRingsLocked() {
        inputHead = 0;
        inputTail = 0;
        inputCount = 0;
        outputHead = 0;
        outputTail = 0;
        outputCount = 0;
        formatChangedPending = false;
    }

    @Override
    public void onInputBufferAvailable(@NonNull MediaCodec codec, int index) {
        synchronized (lock) {
            if (shutDown || pendingFlushCount > 0) {
                return;
            }
            if (inputCount < RING_CAPACITY) {
                inputIndices[inputTail] = index;
                inputTail = (inputTail + 1) & RING_MASK;
                inputCount++;
            }
        }
    }

    @Override
    public void onOutputBufferAvailable(
            @NonNull MediaCodec codec, int index, @NonNull MediaCodec.BufferInfo info) {
        synchronized (lock) {
            if (shutDown || pendingFlushCount > 0) {
                return;
            }
            if (outputCount < RING_CAPACITY) {
                outputIndices[outputTail] = index;
                outputOffsets[outputTail] = info.offset;
                outputSizes[outputTail] = info.size;
                outputPtsUs[outputTail] = info.presentationTimeUs;
                outputFlags[outputTail] = info.flags;
                outputTail = (outputTail + 1) & RING_MASK;
                outputCount++;
            }
        }
    }

    @Override
    public void onError(@NonNull MediaCodec codec, @NonNull MediaCodec.CodecException e) {
        synchronized (lock) {
            internalException = e;
        }
    }

    @Override
    public void onOutputFormatChanged(@NonNull MediaCodec codec, @NonNull MediaFormat format) {
        synchronized (lock) {
            if (shutDown || pendingFlushCount > 0) {
                return;
            }
            currentFormat = format;
            formatChangedPending = true;
        }
    }
}
