package com.liskovsoft.smartyoutubetv2.common.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.util.Pair;
import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.Format;
import com.google.android.exoplayer2.audio.AudioTrackPositionTracker;
import com.google.android.exoplayer2.audio.DefaultAudioSink;
import com.google.android.exoplayer2.mediacodec.Api35BatchInputEnqueuer;
import com.google.android.exoplayer2.mediacodec.C2AsyncAudioCallback;
import com.google.android.exoplayer2.mediacodec.MediaCodecUtil;
import com.google.android.exoplayer2.trackselection.BolaAbrController;
import com.google.android.exoplayer2.util.MimeTypes;
import com.google.android.exoplayer2.util.QuartzLiveSpeedControl;
import com.google.android.exoplayer2.util.QuartzTelemetryRing;
import com.google.android.exoplayer2.video.ColorInfo;
import com.google.android.exoplayer2.video.PreDecodeNonRefShedder;
import com.google.android.exoplayer2.video.QuartzTunnelingPolicy;
import com.google.android.exoplayer2.video.VideoFrameReleaseTimeHelper;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
public class PhasePQuartzEngineTest {

    @Test
    public void mediaCodecUtil_parsesAv1_8bit_10bit_hdr10_and_dav1Profile10() {
        // AV1 8-bit Main Profile, Level 4.0 (08)
        Pair<Integer, Integer> av1_8 =
                MediaCodecUtil.getCodecProfileAndLevel("av01.0.08M.08", null);
        assertNotNull(av1_8);
        assertEquals(Integer.valueOf(MediaCodecUtil.AV1_PROFILE_MAIN_8), av1_8.first);
        assertEquals(Integer.valueOf(1 << 8), av1_8.second);

        // AV1 10-bit SDR Main Profile, Level 5.1 (13)
        Pair<Integer, Integer> av1_10 =
                MediaCodecUtil.getCodecProfileAndLevel("av01.0.13M.10", null);
        assertNotNull(av1_10);
        assertEquals(Integer.valueOf(MediaCodecUtil.AV1_PROFILE_MAIN_10), av1_10.first);
        assertEquals(Integer.valueOf(1 << 13), av1_10.second);

        // AV1 10-bit HDR10 PQ
        ColorInfo hdr10 = new ColorInfo(
                C.COLOR_SPACE_BT2020, C.COLOR_RANGE_LIMITED, C.COLOR_TRANSFER_ST2084, null);
        Pair<Integer, Integer> av1Hdr =
                MediaCodecUtil.getCodecProfileAndLevel("av01.0.12M.10", hdr10);
        assertNotNull(av1Hdr);
        assertEquals(Integer.valueOf(MediaCodecUtil.AV1_PROFILE_MAIN_10_HDR10), av1Hdr.first);

        // Dolby Vision dav1 Profile 10, Level 10 (UHD 120)
        Pair<Integer, Integer> dv10 =
                MediaCodecUtil.getCodecProfileAndLevel("dav1.10.10", null);
        assertNotNull(dv10);
        assertEquals(Integer.valueOf(MediaCodecUtil.DOLBY_VISION_PROFILE_DAV1), dv10.first);
        assertEquals(Integer.valueOf(MediaCodecUtil.DOLBY_VISION_LEVEL_UHD120), dv10.second);

        // Alternative base-layer fallback: DV Profile 8 -> HEVC, DV Profile 10 -> AV1
        Format dv8Fmt = Format.createVideoSampleFormat(
                "1", MimeTypes.VIDEO_DOLBY_VISION, "dvhe.08.09", 10_000_000,
                Format.NO_VALUE, 3840, 2160, 60f, null, null);
        assertEquals(MimeTypes.VIDEO_H265, MediaCodecUtil.getAlternativeCodecMimeType(dv8Fmt));

        Format dv10Fmt = Format.createVideoSampleFormat(
                "2", MimeTypes.VIDEO_DOLBY_VISION, "dav1.10.10", 10_000_000,
                Format.NO_VALUE, 3840, 2160, 60f, null, null);
        assertEquals(MimeTypes.VIDEO_AV1, MediaCodecUtil.getAlternativeCodecMimeType(dv10Fmt));
    }

    @Test
    public void medianOf5_rejectsSingleAndDoubleHalOutlierSpikesCompletely() {
        // 3 normal samples around -500_000 us + 2 huge +65 ms / -80 ms HAL glitches -> exact median!
        long med1 = AudioTrackPositionTracker.medianOf5(
                -500_100L, -499_900L, -435_000L, -500_000L, -580_000L);
        assertEquals(-500_000L, med1);

        // Symmetric order independence
        long med2 = AudioTrackPositionTracker.medianOf5(
                999_999L, -999_999L, 42L, 41L, 43L);
        assertEquals(42L, med2);
    }

