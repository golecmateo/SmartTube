package com.liskovsoft.smartyoutubetv2.common.misc;

import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.audio.NightModeAudioProcessor;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class PhaseMFixesAndSuperpowersTest {

    @Test
    public void nightModeAudioProcessor_disabledIsZeroCostBypass() throws Exception {
        NightModeAudioProcessor.setGlobalEnabled(false);
        NightModeAudioProcessor proc = new NightModeAudioProcessor();
        assertTrue(proc.configure(48_000, 2, C.ENCODING_PCM_16BIT));
        assertFalse("Disabled DRC must report inactive so ExoPlayer bypasses it at 0% CPU", proc.isActive());
    }

    @Test
    public void nightModeAudioProcessor_liftsQuietDialogueAndLimitsLoudPeaks() throws Exception {
        NightModeAudioProcessor.setGlobalEnabled(true);
        try {
            NightModeAudioProcessor proc = new NightModeAudioProcessor();
            proc.configure(48_000, 2, C.ENCODING_PCM_16BIT);
            assertTrue(proc.isActive());

            // Feed 400 stereo frames of quiet dialogue (~0.08 full scale = ~2621)
            int frames = 400;
            ByteBuffer quietIn = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder());
            for (int i = 0; i < frames; i++) {
                short s = (short) ((i & 1) == 0 ? 2600 : -2600);
                quietIn.putShort(s);
                quietIn.putShort(s);
            }
            quietIn.flip();
            proc.queueInput(quietIn);
            ByteBuffer quietOut = proc.getOutput();
            int lastQuietSample = Math.abs((int) quietOut.getShort((frames - 1) * 4));
            assertTrue("Quiet speech should be boosted above 2600, got " + lastQuietSample, lastQuietSample > 3200);

            // Feed 600 stereo frames of loud explosion (~0.98 full scale = 32000)
            proc.flush();
            int loudFrames = 600;
            ByteBuffer loudIn = ByteBuffer.allocateDirect(loudFrames * 4).order(ByteOrder.nativeOrder());
            for (int i = 0; i < loudFrames; i++) {
                short s = 32000;
                loudIn.putShort(s);
                loudIn.putShort(s);
            }
            loudIn.flip();
            proc.queueInput(loudIn);
            ByteBuffer loudOut = proc.getOutput();
            short lastLoudSample = loudOut.getShort((loudFrames - 1) * 4);
            assertTrue("Loud peaks should be soft-limited below 26000, got " + lastLoudSample, lastLoudSample < 26000);
        } finally {
            NightModeAudioProcessor.setGlobalEnabled(false);
        }
    }

    @Test
    public void liveEdgeCatchup_nudgesLagWithoutTouchingDvrRewind() {
        LiveEdgeCatchupController ctrl = new LiveEdgeCatchupController();
        // Inside target window (4s): 1.00x
        assertEquals(1.0f, ctrl.computePlaybackSpeed(4_500L, 1.0f), 0.001f);
        // 12s behind live edge: gentle 1.04x-1.08x catchup
        float speed = ctrl.computePlaybackSpeed(12_000L, 1.0f);
        assertTrue("Expected subtle catchup speed in [1.04, 1.08], got " + speed, speed >= 1.04f && speed <= 1.08f);
        // Intentional 45s DVR rewind: strictly untouched (1.00x)
        assertEquals(1.0f, ctrl.computePlaybackSpeed(45_000L, 1.0f), 0.001f);
        // User playing at 1.5x: strictly untouched
        assertEquals(1.5f, ctrl.computePlaybackSpeed(12_000L, 1.5f), 0.001f);
        // Live stall adapts target live offset upward up to 12s cap
        ctrl.onLiveStall();
        assertEquals(5_500L, ctrl.getTargetLiveOffsetMs());
    }

    @Test
    public void audioDeviceSyncManager_persistsIndependentRouteOffsets() {
        AudioDeviceSyncManager mgr = new AudioDeviceSyncManager();
        mgr.setEnabled(true);
        mgr.setOffsetForRoute(AudioDeviceSyncManager.ROUTE_SPEAKER, 0);
        mgr.setOffsetForRoute(AudioDeviceSyncManager.ROUTE_BLUETOOTH, -220);
        mgr.setOffsetForRoute(AudioDeviceSyncManager.ROUTE_HDMI_ARC, 80);

        assertEquals(0, mgr.getOffsetForRoute(AudioDeviceSyncManager.ROUTE_SPEAKER));
        assertEquals(-220, mgr.getOffsetForRoute(AudioDeviceSyncManager.ROUTE_BLUETOOTH));
        assertEquals(80, mgr.getOffsetForRoute(AudioDeviceSyncManager.ROUTE_HDMI_ARC));
        assertEquals("Bluetooth", AudioDeviceSyncManager.routeLabel(AudioDeviceSyncManager.ROUTE_BLUETOOTH));
    }

    @Test
    public void localWebCompanion_extractsVideoIdsFromAllYoutubeFormats() {
        assertEquals("LXb3EKWsInQ", LocalWebCompanion.extractVideoId("LXb3EKWsInQ"));
        assertEquals("LXb3EKWsInQ", LocalWebCompanion.extractVideoId("https://www.youtube.com/watch?v=LXb3EKWsInQ&t=42"));
        assertEquals("LXb3EKWsInQ", LocalWebCompanion.extractVideoId("https://youtu.be/LXb3EKWsInQ?si=abc"));
        assertEquals("LXb3EKWsInQ", LocalWebCompanion.extractVideoId("https://youtube.com/shorts/LXb3EKWsInQ"));
        assertNull(LocalWebCompanion.extractVideoId("https://example.com/not-youtube"));
    }

    @Test
    public void fuzzySettingsIndex_findsPhaseMSettings() {
        assertFalse(FuzzySettingsIndex.search("night mode", 5).isEmpty());
        assertFalse(FuzzySettingsIndex.search("bluetooth sync", 5).isEmpty());
        assertFalse(FuzzySettingsIndex.search("lan companion", 5).isEmpty());
    }
}
