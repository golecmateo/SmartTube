package com.liskovsoft.smartyoutubetv2.common.misc;

import com.liskovsoft.mediaserviceinterfaces.data.SponsorSegment;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.controllers.SponsorBlockController;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.other.DualSubtitleHelper;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class PhaseOQuartzTubeArchitectureTest {

    @Test
    public void nextVideoPreStager_findsMostReplayedPeakSkippingIntro() {
        float[] heatmap = new float[100];
        heatmap[0] = 1.0f;  // Intro bucket (first 3%) must be skipped
        heatmap[1] = 0.95f;
        heatmap[64] = 0.88f; // Real highlight peak at ~64.5%
        long peakMs = NextVideoPreStager.findHeatmapPeakMs(heatmap, 100_000L);
        assertTrue("Expected peak near 64500ms, got " + peakMs, peakMs >= 64_000L && peakMs <= 65_000L);
        assertEquals(-1L, NextVideoPreStager.findHeatmapPeakMs(null, 100_000L));
    }

    @Test
    public void dualSubtitleHelper_parsesTimedTextAndBinarySearches() {
        DualSubtitleHelper helper = new DualSubtitleHelper();
        String xml = "<transcript>"
                + "<text start=\"1.5\" dur=\"2.0\">Hello &amp; welcome</text>"
                + "<text start=\"5.0\" dur=\"3.0\">Second &lt;line&gt;</text>"
                + "</transcript>";
        helper.loadFromTimedTextXml(xml);
        assertTrue(helper.hasCues());
        assertNull(helper.findCueAt(500L));
        assertEquals("Hello & welcome", helper.findCueAt(2_000L));
        assertNull(helper.findCueAt(4_200L));
        assertEquals("Second <line>", helper.findCueAt(6_500L));
        assertNull(helper.findCueAt(9_000L));
    }

    private static SponsorSegment seg(long startMs, long endMs, String category) {
        return new SponsorSegment() {
            @Override public long getStartMs() { return startMs; }
            @Override public long getEndMs() { return endMs; }
            @Override public String getCategory() { return category; }
            @Override public String getAction() { return SponsorSegment.ACTION_SKIP; }
        };
    }

    @Test
    public void sponsorBlock_coalescesAdjacentSegmentsIntoSingleJump() {
        SponsorSegment s1 = seg(10_000L, 25_000L, SponsorSegment.CATEGORY_SPONSOR);
        SponsorSegment s2 = seg(26_000L, 40_000L, SponsorSegment.CATEGORY_SELF_PROMO);
        SponsorSegment s3 = seg(90_000L, 100_000L, SponsorSegment.CATEGORY_OUTRO);
        List<SponsorSegment> list = Arrays.asList(s1, s2, s3);

        // s1 (ends 25s) + s2 (starts 26s, gap 1s <= 1.5s) coalesce cleanly to 40s; s3 at 90s stays untouched.
        assertEquals(40_000L, SponsorBlockController.coalesceAdjacentEndMs(25_000L, list));
    }
}