    @Test
    public void pcmFadeInRamp_rampsSmoothlyFromZeroWithoutOverflow() {
        ByteBuffer pcm = ByteBuffer.allocate(144 * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 144 * 2; i++) {
            pcm.putShort((short) 20_000);
        }
        pcm.flip();
        DefaultAudioSink.applyPcm16FadeInRamp(pcm, 2, 48_000);
        // First frame must start at exact 0 (zero DC pop) and ramp monotonically toward full scale.
        assertEquals(0, pcm.getShort(0));
        assertEquals(0, pcm.getShort(2));
        short mid = pcm.getShort(72 * 4);
        assertTrue("Expected ~10000 at midpoint, got " + mid, mid >= 9_800 && mid <= 10_200);
        short end = pcm.getShort(143 * 4);
        assertTrue("Expected near 20000 at end, got " + end, end >= 19_700 && end <= 20_000);

        // Read-only MediaCodec DirectByteBuffer must NEVER throw ReadOnlyBufferException.
        ByteBuffer ro = ByteBuffer.allocateDirect(64).order(ByteOrder.LITTLE_ENDIAN).asReadOnlyBuffer();
        DefaultAudioSink.applyPcm16FadeInRamp(ro, 2, 48_000);
    }

    @Test
    public void displayResampleDelta_locks5994To60HzAndRejectsOutOfRange() {
        // 59.94 fps on 60.00 Hz TV -> +0.1001% speed nudge (3x below pitch JND)
        float d60 = VideoFrameReleaseTimeHelper.computeDisplayResampleDelta(60.0, 59.94006);
        assertTrue("Expected ~+0.001, got " + d60, d60 > 0.0009f && d60 < 0.0011f);

        // 23.976 fps on 24.00 Hz or 60.00 Hz TV
        float d24 = VideoFrameReleaseTimeHelper.computeDisplayResampleDelta(24.0, 23.976024);
        assertTrue("Expected ~+0.001, got " + d24, d24 > 0.0009f && d24 < 0.0011f);

        // 25 fps on 60 Hz TV (2.4x ratio -> outside ±0.5%) must return exact 0.0f
        assertEquals(0.0f, VideoFrameReleaseTimeHelper.computeDisplayResampleDelta(60.0, 25.0), 1e-6f);
    }

    @Test
    public void bolaAbrController_isMonotonicWithBufferAndAvoidsRebuffer() {
        BolaAbrController bola = BolaAbrController.createDefault(/* isLowRamDevice= */ true);
        int[] ladder = new int[] { 500_000, 1_500_000, 4_000_000, 8_000_000, 16_000_000 };

        // Very low buffer (0.5 s) -> must pick lowest bitrate to avoid stall
        int lowIdx = bola.selectBitrateIndex(ladder, 500_000L, 2, 0L);
        assertEquals(0, lowIdx);

        // Healthy full buffer (8.5 s) -> selects higher quality than low buffer
        int highIdx = bola.selectBitrateIndex(ladder, 8_500_000L, 0, 25_000_000L);
        assertTrue("Expected higher quality at 8.5s buffer, got idx " + highIdx, highIdx > lowIdx);

        // BOLA-O oscillation cap: if measured bandwidth is 5 Mbps, never jump to 16 Mbps
        int cappedIdx = bola.selectBitrateIndex(ladder, 9_000_000L, 1, 5_000_000L);
        assertTrue("Expected bitrate <= 4.25 Mbps, got " + ladder[cappedIdx], ladder[cappedIdx] <= 4_250_000);
    }

    @Test
    public void liveSpeedControl_respectsDeadBandHwResampleSonicAndDvrDisarm() {
        QuartzLiveSpeedControl ctrl = new QuartzLiveSpeedControl(3_500_000L, 2_000_000L, 12_000_000L);

        // Within ±500 ms dead-band -> 0% Sonic, 0% HW nudge
        ctrl.update(3_800_000L, 1_000_000L, false);
        assertEquals(1.0f, ctrl.getRecommendedSonicSpeed(), 1e-6f);
        assertEquals(0.0f, ctrl.getRecommendedHwRateDelta(), 1e-6f);

        // Small 1.5 s drift -> HW AudioTrack nudge only (0% Sonic CPU!)
        ctrl.reset();
        ctrl.update(5_000_000L, 2_000_000L, false);
        assertEquals(1.0f, ctrl.getRecommendedSonicSpeed(), 1e-6f);
        assertTrue(ctrl.getRecommendedHwRateDelta() > 0.0f && ctrl.getRecommendedHwRateDelta() <= 0.005f);

        // Large 8 s drift -> smooth Sonic catch-up
        ctrl.reset();
        ctrl.update(11_500_000L, 3_000_000L, false);
        assertTrue(ctrl.getRecommendedSonicSpeed() >= 1.03f && ctrl.getRecommendedSonicSpeed() <= 1.06f);

        // DVR rewind (> 30 s) or passthrough -> immediate disarm
        ctrl.update(45_000_000L, 4_000_000L, false);
        assertEquals(1.0f, ctrl.getRecommendedSonicSpeed(), 1e-6f);
        assertEquals(0.0f, ctrl.getRecommendedHwRateDelta(), 1e-6f);

        // Rebuffer raises target offset by +1.5 s
        long before = ctrl.getTargetLiveOffsetUs();
        ctrl.notifyRebuffer(5_000_000L);
        assertEquals(before + 1_500_000L, ctrl.getTargetLiveOffsetUs());
    }

