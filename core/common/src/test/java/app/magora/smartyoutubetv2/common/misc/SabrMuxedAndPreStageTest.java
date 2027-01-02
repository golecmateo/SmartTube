package app.magora.smartyoutubetv2.common.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.android.exoplayer2.source.sabr.SabrMuxedMediaPeriod;
import com.google.android.exoplayer2.source.sabr.SabrMuxedSessionCoordinator;
import com.google.android.exoplayer2.upstream.PreStagedGopCache;
import app.magora.googlecommon.common.converters.jsonpath.typeadapter.JsonPathTypeAdapter;
import app.magora.smartyoutubetv2.common.app.models.playback.controllers.SponsorBlockController;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class SabrMuxedAndPreStageTest {

    @After
    public void tearDown() {
        PreStagedGopCache.clear();
    }

    @Test
    public void adaptiveFocusDwellTracksKeystrokeCadenceAndClamps() {
        // Fast scroll-and-stop (~150 ms cadence) -> clamped at 380 ms
        assertEquals(NextVideoPreStager.MIN_DWELL_MS, NextVideoPreStager.computeAdaptiveDwellMs(150L));
        // Typical 300 ms reading pace -> 1.75x = 525 ms
        assertEquals(525L, NextVideoPreStager.computeAdaptiveDwellMs(300L));
        // Slow grazing (600 ms cadence) -> clamped at 850 ms
        assertEquals(NextVideoPreStager.MAX_DWELL_MS, NextVideoPreStager.computeAdaptiveDwellMs(600L));

        // EWMA ignores pauses > 1200 ms and key-repeat bursts < 80 ms
        assertEquals(300L, NextVideoPreStager.updateEwmaStepMs(300L, 50L));
        assertEquals(300L, NextVideoPreStager.updateEwmaStepMs(300L, 2500L));
        // alpha=1/4 update: 300 + (500 - 300)/4 = 350
        assertEquals(350L, NextVideoPreStager.updateEwmaStepMs(300L, 500L));
    }

    @Test
    public void sabrMuxedTrackFifoRoundTripsAndRecyclesSlabs() {
        assertTrue(SabrMuxedMediaPeriod.verifyTrackFifoRoundTripForTesting());
        assertTrue(SabrMuxedSessionCoordinator.verifyMuxedBuilderForTesting());
        assertEquals(
                "sabr:LXb3EKWsInQ:303:251:42",
                SabrMuxedMediaPeriod.buildSabrCacheKey("LXb3EKWsInQ", 303, 251, 42_750L));
    }

    @Test
    public void preStagedGopCacheTrimsToCompleteUmpPartBoundaryAndEvictsOnConsume() {
        // Construct two complete UMP parts + a truncated third part:
        // Part 1: partId=20 (1 byte), size=3 (1 byte), payload=[1, 2, 3] -> 5 bytes
        // Part 2: partId=21 (1 byte), size=2 (1 byte), payload=[9, 8] -> 4 bytes (total valid = 9)
        // Part 3 (truncated): partId=21, size=10, only 2 payload bytes present
        byte[] ump = new byte[]{
                20, 3, 1, 2, 3,
                21, 2, 9, 8,
                21, 10, 7, 7
        };
        assertEquals(9, PreStagedGopCache.trimToCompleteUmpBoundary(ump, ump.length));

        String key = "sabr:testVid:303:251:0";
        assertTrue(PreStagedGopCache.putSabr(key, ump, ump.length));
        assertEquals(9, PreStagedGopCache.getCachedBytes());

        PreStagedGopCache.Slice hit = PreStagedGopCache.consumeSabr(key);
        assertNotNull(hit);
        assertEquals(9, hit.length);
        // Single-use eviction releases RAM immediately
        assertEquals(0, PreStagedGopCache.getCachedBytes());
        assertNull(PreStagedGopCache.consumeSabr(key));
        // Reject oversized payloads above 900 KB ceiling
        assertFalse(PreStagedGopCache.putSabr(key, ump, PreStagedGopCache.MAX_GOP_BYTES + 1));
    }

    @Test
    public void sponsorBlockPreSkipLeadAdaptsToRttAndClamps() {
        // Low RTT (80 ms): 3*80 + 600 = 840 -> clamped to 1800 ms
        assertEquals(1_800L, SponsorBlockController.computeAdaptivePreSkipLeadMs(80L));
        // Moderate RTT (600 ms): 3*600 + 600 = 2400 ms
        assertEquals(2_400L, SponsorBlockController.computeAdaptivePreSkipLeadMs(600L));
        // High RTT (2000 ms): 3*2000 + 600 = 6600 -> clamped to 4500 ms
        assertEquals(4_500L, SponsorBlockController.computeAdaptivePreSkipLeadMs(2_000L));
    }

    @Test
    public void jsonPathFastGsonAndSkipAdapterWorkWithoutCommonsIoOrAsm() {
        assertTrue(JsonPathTypeAdapter.verifyFastGsonAndSkipForTesting());
    }
}
