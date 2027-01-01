package com.google.android.exoplayer2.mediacodec;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import com.google.android.exoplayer2.util.MimeTypes;
import com.google.android.exoplayer2.video.MediaCodecVideoRenderer;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/** Unit tests for Phase J codec helpers (KEY_MAX_INPUT_SIZE clamp & c2.android.inproc promotion). */
public class PhaseJCodecTest {

    @Test
    public void testClampLowRamMaxInputSize() {
        // 1080p AVC macroblock formula = 1,566,720 B -> clamped to 512 KB
        assertEquals(512 * 1024, MediaCodecVideoRenderer.clampLowRamMaxInputSize(1_566_720, 1920, 1080));
        // 1440p -> clamped to 1 MB
        assertEquals(1024 * 1024, MediaCodecVideoRenderer.clampLowRamMaxInputSize(2_764_800, 2560, 1440));
        // 4K AVC = 6,220,800 B -> clamped to 2 MB
        assertEquals(2 * 1024 * 1024, MediaCodecVideoRenderer.clampLowRamMaxInputSize(6_220_800, 3840, 2160));
        // Smaller raw values stay untouched
        assertEquals(128 * 1024, MediaCodecVideoRenderer.clampLowRamMaxInputSize(128 * 1024, 1920, 1080));
    }

    @Test
    public void testPrioritizeInprocAudioDecoders() {
        MediaCodecInfo outOfProc = MediaCodecInfo.newPassthroughInstance("c2.android.opus.decoder");
        MediaCodecInfo inProc = MediaCodecInfo.newPassthroughInstance("c2.android.inproc.opus.decoder");
        List<MediaCodecInfo> orig = Arrays.asList(outOfProc, inProc);

        List<MediaCodecInfo> reordered = MediaCodecSelector.prioritizeInprocAudioDecoders(MimeTypes.AUDIO_OPUS, orig);
        assertEquals("c2.android.inproc.opus.decoder", reordered.get(0).name);
        assertEquals("c2.android.opus.decoder", reordered.get(1).name);

        // Video mime types are untouched (zero-alloc identity return)
        assertSame(orig, MediaCodecSelector.prioritizeInprocAudioDecoders(MimeTypes.VIDEO_VP9, orig));

        // Audio lists without inproc decoders return exact original list (zero allocation)
        List<MediaCodecInfo> noInproc = Arrays.asList(outOfProc, MediaCodecInfo.newPassthroughInstance("OMX.google.opus.decoder"));
        assertSame(noInproc, MediaCodecSelector.prioritizeInprocAudioDecoders(MimeTypes.AUDIO_OPUS, noInproc));
    }
}
