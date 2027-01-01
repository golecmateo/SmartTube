package com.liskovsoft.smartyoutubetv2.common.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.source.dash.manifest.DashManifestParser2;
import com.google.android.exoplayer2.source.sabr.SabrMuxedSessionCoordinator;
import com.google.android.exoplayer2.source.sabr.manifest.SabrManifestParser;
import com.google.android.exoplayer2.upstream.PreStagedGopCache;
import com.google.android.exoplayer2.util.QuartzTelemetryRing;
import com.liskovsoft.mediaserviceinterfaces.data.MediaFormat;

import java.lang.reflect.Proxy;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * Unit tests verifying Phase R (v33.08):
 * - AI Super-Resolution (isSr) & AI-Dubbed Video (isDubPicture) manifest blocker with safe fallback
 * - Net-Zero-RAM 900 KB PreStagedGopCache bounds, slice reads & auto-eviction
 * - Live SabrMuxedSessionCoordinator audio-lead throttling
 * - SleepTimerFadeController perceptual quadratic fade & brightness ramp
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class PhaseRQuartzTube3308Test {

    @After
    public void tearDown() {
        SabrManifestParser.sBlockAiVideoVariants = true;
        DashManifestParser2.sBlockAiVideoVariants = true;
        PreStagedGopCache.clear();
    }

    private static MediaFormat stubVideoFormat(int width, boolean isSr, boolean isDubPicture) {
        return (MediaFormat) Proxy.newProxyInstance(
                MediaFormat.class.getClassLoader(),
                new Class<?>[] { MediaFormat.class },
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("getWidth".equals(name)) return width;
                    if ("isSr".equals(name)) return isSr;
                    if ("isDubPicture".equals(name)) return isDubPicture;
                    Class<?> ret = method.getReturnType();
                    if (ret == boolean.class) return false;
                    if (ret == int.class) return 0;
                    if (ret == long.class) return 0L;
                    if (ret == float.class) return 0f;
                    return null;
                });
    }

    @Test
    public void aiVideoBlockerSkipsSrAndDubPictureOnlyWhenNativeVideoExists() {
        MediaFormat srVideo = stubVideoFormat(1920, true, false);
        MediaFormat dubVideo = stubVideoFormat(1920, false, true);
        MediaFormat nativeVideo = stubVideoFormat(1920, false, false);

        SabrManifestParser.sBlockAiVideoVariants = true;
        DashManifestParser2.sBlockAiVideoVariants = true;

        assertTrue(SabrManifestParser.shouldSkipAiVideoFormat(srVideo, true));
        assertTrue(SabrManifestParser.shouldSkipAiVideoFormat(dubVideo, true));
        assertFalse(SabrManifestParser.shouldSkipAiVideoFormat(nativeVideo, true));
        assertTrue(DashManifestParser2.shouldSkipAiVideoFormat(srVideo, true));
        assertTrue(DashManifestParser2.shouldSkipAiVideoFormat(dubVideo, true));

        // Safety fallback: never skip if there is no native video track!
        assertFalse(SabrManifestParser.shouldSkipAiVideoFormat(srVideo, false));
        assertFalse(DashManifestParser2.shouldSkipAiVideoFormat(dubVideo, false));

        // Toggle OFF allows all variants.
        SabrManifestParser.sBlockAiVideoVariants = false;
        assertFalse(SabrManifestParser.shouldSkipAiVideoFormat(srVideo, true));
    }

    @Test
    public void preStagedGopCacheEnforces900KbCapAndReleasesOnFullConsume() throws Exception {
        PreStagedGopCache.clear();
        QuartzTelemetryRing.getInstance().reset();

        // Oversized buffer (> 900 KB) must be rejected cleanly.
        assertFalse(PreStagedGopCache.put("https://rr1.googlevideo.com/big",
                new byte[PreStagedGopCache.MAX_GOP_BYTES + 1], PreStagedGopCache.MAX_GOP_BYTES + 1));
        assertEquals(0, PreStagedGopCache.getCachedBytes());

        byte[] payload = new byte[4096];
        for (int i = 0; i < payload.length; i++) {
            payload[i] = (byte) (i & 0xFF);
        }
        String url = "https://rr1.googlevideo.com/videoplayback?id=next1";
        assertTrue(PreStagedGopCache.put(url, payload, payload.length));
        assertEquals(4096, PreStagedGopCache.getCachedBytes());

        // Partial init read keeps cache alive for the immediately following GOP slice.
        PreStagedGopCache.Slice initSlice = PreStagedGopCache.consumeSlice(url, 0, 1024);
        assertNotNull(initSlice);
        assertEquals(1024, initSlice.length);
        assertEquals(4096, PreStagedGopCache.getCachedBytes());

        // Reading through the end of the staged window immediately frees the buffer (net-zero tail RAM).
        PreStagedGopCache.Slice tailSlice = PreStagedGopCache.consumeSlice(url, 1024, 3072);
        assertNotNull(tailSlice);
        assertEquals(3072, tailSlice.length);
        assertEquals(0, PreStagedGopCache.getCachedBytes());
        assertEquals(2, QuartzTelemetryRing.getInstance().getPreGopHits());

        // Second consume after eviction returns null cleanly.
        assertNull(PreStagedGopCache.consumeSlice(url, 0, 1024));
    }

    @Test
    public void sabrMuxedCoordinatorThrottlesExcessiveAudioLead() {
        SabrMuxedSessionCoordinator coord = new SabrMuxedSessionCoordinator();
        coord.updateTrackBuffer(C.TRACK_TYPE_VIDEO, 8_000_000L, 4_000_000L); // 4 s video ahead
        coord.updateTrackBuffer(C.TRACK_TYPE_AUDIO, 12_000_000L, 4_000_000L); // 8 s audio ahead (+4 s lead <= 5 s)
        assertFalse(coord.shouldThrottleAudioLead());

        coord.updateTrackBuffer(C.TRACK_TYPE_AUDIO, 14_000_000L, 4_000_000L); // 10 s audio ahead (+6 s lead > 5 s)
        assertTrue(coord.shouldThrottleAudioLead());
    }

    @Test
    public void sleepTimerFadeCurveIsQuadraticAndBounded() {
        assertEquals(1.0f, SleepTimerFadeController.computeFadeFactor(60_000L), 0.0001f);
        assertEquals(1.0f, SleepTimerFadeController.computeFadeFactor(30_000L), 0.0001f);
        assertEquals(0.25f, SleepTimerFadeController.computeFadeFactor(15_000L), 0.0001f);
        assertEquals(0.0f, SleepTimerFadeController.computeFadeFactor(0L), 0.0001f);
        assertEquals(0.0f, SleepTimerFadeController.computeFadeFactor(-500L), 0.0001f);

        float brightFull = SleepTimerFadeController.computeTargetBrightness(1.0f, -1f);
        float brightEnd = SleepTimerFadeController.computeTargetBrightness(0.0f, -1f);
        assertTrue(brightFull > 0.8f);
        assertTrue(brightEnd >= 0.05f && brightEnd <= 0.1f);
    }

    @Test
    public void cardFocusStyleDefaultsToWhiteRingAndSupportsWholeCard() {
        com.liskovsoft.smartyoutubetv2.common.prefs.CardStyleData style =
                com.liskovsoft.smartyoutubetv2.common.prefs.CardStyleData.instance(
                        org.robolectric.RuntimeEnvironment.getApplication());
        assertEquals(
                com.liskovsoft.smartyoutubetv2.common.prefs.CardStyleData.FOCUS_STYLE_WHITE_RING,
                style.getFocusStyle());
        style.setFocusStyle(com.liskovsoft.smartyoutubetv2.common.prefs.CardStyleData.FOCUS_STYLE_WHOLE_CARD);
        assertEquals(
                com.liskovsoft.smartyoutubetv2.common.prefs.CardStyleData.FOCUS_STYLE_WHOLE_CARD,
                com.liskovsoft.smartyoutubetv2.common.prefs.CardStyleData.getLiveFocusStyle());
        style.setFocusStyle(com.liskovsoft.smartyoutubetv2.common.prefs.CardStyleData.FOCUS_STYLE_WHITE_RING);
    }
}
