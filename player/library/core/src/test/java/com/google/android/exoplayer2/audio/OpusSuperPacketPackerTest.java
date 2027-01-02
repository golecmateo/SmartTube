package com.google.android.exoplayer2.audio;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.Format;
import com.google.android.exoplayer2.FormatHolder;
import com.google.android.exoplayer2.decoder.DecoderInputBuffer;
import com.google.android.exoplayer2.util.MimeTypes;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Queue;
import org.junit.Test;

/** Unit tests for {@link OpusSuperPacketPacker} RFC 6716 §3.2.5 Code-3 VBR coalescing. */
public class OpusSuperPacketPackerTest {

    // Config 29 (CELT FB 20ms) | stereo (0x04) | code 0 (0x00) => (29 << 3) | 4 = 0xEC
    private static final byte TOC_CELT_FB_20MS_STEREO = (byte) 0xEC;
    // Config 25 (CELT SWB 20ms) | stereo | code 0 => (25 << 3) | 4 = 0xCC
    private static final byte TOC_CELT_SWB_20MS_STEREO = (byte) 0xCC;
    // Config 28 (CELT FB 10ms) | stereo | code 0 => (28 << 3) | 4 = 0xE4
    private static final byte TOC_CELT_FB_10MS_STEREO = (byte) 0xE4;

    private static final class FakeEvent {
        final int result;
        final Format format;
        final boolean eos;
        final int flags;
        final long timeUs;
        final byte[] data;

        FakeEvent(int result, Format format, boolean eos, int flags, long timeUs, byte[] data) {
            this.result = result;
            this.format = format;
            this.eos = eos;
            this.flags = flags;
            this.timeUs = timeUs;
            this.data = data;
        }
    }

    private static OpusSuperPacketPacker.SampleReader readerOf(Queue<FakeEvent> events) {
        return (fh, buf) -> {
            FakeEvent ev = events.poll();
            if (ev == null) {
                return C.RESULT_NOTHING_READ;
            }
            if (ev.result == C.RESULT_FORMAT_READ) {
                fh.format = ev.format;
                return C.RESULT_FORMAT_READ;
            }
            if (ev.result != C.RESULT_BUFFER_READ) {
                return ev.result;
            }
            if (ev.eos) {
                buf.addFlag(C.BUFFER_FLAG_END_OF_STREAM);
                return C.RESULT_BUFFER_READ;
            }
            buf.setFlags(ev.flags);
            buf.timeUs = ev.timeUs;
            if (ev.data != null) {
                if (buf.data == null || buf.data.remaining() < ev.data.length) {
                    buf.ensureSpaceForWrite(ev.data.length);
                }
                buf.data.put(ev.data);
            }
            return C.RESULT_BUFFER_READ;
        };
    }

    private static byte[] makeFrame(byte toc, int payloadLen, int seed) {
        byte[] out = new byte[1 + payloadLen];
        out[0] = toc;
        for (int i = 0; i < payloadLen; i++) {
            out[1 + i] = (byte) ((seed + i) & 0xFF);
        }
        return out;
    }

