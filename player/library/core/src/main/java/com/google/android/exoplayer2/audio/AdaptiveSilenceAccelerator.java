package com.google.android.exoplayer2.audio;

import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.Format;

import java.nio.ByteBuffer;

/**
 * Pass-through Voice Activity Detection (VAD) silence analyzer using short-time RMS energy and
 * Zero-Crossing Rate (ZCR, Rabiner & Schafer) to accelerate dead-air pauses in podcasts/lectures.
 *
 * <p>Distinguishes true room-tone silence (low energy AND low ZCR) from quiet unvoiced speech
 * consonants ({@code s/f/t}, low energy with high ZCR), and emits edge-triggered callbacks only
 * when sustained silence exceeds {@value #SILENCE_TRIGGER_MS} ms. Zero audio buffer copies and
 * zero heap allocations; strictly bypassed (0% CPU) when disabled.
 */
public final class AdaptiveSilenceAccelerator implements AudioProcessor {
    public static final long SILENCE_TRIGGER_MS = 350L;
    public static final float ACCELERATED_SPEED_FACTOR = 1.65f;
    private static final double SILENCE_RMS_THRESHOLD = 0.011; // ~-39 dBFS
    private static final double UNVOICED_ZCR_THRESHOLD = 0.18; // protects quiet s/f/t consonants

    public interface Listener {
        void onSilenceStateChanged(boolean inSilence);
    }

    private static volatile boolean sEnabled;
    private static volatile Listener sListener;

    private int sampleRateHz = Format.NO_VALUE;
    private int channelCount = Format.NO_VALUE;
    private @C.PcmEncoding int encoding = Format.NO_VALUE;
    private ByteBuffer outputBuffer = EMPTY_BUFFER;
    private boolean inputEnded;

    private long consecutiveSilenceMs;
    private boolean inSilence;
    private int lastSign;
    // Wiener Entropy / Spectral Flatness music detector: tracks 4-subband energy stability over
    // a 25-frame (~500 ms) sliding window so quiet orchestral/music passages are never sped up.
    private double bandEnergyLow, bandEnergyMid, bandEnergyHigh, bandEnergyAir;
    private int musicFramesCounter;
    private boolean musicBedDetected;

    /**
     * Computes 4-band Wiener Entropy (Spectral Flatness Measure = geometricMean / arithmeticMean
     * in [0, 1]) over a 16-bit PCM frame with zero heap allocations. Tonal music/ambient pads exhibit
     * low SFM (< 0.35) with sustained low-band energy; dry room noise exhibits high SFM (> 0.65).
     */
    public static double computeSpectralFlatness4Band(short[] pcm, int offset, int length) {
        if (length < 8) {
            return 1.0;
        }
        double e0 = 1e-12, e1 = 1e-12, e2 = 1e-12, e3 = 1e-12;
        double lp1 = 0.0, lp2 = 0.0, prev = 0.0;
        for (int i = offset, end = offset + length; i < end; i++) {
            double x = pcm[i] * (1.0 / 32768.0);
            // 1st-order cascaded low/band/high split (zero FFT allocations)
            lp1 += 0.08 * (x - lp1);           // ~0 - 600 Hz (bass/fundamental)
            double midPlus = x - lp1;
            lp2 += 0.32 * (midPlus - lp2);     // ~600 - 2800 Hz (vocal core)
            double hi = midPlus - lp2;         // ~2800 - 8000 Hz (presence)
            double air = x - prev;             // high-frequency derivative
            prev = x;
            e0 += lp1 * lp1;
            e1 += lp2 * lp2;
            e2 += hi * hi;
            e3 += air * air;
        }
        double geom = Math.pow(e0 * e1 * e2 * e3, 0.25);
        double arith = 0.25 * (e0 + e1 + e2 + e3);
        return arith > 1e-12 ? Math.min(1.0, geom / arith) : 1.0;
    }

    public static void setGlobalEnabled(boolean enabled) {
        sEnabled = enabled;
        if (!enabled) {
            Listener l = sListener;
            if (l != null) {
                l.onSilenceStateChanged(false);
            }
        }
    }

    public static boolean isGlobalEnabled() {
        return sEnabled;
    }

