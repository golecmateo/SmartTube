package com.liskovsoft.smartyoutubetv2.common.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.ext.okhttp.HedgedSabrTransport;
import com.google.android.exoplayer2.source.sabr.SabrMuxedSessionCoordinator;
import com.google.android.exoplayer2.source.sabr.parser.SabrRequestTemplate;
import com.google.android.exoplayer2.source.sabr.parser.ump.UMPDecoder;
import java.io.ByteArrayInputStream;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
public class PhaseQQuartzSabrTest {

    @Test
    public void umpDecoder_branchlessClzVarIntMatchesAll256BytePrefixes() throws Exception {
        for (int b = 0; b < 256; b++) {
            int expected = b < 128 ? 1 : b < 192 ? 2 : b < 224 ? 3 : b < 240 ? 4 : 5;
            assertEquals("Mismatch at byte " + b, expected, UMPDecoder.varIntSize(b));
        }

        UMPDecoder dec = new UMPDecoder();
        assertEquals(42L, dec.readVarInt(new ByteArrayInputStream(new byte[] { 42 })));
        // 2-byte varint: 0x80 | low6=1, next=0x02 -> 1 | (2 << 6) = 129
        assertEquals(129L, dec.readVarInt(new ByteArrayInputStream(new byte[] { (byte) 0x81, 0x02 })));
    }

    @Test
    public void sabrRequestTemplate_wireConcatenationAndRnInterningWork() {
        assertTrue(SabrRequestTemplate.verifyRoundTripForTesting());
        assertEquals("0", SabrRequestTemplate.internRn(0));
        assertEquals("42", SabrRequestTemplate.internRn(42));
        assertEquals("300", SabrRequestTemplate.internRn(300));
    }

    @Test
    public void hedgedSabrTransport_clampsDelayAndSelfGates4k60DualSocket() {
        assertEquals(350L, HedgedSabrTransport.computeHedgeDelayMs(80L));
        assertEquals(750L, HedgedSabrTransport.computeHedgeDelayMs(300L));
        assertEquals(2_000L, HedgedSabrTransport.computeHedgeDelayMs(2_000L));

        HedgedSabrTransport.DualSocketGate gate = new HedgedSabrTransport.DualSocketGate();
        assertFalse(gate.shouldUseSecondSocket(8_000_000L, 4_000L, 10_000_000L));
        assertTrue(gate.shouldUseSecondSocket(40_000_000L, 4_000L, 24_000_000L));
        assertEquals(4 * 1024 * 1024, gate.getStagingCapBytes(true));
        assertEquals(12 * 1024 * 1024, gate.getStagingCapBytes(false));

        gate.evaluateProbe(20_000_000L, 21_000_000L);
        assertTrue(gate.isPermanentlyDisarmed());
        assertFalse(gate.shouldUseSecondSocket(40_000_000L, 4_000L, 20_000_000L));
    }

    @Test
    public void sabrMuxedCoordinator_clampsAudioLeadAndBuildsMuxedRequest() {
        SabrMuxedSessionCoordinator coord = new SabrMuxedSessionCoordinator();
        coord.updateTrackBuffer(C.TRACK_TYPE_VIDEO, 10_000_000L, 8_000_000L);
        coord.updateTrackBuffer(C.TRACK_TYPE_AUDIO, 18_000_000L, 8_000_000L);

        assertTrue(coord.isCriticalLowBuffer());
        assertTrue(coord.shouldThrottleAudioLead());
        assertEquals(7_000_000L, SabrMuxedSessionCoordinator.clampAudioBufferedUs(2_000_000L, 10_000_000L));
        assertTrue(SabrMuxedSessionCoordinator.verifyMuxedBuilderForTesting());
    }
}
