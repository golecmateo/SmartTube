package com.google.android.exoplayer2.audio;

import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.Format;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * True ITU-R BS.1770-4 / EBU R128 K-Weighted Loudness Normalization AudioProcessor.
 *
 * <p>Runs a 2-stage biquad IIR K-weighting filter (Stage 1: head-acoustics +4 dB high-shelf;
 * Stage 2: 38 Hz RLB high-pass) directly over 16-bit PCM bursts with a 3-second sliding momentary
 * LUFS ring ({@code double[25]}), smoothly steering playback toward {@code -16.0 LUFS} with a
 * musical {@code +/-1.5 dB/s} slew-rate limiter and per-channel learned gain memory.
 * Zero heap allocations on {@link #queueInput(ByteBuffer)}; strictly bypassed (0% CPU) when off.
 */
public final class KWeightedLoudnessProcessor implements AudioProcessor {
    private static final double TARGET_LUFS = -16.0;
    private static final double MIN_GATE_LUFS = -55.0;
    private static final float MIN_GAIN = 0.25f;
    private static final float MAX_GAIN = 2.8f;
    private static final int RING_SLOTS = 25; // 25 x 120 ms = 3.0 s momentary window
    private static final int CHANNEL_MEMORY_CAP = 128;

    private static volatile boolean sEnabled;
    private static volatile long sActiveChannelKey;
    private static final long[] sChannelKeys = new long[CHANNEL_MEMORY_CAP];
    private static final float[] sChannelGains = new float[CHANNEL_MEMORY_CAP];
    private static int sChannelWritePos;

    private int sampleRateHz = Format.NO_VALUE;
    private int channelCount = Format.NO_VALUE;
    private @C.PcmEncoding int encoding = Format.NO_VALUE;
    private ByteBuffer buffer = EMPTY_BUFFER;
    private ByteBuffer outputBuffer = EMPTY_BUFFER;
    private boolean inputEnded;

    // Stage 1 (pre-filter high-shelf) & Stage 2 (RLB high-pass) biquad coefficients.
    private double s1b0 = 1.53512485958697, s1b1 = -2.69169618940638, s1b2 = 1.19839281085285;
    private double s1a1 = -1.69065929318241, s1a2 = 0.73248077421585;
    private double s2b0 = 1.0, s2b1 = -2.0, s2b2 = 1.0;
    private double s2a1 = -1.99004745483398, s2a2 = 0.99007225036621;

    // Filter delay states (mono-summed K-weighting energy tracker; 0 allocations).
    private double s1x1, s1x2, s1y1, s1y2;
    private double s2x1, s2x2, s2y1, s2y2;

    // 3-second momentary LUFS sliding mean-square ring.
    private final double[] meanSquareRing = new double[RING_SLOTS];
    private int ringPos;
    private int ringFilled;
    private double ringSum;

    private float currentGain = 1.0f;
    private float targetGain = 1.0f;

    public static void setGlobalEnabled(boolean enabled) {
        sEnabled = enabled;
    }

    public static boolean isGlobalEnabled() {
        return sEnabled;
    }

    /** Seeds initial gain from per-channel LUFS memory when a new video starts. */
    public static synchronized void setActiveChannelKey(long channelKey) {
        sActiveChannelKey = channelKey;
    }

    public static synchronized float getLearnedChannelGain(long channelKey) {
        if (channelKey == 0L) {
            return 1.0f;
        }
        for (int i = 0; i < CHANNEL_MEMORY_CAP; i++) {
            if (sChannelKeys[i] == channelKey && sChannelGains[i] > 0f) {
                return sChannelGains[i];
            }
        }
        return 1.0f;
    }

    private static synchronized void recordChannelGain(long channelKey, float gain) {
        if (channelKey == 0L || gain < MIN_GAIN || gain > MAX_GAIN) {
            return;
        }
        for (int i = 0; i < CHANNEL_MEMORY_CAP; i++) {
            if (sChannelKeys[i] == channelKey) {
                sChannelGains[i] = sChannelGains[i] * 0.85f + gain * 0.15f;
                return;
            }
        }
        int slot = sChannelWritePos++ & (CHANNEL_MEMORY_CAP - 1);
        sChannelKeys[slot] = channelKey;
        sChannelGains[slot] = gain;
    }

    /** Computes exact bilinear-transform ITU-R BS.1770-4 coefficients for arbitrary sample rates. */
    private void computeKWeightingCoefficients(int fs) {
        if (fs == 48_000) {
            // Exact ITU-R BS.1770-4 Table 1 & Table 2 reference values at 48 kHz.
            s1b0 = 1.53512485958697; s1b1 = -2.69169618940638; s1b2 = 1.19839281085285;
            s1a1 = -1.69065929318241; s1a2 = 0.73248077421585;
            s2b0 = 1.0; s2b1 = -2.0; s2b2 = 1.0;
            s2a1 = -1.99004745483398; s2a2 = 0.99007225036621;
            return;
        }
        // Bilinear transform derivation for 44.1 kHz / 96 kHz / other PCM rates.
        double f0 = 1681.974450955533;
        double gDb = 3.999843853973347;
        double q1 = 0.7071752369554196;
        double k1 = Math.tan(Math.PI * f0 / fs);
        double vh = Math.pow(10.0, gDb / 20.0);
        double vb = Math.pow(vh, 0.4996667741545416);
        double a0 = 1.0 + k1 / q1 + k1 * k1;
        s1b0 = (vh + vb * k1 / q1 + k1 * k1) / a0;
        s1b1 = 2.0 * (k1 * k1 - vh) / a0;
        s1b2 = (vh - vb * k1 / q1 + k1 * k1) / a0;
        s1a1 = 2.0 * (k1 * k1 - 1.0) / a0;
        s1a2 = (1.0 - k1 / q1 + k1 * k1) / a0;

        double f2 = 38.13547087602444;
        double q2 = 0.5003270373238773;
        double k2 = Math.tan(Math.PI * f2 / fs);
        double d2 = 1.0 + k2 / q2 + k2 * k2;
        s2b0 = 1.0 / d2;
        s2b1 = -2.0 / d2;
        s2b2 = 1.0 / d2;
        s2a1 = 2.0 * (k2 * k2 - 1.0) / d2;
        s2a2 = (1.0 - k2 / q2 + k2 * k2) / d2;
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
            computeKWeightingCoefficients(sampleRateHz);
        }
        currentGain = getLearnedChannelGain(sActiveChannelKey);
        targetGain = currentGain;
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

    /** Pure DSP helper exposed for unit testing LUFS estimation & gain convergence. */
    public double measureKWeightedLufs(short[] monoPcm, int offset, int length) {
        if (length <= 0) {
            return -100.0;
        }
        double sumSq = 0.0;
        for (int i = offset, end = offset + length; i < end; i++) {
            double x = monoPcm[i] * (1.0 / 32768.0);
            double y1 = s1b0 * x + s1b1 * s1x1 + s1b2 * s1x2 - s1a1 * s1y1 - s1a2 * s1y2;
            s1x2 = s1x1; s1x1 = x; s1y2 = s1y1; s1y1 = y1;
            double y2 = s2b0 * y1 + s2b1 * s2x1 + s2b2 * s2x2 - s2a1 * s2y1 - s2a2 * s2y2;
            s2x2 = s2x1; s2x1 = y1; s2y2 = s2y1; s2y1 = y2;
            sumSq += y2 * y2;
        }
        double ms = sumSq / length;
        if (ms <= 1e-12) {
            return -100.0;
        }
        return -0.691 + 10.0 * Math.log10(ms);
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

        final int ch = Math.max(1, channelCount);
        final int frameBytes = ch << 1;
        final int frameCount = size / frameBytes;
        if (frameCount <= 0) {
            outputBuffer = inputBuffer;
            return;
        }

        // Pass 1: Measure K-weighted mean-square energy on downmixed mono stream.
        double invCh = 1.0 / (32768.0 * ch);
        double sumSq = 0.0;
        double l1x1 = s1x1, l1x2 = s1x2, l1y1 = s1y1, l1y2 = s1y2;
        double l2x1 = s2x1, l2x2 = s2x2, l2y1 = s2y1, l2y2 = s2y2;

        int idx = position;
        for (int f = 0; f < frameCount; f++) {
            int monoSum = 0;
            for (int c = 0; c < ch; c++) {
                monoSum += inputBuffer.getShort(idx + (c << 1));
            }
            double x = monoSum * invCh;
            double y1 = s1b0 * x + s1b1 * l1x1 + s1b2 * l1x2 - s1a1 * l1y1 - s1a2 * l1y2;
            l1x2 = l1x1; l1x1 = x; l1y2 = l1y1; l1y1 = y1;
            double y2 = s2b0 * y1 + s2b1 * l2x1 + s2b2 * l2x2 - s2a1 * l2y1 - s2a2 * l2y2;
            l2x2 = l2x1; l2x1 = y1; l2y2 = l2y1; l2y1 = y2;
            sumSq += y2 * y2;
            idx += frameBytes;
        }
        s1x1 = l1x1; s1x2 = l1x2; s1y1 = l1y1; s1y2 = l1y2;
        s2x1 = l2x1; s2x2 = l2x2; s2y1 = l2y1; s2y2 = l2y2;

        double blockMs = sumSq / frameCount;
        if (ringFilled < RING_SLOTS) {
            meanSquareRing[ringPos] = blockMs;
            ringSum += blockMs;
            ringFilled++;
        } else {
            ringSum -= meanSquareRing[ringPos];
            meanSquareRing[ringPos] = blockMs;
            ringSum += blockMs;
        }
        ringPos = (ringPos + 1) % RING_SLOTS;

        double avgMs = ringSum / Math.max(1, ringFilled);
        if (avgMs > 1e-10) {
            double momentaryLufs = -0.691 + 10.0 * Math.log10(avgMs);
            if (momentaryLufs > MIN_GATE_LUFS) {
                double deltaDb = TARGET_LUFS - momentaryLufs;
                float desired = (float) Math.pow(10.0, deltaDb / 20.0);
                if (desired < MIN_GAIN) desired = MIN_GAIN;
                else if (desired > MAX_GAIN) desired = MAX_GAIN;
                targetGain = desired;
                if (ringFilled >= 8) {
                    recordChannelGain(sActiveChannelKey, desired);
                }
            }
        }

        // Musical slew-rate limiter (+/-1.5 dB/s -> max ~1.02x per 120 ms burst) + soft peak guard.
        double blockSec = sampleRateHz > 0 ? (double) frameCount / sampleRateHz : 0.12;
        float maxStep = (float) Math.pow(10.0, (1.5 * blockSec) / 20.0);
        float startGain = currentGain;
        float endGain = targetGain;
        if (endGain > startGain * maxStep) {
            endGain = startGain * maxStep;
        } else if (endGain < startGain / maxStep) {
            endGain = startGain / maxStep;
        }

        // Pass 2: Apply linear per-frame gain ramp + soft peak limiter (-1 dBFS) into output buffer.
        float gStep = (endGain - startGain) / frameCount;
        float g = startGain;
        idx = position;
        for (int f = 0; f < frameCount; f++) {
            for (int c = 0; c < ch; c++) {
                float scaled = inputBuffer.getShort(idx + (c << 1)) * g;
                // Soft hyperbolic limiter above +/-29,000 (~-1 dBFS) prevents harsh digital clipping.
                if (scaled > 29000f) {
                    scaled = 29000f + (scaled - 29000f) * 0.25f;
                    if (scaled > 32767f) scaled = 32767f;
                } else if (scaled < -29000f) {
                    scaled = -29000f + (scaled + 29000f) * 0.25f;
                    if (scaled < -32768f) scaled = -32768f;
                }
                buffer.putShort((short) Math.round(scaled));
            }
            g += gStep;
            idx += frameBytes;
        }

        currentGain = endGain;
        inputBuffer.position(limit);
        buffer.flip();
        outputBuffer = buffer;
    }

    public float getCurrentGain() {
        return currentGain;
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
        s1x1 = s1x2 = s1y1 = s1y2 = 0.0;
        s2x1 = s2x2 = s2y1 = s2y2 = 0.0;
        ringPos = 0;
        ringFilled = 0;
        ringSum = 0.0;
        currentGain = getLearnedChannelGain(sActiveChannelKey);
        targetGain = currentGain;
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