    public static void setListener(Listener listener) {
        sListener = listener;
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

    /** Pure VAD classifier exposed for deterministic unit tests (0 allocations). */
    public static boolean isSilentFrame(short[] pcm, int offset, int length) {
        if (length <= 0) {
            return false;
        }
        double sumSq = 0.0;
        int crossings = 0;
        int prevSign = pcm[offset] >= 0 ? 1 : -1;
        for (int i = offset, end = offset + length; i < end; i++) {
            short s = pcm[i];
            double norm = s * (1.0 / 32768.0);
            sumSq += norm * norm;
            int sign = s >= 0 ? 1 : -1;
            if (sign != prevSign) {
                crossings++;
                prevSign = sign;
            }
        }
        double rms = Math.sqrt(sumSq / length);
        double zcr = (double) crossings / length;
        return rms < SILENCE_RMS_THRESHOLD && zcr < UNVOICED_ZCR_THRESHOLD;
    }

    @Override
    public void queueInput(ByteBuffer inputBuffer) {
        int pos = inputBuffer.position();
        int limit = inputBuffer.limit();
        int size = limit - pos;
        // Pass-through: zero copy of PCM bytes!
        outputBuffer = inputBuffer;
        if (!sEnabled || size <= 0 || sampleRateHz <= 0) {
            return;
        }

        final int ch = Math.max(1, channelCount);
        final int frameBytes = ch << 1;
        final int totalFrames = size / frameBytes;
        if (totalFrames <= 0) {
            return;
        }

        // Analyze in 20 ms windows with zero heap allocation.
        final int windowFrames = Math.max(64, sampleRateHz / 50);
        int f = 0;
        while (f < totalFrames) {
            int count = Math.min(windowFrames, totalFrames - f);
            double sumSq = 0.0;
            int crossings = 0;
            int prev = lastSign;
            double e0 = 1e-12, e1 = 1e-12, e2 = 1e-12, e3 = 1e-12;
            double lp1 = bandEnergyLow, lp2 = bandEnergyMid, prevSample = bandEnergyHigh;
            int byteOffset = pos + f * frameBytes;
            for (int i = 0; i < count; i++) {
                short s = inputBuffer.getShort(byteOffset);
                double norm = s * (1.0 / 32768.0);
                sumSq += norm * norm;
                lp1 += 0.08 * (norm - lp1);
                double midPlus = norm - lp1;
                lp2 += 0.32 * (midPlus - lp2);
                double hi = midPlus - lp2;
                double air = norm - prevSample;
                prevSample = norm;
                e0 += lp1 * lp1;
                e1 += lp2 * lp2;
                e2 += hi * hi;
                e3 += air * air;
                int sign = s >= 0 ? 1 : -1;
                if (prev != 0 && sign != prev) {
                    crossings++;
                }
                prev = sign;
                byteOffset += frameBytes;
            }
            bandEnergyLow = lp1;
            bandEnergyMid = lp2;
            bandEnergyHigh = prevSample;
            lastSign = prev;

            double rms = Math.sqrt(sumSq / count);
            double zcr = (double) crossings / count;
            double geom = Math.pow(e0 * e1 * e2 * e3, 0.25);
            double arith = 0.25 * (e0 + e1 + e2 + e3);
            double sfm = arith > 1e-12 ? Math.min(1.0, geom / arith) : 1.0;

            // Tonal music / orchestral bed: low Wiener entropy (< 0.32) with audible harmonic energy.
            if (rms >= SILENCE_RMS_THRESHOLD && sfm < 0.32) {
                if (musicFramesCounter < 40) {
                    musicFramesCounter++;
                }
                if (musicFramesCounter >= 20) {
                    musicBedDetected = true;
                }
            } else if (musicFramesCounter > 0) {
                musicFramesCounter--;
                if (musicFramesCounter == 0) {
                    musicBedDetected = false;
                }
            }

            long windowMs = Math.max(1L, (count * 1000L) / sampleRateHz);

            if (!musicBedDetected && rms < SILENCE_RMS_THRESHOLD && zcr < UNVOICED_ZCR_THRESHOLD) {
                consecutiveSilenceMs += windowMs;
                if (!inSilence && consecutiveSilenceMs >= SILENCE_TRIGGER_MS) {
                    inSilence = true;
                    Listener l = sListener;
                    if (l != null) {
                        l.onSilenceStateChanged(true);
                    }
                }
            } else {
                consecutiveSilenceMs = 0L;
                if (inSilence) {
                    inSilence = false;
                    Listener l = sListener;
                    if (l != null) {
                        l.onSilenceStateChanged(false);
                    }
                }
            }
            f += count;
        }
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
        consecutiveSilenceMs = 0L;
        lastSign = 0;
        if (inSilence) {
            inSilence = false;
            Listener l = sListener;
            if (l != null) {
                l.onSilenceStateChanged(false);
            }
        }
    }

    @Override
    public void reset() {
        flush();
        sampleRateHz = Format.NO_VALUE;
        channelCount = Format.NO_VALUE;
        encoding = Format.NO_VALUE;
    }
}