    private static DecoderInputBuffer directInput(int cap) {
        DecoderInputBuffer b = new DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_DISABLED);
        b.data = ByteBuffer.allocate(cap);
        return b;
    }

    @Test
    public void testIs20MsToc() {
        assertTrue(OpusSuperPacketPacker.is20MsToc(TOC_CELT_FB_20MS_STEREO & 0xFF));
        assertTrue(OpusSuperPacketPacker.is20MsToc(TOC_CELT_SWB_20MS_STEREO & 0xFF));
        assertFalse(OpusSuperPacketPacker.is20MsToc(TOC_CELT_FB_10MS_STEREO & 0xFF));
    }

    @Test
    public void testPackSixFramesWith1ByteAnd2ByteLengths() {
        OpusSuperPacketPacker packer = new OpusSuperPacketPacker();
        Queue<FakeEvent> q = new ArrayDeque<>();
        int[] payloadLens = new int[] { 100, 251, 252, 300, 600, 120 };
        byte[][] rawFrames = new byte[6][];
        for (int i = 0; i < 6; i++) {
            rawFrames[i] = makeFrame(TOC_CELT_FB_20MS_STEREO, payloadLens[i], 17 * (i + 1));
            q.add(new FakeEvent(C.RESULT_BUFFER_READ, null, false, C.BUFFER_FLAG_KEY_FRAME,
                    200_000L + i * 20_000L, rawFrames[i]));
        }

        FormatHolder fh = new FormatHolder();
        DecoderInputBuffer dst = directInput(8192);
        int res = packer.readCoalesced(fh, dst, readerOf(q), 100_000L);

        assertEquals(C.RESULT_BUFFER_READ, res);
        assertEquals(6, packer.getLastPackedCount());
        assertEquals(200_000L, dst.timeUs);

        dst.flip();
        // Byte 0: (0xEC & 0xFC) | 0x03 = 0xEF
        assertEquals((byte) 0xEF, dst.data.get());
        // Byte 1: 0x80 | 6 = 0x86
        assertEquals((byte) 0x86, dst.data.get());
        // Lengths for frames 0..4 (RFC 6716 §3.2.1):
        // 100 -> 1 byte (100)
        assertEquals(100, dst.data.get() & 0xFF);
        // 251 -> 1 byte (251)
        assertEquals(251, dst.data.get() & 0xFF);
        // 252 -> 2 bytes: b0 = 252 + (252 & 3) = 252, b1 = (252 - 252) >> 2 = 0
        int b0 = dst.data.get() & 0xFF;
        int b1 = dst.data.get() & 0xFF;
        assertEquals(252, b0 + 4 * b1);
        // 300 -> 2 bytes: b0 + 4*b1 == 300
        b0 = dst.data.get() & 0xFF;
        b1 = dst.data.get() & 0xFF;
        assertEquals(300, b0 + 4 * b1);
        // 600 -> 2 bytes: b0 + 4*b1 == 600
        b0 = dst.data.get() & 0xFF;
        b1 = dst.data.get() & 0xFF;
        assertEquals(600, b0 + 4 * b1);

        // Verify all 6 stripped payloads verbatim
        for (int i = 0; i < 6; i++) {
            byte[] actual = new byte[payloadLens[i]];
            dst.data.get(actual);
            byte[] expected = new byte[payloadLens[i]];
            System.arraycopy(rawFrames[i], 1, expected, 0, payloadLens[i]);
            assertArrayEquals("Payload mismatch at frame " + i, expected, actual);
        }
        assertEquals(0, dst.data.remaining());
    }

    @Test
    public void testPrerollFramesNotCoalesced() {
        OpusSuperPacketPacker packer = new OpusSuperPacketPacker();
        Queue<FakeEvent> q = new ArrayDeque<>();
        byte[] f0 = makeFrame(TOC_CELT_FB_20MS_STEREO, 80, 1);
        byte[] f1 = makeFrame(TOC_CELT_FB_20MS_STEREO, 80, 2);
        q.add(new FakeEvent(C.RESULT_BUFFER_READ, null, false, 0, 20_000L, f0));
        q.add(new FakeEvent(C.RESULT_BUFFER_READ, null, false, 0, 40_000L, f1));

        DecoderInputBuffer dst = directInput(4096);
        int res = packer.readCoalesced(new FormatHolder(), dst, readerOf(q), 100_000L);
        assertEquals(C.RESULT_BUFFER_READ, res);
        assertEquals(1, packer.getLastPackedCount());
        assertEquals(f0.length, dst.data.position());
        assertEquals(1, q.size()); // Second frame wasn't even read!
    }

    @Test
    public void testPartialBatchOnNothingRead() {
        OpusSuperPacketPacker packer = new OpusSuperPacketPacker();
        Queue<FakeEvent> q = new ArrayDeque<>();
        for (int i = 0; i < 3; i++) {
            q.add(new FakeEvent(C.RESULT_BUFFER_READ, null, false, 0,
                    200_000L + i * 20_000L, makeFrame(TOC_CELT_FB_20MS_STEREO, 64, i)));
        }

        DecoderInputBuffer dst = directInput(4096);
        int res = packer.readCoalesced(new FormatHolder(), dst, readerOf(q), 100_000L);
        assertEquals(C.RESULT_BUFFER_READ, res);
        assertEquals(3, packer.getLastPackedCount());
        assertEquals((byte) (0x80 | 3), dst.data.get(1));
    }

    @Test
    public void testLosslessStashOnTocChangeFormatAndEos() {
        OpusSuperPacketPacker packer = new OpusSuperPacketPacker();
        Format newFormat = Format.createAudioSampleFormat(
                "1", MimeTypes.AUDIO_OPUS, null, Format.NO_VALUE, Format.NO_VALUE,
                2, 48_000, null, null, 0, null);
        byte[] f0 = makeFrame(TOC_CELT_FB_20MS_STEREO, 50, 1);
        byte[] f1 = makeFrame(TOC_CELT_FB_20MS_STEREO, 55, 2);
        byte[] f2DiffToc = makeFrame(TOC_CELT_SWB_20MS_STEREO, 60, 3);

        Queue<FakeEvent> q = new ArrayDeque<>();
        q.add(new FakeEvent(C.RESULT_BUFFER_READ, null, false, 0, 200_000L, f0));
        q.add(new FakeEvent(C.RESULT_BUFFER_READ, null, false, 0, 220_000L, f1));
        q.add(new FakeEvent(C.RESULT_BUFFER_READ, null, false, 0, 240_000L, f2DiffToc));
        q.add(new FakeEvent(C.RESULT_FORMAT_READ, newFormat, false, 0, 0L, null));
        q.add(new FakeEvent(C.RESULT_BUFFER_READ, null, true, 0, 0L, null));

        OpusSuperPacketPacker.SampleReader reader = readerOf(q);
        FormatHolder fh = new FormatHolder();

        // Call 1: coalesces f0 + f1, stashes f2DiffToc
        DecoderInputBuffer dst = directInput(4096);
        assertEquals(C.RESULT_BUFFER_READ, packer.readCoalesced(fh, dst, reader, 100_000L));
        assertEquals(2, packer.getLastPackedCount());
        assertEquals(200_000L, dst.timeUs);

        // Call 2: drains stashed f2DiffToc, peeks FORMAT_READ and stashes it
        dst = directInput(4096);
        assertEquals(C.RESULT_BUFFER_READ, packer.readCoalesced(fh, dst, reader, 100_000L));
        assertEquals(1, packer.getLastPackedCount());
        assertEquals(240_000L, dst.timeUs);
        assertEquals(f2DiffToc.length, dst.data.position());

        // Call 3: drains stashed FORMAT_READ
        dst = directInput(4096);
        assertEquals(C.RESULT_FORMAT_READ, packer.readCoalesced(fh, dst, reader, 100_000L));
        assertEquals(newFormat, fh.format);

        // Call 4: reads EOS cleanly
        dst = directInput(4096);
        assertEquals(C.RESULT_BUFFER_READ, packer.readCoalesced(fh, dst, reader, 100_000L));
        assertTrue(dst.isEndOfStream());
    }
}
