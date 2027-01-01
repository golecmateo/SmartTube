package com.google.android.exoplayer2.audio;

import androidx.annotation.Nullable;

import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.Format;
import com.google.android.exoplayer2.FormatHolder;
import com.google.android.exoplayer2.decoder.DecoderInputBuffer;

import java.nio.ByteBuffer;

/**
 * RFC 6716 §3.2.5 Code-3 VBR Opus super-packet coalescer.
 *
 * <p>YouTube SABR delivers 48 kHz stereo Opus as individual 20 ms Code-0 frames (50 Hz). Packing
 * up to 6 contiguous frames (120 ms) into a single valid RFC 6716 Code-3 VBR packet matches AOSP
 * {@code C2SoftOpusDec}'s 120 ms output buffer ({@code 960 * 6 = 5,760} samples) and cuts
 * {@code MediaCodec}, {@code HwBinder}, and {@code AudioTrack} transactions 6x (50 Hz -> 8.33 Hz)
 * with zero added startup/seek latency and zero per-frame allocations.
 */
public final class OpusSuperPacketPacker {
    public static final int MAX_FRAMES = 6;
    public static final int MAX_FRAME_BYTES = 1275;
    private static final long OPUS_FRAME_DURATION_US = 20_000L;
    private static final long MAX_PTS_JITTER_US = 1_000L;

    public interface SampleReader {
        int read(FormatHolder formatHolder, DecoderInputBuffer buffer);
    }