    @Test
    public void preDecodeNonRefShedder_shedsOnlyNonRefWhenLateAndNeverDropsKeyframes() {
        PreDecodeNonRefShedder shedder = new PreDecodeNonRefShedder();
        ByteBuffer h264NonRef = ByteBuffer.wrap(new byte[] { 0x00, 0x00, 0x00, 0x01, 0x01, 0x42 });
        ByteBuffer h264Ref    = ByteBuffer.wrap(new byte[] { 0x00, 0x00, 0x00, 0x01, 0x41, 0x42 });
        ByteBuffer hevcNonRef = ByteBuffer.wrap(new byte[] { 0x00, 0x00, 0x00, 0x01, 0x00, 0x01 }); // nalType=0 TRAIL_N
        ByteBuffer hevcRef    = ByteBuffer.wrap(new byte[] { 0x00, 0x00, 0x00, 0x01, 0x02, 0x01 }); // nalType=1 TRAIL_R

        // Not late -> never shed
        shedder.updateLag(-10_000L);
        assertFalse(shedder.shouldShedSample(MimeTypes.VIDEO_H264, h264NonRef, 0, false));

        // Late beyond -45 ms -> shed strictly non-ref frames, keep ref & keyframes!
        shedder.updateLag(-60_000L);
        assertTrue(shedder.isSheddingActive());
        assertTrue(shedder.shouldShedSample(MimeTypes.VIDEO_H264, h264NonRef, 0, false));
        assertFalse(shedder.shouldShedSample(MimeTypes.VIDEO_H264, h264Ref, 0, false));
        assertFalse(shedder.shouldShedSample(MimeTypes.VIDEO_H264, h264NonRef, C.BUFFER_FLAG_KEY_FRAME, false));
        assertTrue(shedder.shouldShedSample(MimeTypes.VIDEO_H265, hevcNonRef, 0, false));
        assertFalse(shedder.shouldShedSample(MimeTypes.VIDEO_H265, hevcRef, 0, false));

        // Hysteresis disengage once recovered above -15 ms
        shedder.updateLag(-10_000L);
        assertFalse(shedder.isSheddingActive());
    }

    @Test
    public void asyncVideoWatchdog_tunnelingPolicy_api35Batch_andTelemetryRing() {
        // Async video strictly c2.*, never OMX.*, and respects persistent blacklist
        C2AsyncAudioCallback.clearAsyncVideoBlacklistForTesting();
        assertFalse(C2AsyncAudioCallback.isAsyncVideoEligible(34, "OMX.MS.VP9.Decoder"));
        assertFalse(C2AsyncAudioCallback.isAsyncVideoEligible(28, "c2.mtk.vp9.decoder"));
        assertTrue(C2AsyncAudioCallback.isAsyncVideoEligible(34, "c2.mtk.vp9.decoder"));
        C2AsyncAudioCallback.blacklistAsyncVideoCodec("c2.mtk.vp9.decoder");
        assertFalse(C2AsyncAudioCallback.isAsyncVideoEligible(34, "c2.mtk.vp9.decoder"));
        C2AsyncAudioCallback.clearAsyncVideoBlacklistForTesting();

        // Tunneling watchdog blacklist
        QuartzTunnelingPolicy.clearBlacklistForTesting();
        assertFalse(QuartzTunnelingPolicy.isBlacklisted("c2.amlogic.vp9", MimeTypes.VIDEO_VP9));
        QuartzTunnelingPolicy.blacklistCodec("c2.amlogic.vp9", MimeTypes.VIDEO_VP9);
        assertTrue(QuartzTunnelingPolicy.isBlacklisted("c2.amlogic.vp9", MimeTypes.VIDEO_VP9));
        QuartzTunnelingPolicy.clearBlacklistForTesting();

        // API 35 batch enqueuer safely inactive on API 29, zero-alloc subsample queueing works
        assertFalse(Api35BatchInputEnqueuer.isSupported());
        Api35BatchInputEnqueuer batch = new Api35BatchInputEnqueuer();
        assertTrue(batch.addSubsample(0, 256, 1000L, 0));
        assertTrue(batch.addSubsample(256, 256, 21000L, 0));
        assertEquals(2, batch.getPendingCount());
        batch.reset();
        assertEquals(0, batch.getPendingCount());

        // 128-byte branchless CLZ telemetry histogram
        QuartzTelemetryRing ring = QuartzTelemetryRing.getInstance();
        ring.reset();
        assertEquals(0, QuartzTelemetryRing.bucketForUs(1));
        assertEquals(10, QuartzTelemetryRing.bucketForUs(1024));
        ring.recordVsyncErrorUs(500);
        ring.recordVsyncErrorUs(2000);
        ring.recordDualFrameBurst();
        assertEquals(2L, ring.getVsyncSampleCount());
        assertEquals(1, ring.getDualFrameBursts());
        assertTrue(ring.formatSummary().contains("QuartzEngine["));
    }
}
