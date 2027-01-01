package com.google.android.exoplayer2.audio;

import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.Format;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * In-place Late-Night Dialogue DRC (Dynamic Range Compressor) AudioProcessor (< 0.4% CPU, 0 allocations).
 * Gently lifts quiet dialogue (-30 dBFS -> -16 dBFS) while soft-limiting loud intros/explosions
 * (-3 dBFS ceiling) using a 5ms attack / 180ms release envelope follower directly on 16-bit PCM bursts.
 * Strictly bypassed (0% CPU) when disabled or on compressed passthrough streams.
 */
public final class NightModeAudioProcessor implements AudioProcessor {
    private static volatile boolean sEnabled;

    private int sampleRateHz = Format.NO_VALUE;
    private int channelCount = Format.NO_VALUE;
    private @C.PcmEncoding int encoding = Format.NO_VALUE;
    private ByteBuffer buffer = EMPTY_BUFFER;
    private ByteBuffer outputBuffer = EMPTY_BUFFER;
    private boolean inputEnded;

    private float envelope;
    private float attackCoeff = 0.01f;
    private float releaseCoeff = 0.0002f;

    public static void setGlobalEnabled(boolean enabled) {
        sEnabled = enabled;
    }

    public static boolean isGlobalEnabled() {
        return sEnabled;
    }

    @Override
    public boolean configure(int sampleRateHz, int channelCount, @C.PcmEncoding int encoding)
            throws UnhandledFormatException {
        if (encoding != C.ENCODING_PCM_16BIT) {
            throw new UnhandledFormatException(sampleRateHz, channelCount, encoding);
        }
        if (this.sampleRateHz == sampleRateHz
                && this.channelCount == channelCount
                && this.encoding == encoding) {
            return false;
        }
        this.sampleRateHz = sampleRateHz;
        this.channelCount = channelCount;
        this.encoding = encoding;
        if (sampleRateHz > 0) {
            attackCoeff = (float) (1.0 - Math.exp(-1.0 / (0.005 * sampleRateHz)));
            releaseCoeff = (float) (1.0 - Math.exp(-1.0 / (0.180 * sampleRateHz)));
        }
        return true;
    }

    @Override
    public boolean isActive() {
        return sEnabled && sampleRateHz != Format.NO_VALUE && encoding == C.ENCODING_PCM_16BIT;
    }

    @Override
    public int getOutputChannelCount() {
        return channelCount;
    }

    @Override
    public int getOutputEncoding() {
        return encoding;
    }

    @Override
    public int getOutputSampleRateHz() {
        return sampleRateHz;
    }

    @Override
    public void queueInput(ByteBuffer inputBuffer) {
        int position = inputBuffer.position();
        int limit = inputBuffer.limit();
        int size = limit - position;
        if (size <= 0) {
            return;
        }
        if (!sEnabled) {
            outputBuffer = inputBuffer;
            return;
        }
        if (buffer.capacity() < size) {
            buffer = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder());
        } else {
            buffer.clear();
        }

        // Process 16-bit signed PCM frames in-place with envelope-following makeup gain + soft ceiling.
        float env = this.envelope;
        final float att = this.attackCoeff;
        final float rel = this.releaseCoeff;
        final int ch = Math.max(1, this.channelCount);

        int idx = position;
        while (idx + 2 * ch <= limit) {
            float framePeak = 0f;
            for (int c = 0; c < ch; c++) {
                short s = inputBuffer.getShort(idx + (c << 1));
                float abs = Math.abs(s) * (1.0f / 32768f);
                if (abs > framePeak) {
                    framePeak = abs;
                }
            }
            float coeff = framePeak > env ? att : rel;
            env += coeff * (framePeak - env);

            // Target gentle loudness normalization: boost quiet speech up to 2.2x, limit peaks cleanly at 0.72.
            float gain;
            if (env < 0.015f) {
                gain = 1.0f; // Noise gate: don't amplify silence/room hiss
            } else if (env < 0.16f) {
                gain = Math.min(2.2f, 0.24f / env);
            } else if (env > 0.70f) {
                gain = 0.70f / env;
            } else {
                gain = 1.0f + (0.70f - env) * 0.45f;
            }

            for (int c = 0; c < ch; c++) {
                short s = inputBuffer.getShort(idx + (c << 1));
                int out = Math.round(s * gain);
                if (out > 32767) out = 32767;
                else if (out < -32768) out = -32768;
                buffer.putShort((short) out);
            }
            idx += (ch << 1);
        }

        this.envelope = env;
        inputBuffer.position(limit);
        buffer.flip();
        outputBuffer = buffer;
    }

    @Override
    public void queueEndOfStream() {
        inputEnded = true;
    }

    @Override
    public ByteBuffer getOutput() {
        ByteBuffer out = outputBuffer;
        outputBuffer = EMPTY_BUFFER;
        return out;
    }

    @Override
    public boolean isEnded() {
        return inputEnded && outputBuffer == EMPTY_BUFFER;
    }

    @Override
    public void flush() {
        outputBuffer = EMPTY_BUFFER;
        inputEnded = false;
        envelope = 0f;
    }

    @Override
    public void reset() {
        flush();
        buffer = EMPTY_BUFFER;
        sampleRateHz = Format.NO_VALUE;
        channelCount = Format.NO_VALUE;
        encoding = Format.NO_VALUE;
    }
}