    private final DecoderInputBuffer peekBuffer =
            new DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL);
    private final FormatHolder peekFormatHolder = new FormatHolder();
    private final byte[][] frames = new byte[MAX_FRAMES][];
    private final int[] frameLens = new int[MAX_FRAMES];

    // Lossless 1-item lookahead stash so a non-coalesceable frame, format change, or EOS read
    // while peeking is never lost.
    private int stashedResult;
    @Nullable private Format stashedFormat;
    private boolean stashedEos;
    private int stashedFlags;
    private long stashedTimeUs;
    private byte[] stashedData;
    private int stashedLen;

    private int lastPackedCount = 1;

    public int getLastPackedCount() {
        return lastPackedCount;
    }

    public void reset() {
        stashedResult = 0;
        stashedFormat = null;
        stashedEos = false;
        stashedFlags = 0;
        stashedTimeUs = C.TIME_UNSET;
        stashedLen = 0;
        lastPackedCount = 1;
    }

    /**
     * Returns true iff the RFC 6716 Table 2 TOC config corresponds to a 20 ms Opus frame.
     */
    public static boolean is20MsToc(int tocUnsignedByte) {
        int config = (tocUnsignedByte & 0xFF) >>> 3;
        switch (config) {
            case 1:  // SILK NB 20ms
            case 5:  // SILK MB 20ms
            case 9:  // SILK WB 20ms
            case 13: // Hybrid SWB 20ms
            case 15: // Hybrid FB 20ms
            case 17: // CELT NB 20ms
            case 21: // CELT WB 20ms
            case 25: // CELT SWB 20ms
            case 29: // CELT FB 20ms
                return true;
            default:
                return false;
        }
    }

    /**
     * Encodes {@code count} (2..6) contiguous Code-0 Opus frames sharing the same TOC config byte
     * into an RFC 6716 §3.2.5 Code-3 VBR packet written directly to {@code dst}.
     *
     * @return total bytes written into {@code dst}.
     */
    public static int packCode3Vbr(byte[][] frameBufs, int[] frameLengths, int count, ByteBuffer dst) {
        int toc0 = frameBufs[0][0] & 0xFF;
        int startPos = dst.position();
        // Byte 0: identical config + stereo bit, code = 3 (arbitrary frame count)
        dst.put((byte) ((toc0 & 0xFC) | 0x03));
        // Byte 1: VBR = 1 (0x80), padding = 0 (0x00), frame count M in low 6 bits
        dst.put((byte) (0x80 | count));
        // RFC 6716 §3.2.1 frame lengths for frames 0 .. count-2 (last frame length is implicit)
        for (int i = 0; i < count - 1; i++) {
            int payloadLen = frameLengths[i] - 1;
            if (payloadLen <= 251) {
                dst.put((byte) payloadLen);
            } else {
                int b0 = 252 + (payloadLen & 3);
                int b1 = (payloadLen - b0) >>> 2;
                dst.put((byte) b0);
                dst.put((byte) b1);
            }
        }
        // Raw payloads (each frame's 1-byte TOC header stripped)
        for (int i = 0; i < count; i++) {
            dst.put(frameBufs[i], 1, frameLengths[i] - 1);
        }
        return dst.position() - startPos;
    }

    /**
     * Reads from {@code reader} (draining any stashed lookahead item first), greedily coalescing
     * up to {@link #MAX_FRAMES} contiguous 20 ms Code-0 Opus frames into {@code dst}.
     */
    public int readCoalesced(
            FormatHolder formatHolder,
            DecoderInputBuffer dst,
            SampleReader reader,
            long minCoalescePtsUs) {
        lastPackedCount = 1;

        int dstStart = dst.data != null ? dst.data.position() : 0;

        // 1. Drain stashed lookahead item first.
        if (stashedResult != 0) {
            if (stashedResult == C.RESULT_FORMAT_READ) {
                formatHolder.format = stashedFormat;
                stashedResult = 0;
                stashedFormat = null;
                return C.RESULT_FORMAT_READ;
            }
            stashedResult = 0;
            if (stashedEos) {
                stashedEos = false;
                dst.addFlag(C.BUFFER_FLAG_END_OF_STREAM);
                return C.RESULT_BUFFER_READ;
            }
            dst.setFlags(stashedFlags);
            dst.timeUs = stashedTimeUs;
            if (stashedLen > 0) {
                if (dst.data == null || dst.data.remaining() < stashedLen) {
                    dst.ensureSpaceForWrite(stashedLen);
                }
                dst.data.put(stashedData, 0, stashedLen);
            }
            stashedLen = 0;
        } else {
            int res = reader.read(formatHolder, dst);
            if (res != C.RESULT_BUFFER_READ) {
                return res;
            }
        }

        // 2. Validate frame 0 eligibility (must be clean, unencrypted, post-preroll 20ms Code-0 Opus).
        if (dstStart != 0
                || dst.data == null
                || dst.isEndOfStream()
                || dst.isDecodeOnly()
                || dst.isEncrypted()
                || dst.timeUs < minCoalescePtsUs) {
            return C.RESULT_BUFFER_READ;
        }

        int len0 = dst.data.position();
        if (len0 < 2 || len0 > MAX_FRAME_BYTES) {
            return C.RESULT_BUFFER_READ;
        }

        int toc0 = dst.data.get(0) & 0xFF;
        if ((toc0 & 0x03) != 0 || !is20MsToc(toc0)) {
            return C.RESULT_BUFFER_READ;
        }

        long pts0 = dst.timeUs;
        int dstCapacity = dst.data.capacity();
        // Worst-case Code-3 header: 2 bytes + (MAX_FRAMES - 1) * 2 length bytes = 12 bytes
        int totalPayloadBytes = len0 - 1;
        int count = 1;
        boolean copiedFrame0 = false;

        // 3. Greedily peek up to MAX_FRAMES - 1 additional frames (strictly non-blocking).
        while (count < MAX_FRAMES) {
            peekBuffer.clear();
            int r = reader.read(peekFormatHolder, peekBuffer);
            if (r == C.RESULT_NOTHING_READ) {
                break;
            }
            if (r == C.RESULT_FORMAT_READ) {
                stashedResult = C.RESULT_FORMAT_READ;
                stashedFormat = peekFormatHolder.format;
                break;
            }
            if (peekBuffer.isEndOfStream()) {
                stashedResult = C.RESULT_BUFFER_READ;
                stashedEos = true;
                break;
            }

            int pLen = peekBuffer.data != null ? peekBuffer.data.position() : 0;
            boolean eligible = !peekBuffer.isDecodeOnly()
                    && !peekBuffer.isEncrypted()
                    && pLen >= 2
                    && pLen <= MAX_FRAME_BYTES;

            int tocI = 0;
            if (eligible) {
                tocI = peekBuffer.data.get(0) & 0xFF;
                long expectedPts = pts0 + (count * OPUS_FRAME_DURATION_US);
                int nextTotal = 2 + (count * 2) + totalPayloadBytes + (pLen - 1);
                eligible = (tocI & 0x03) == 0
                        && (tocI & 0xFC) == (toc0 & 0xFC)
                        && Math.abs(peekBuffer.timeUs - expectedPts) <= MAX_PTS_JITTER_US
                        && nextTotal <= dstCapacity;
            }

            if (!eligible) {
                // Stash this sample losslessly for the next readCoalesced() call.
                stashBuffer(peekBuffer, pLen);
                break;
            }

            if (!copiedFrame0) {
                ensureFrameCapacity(0, len0);
                int savedPos = dst.data.position();
                dst.data.position(0);
                dst.data.get(frames[0], 0, len0);
                dst.data.position(savedPos);
                frameLens[0] = len0;
                copiedFrame0 = true;
            }

            ensureFrameCapacity(count, pLen);
            peekBuffer.data.position(0);
            peekBuffer.data.get(frames[count], 0, pLen);
            frameLens[count] = pLen;
            totalPayloadBytes += (pLen - 1);
            count++;
        }

        if (count == 1) {
            return C.RESULT_BUFFER_READ;
        }

        dst.data.clear();
        packCode3Vbr(frames, frameLens, count, dst.data);
        dst.timeUs = pts0;
        lastPackedCount = count;
        return C.RESULT_BUFFER_READ;
    }

    private void ensureFrameCapacity(int slot, int required) {
        byte[] buf = frames[slot];
        if (buf == null || buf.length < required) {
            frames[slot] = new byte[Math.max(required, 512)];
        }
    }

    private void stashBuffer(DecoderInputBuffer src, int len) {
        stashedResult = C.RESULT_BUFFER_READ;
        stashedEos = false;
        int f = 0;
        if (src.isKeyFrame()) {
            f |= C.BUFFER_FLAG_KEY_FRAME;
        }
        if (src.isDecodeOnly()) {
            f |= C.BUFFER_FLAG_DECODE_ONLY;
        }
        if (src.isEndOfStream()) {
            f |= C.BUFFER_FLAG_END_OF_STREAM;
        }
        stashedFlags = f;
        stashedTimeUs = src.timeUs;
        stashedLen = len;
        if (len > 0 && src.data != null) {
            if (stashedData == null || stashedData.length < len) {
                stashedData = new byte[Math.max(len, 1024)];
            }
            src.data.position(0);
            src.data.get(stashedData, 0, len);
        }
    }
}
