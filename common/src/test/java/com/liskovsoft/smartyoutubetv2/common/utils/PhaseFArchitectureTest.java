package com.liskovsoft.smartyoutubetv2.common.utils;

import com.google.android.exoplayer2.Format;
import com.liskovsoft.sharedutils.helpers.DeviceHelpers;
import com.liskovsoft.sharedutils.misc.WeakHashSet;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.track.SubtitleTrack;
import com.liskovsoft.youtubeapi.videoinfo.models.TranslatedCaptionTrack;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class PhaseFArchitectureTest {

    @Test
    public void ringLongSetDetectsCyclesAndEvictsOldestOnWrap() {
        RingLongSet set = new RingLongSet(4);

        long h1 = RingLongSet.hash64(10, "tokenA");
        long h2 = RingLongSet.hash64(10, "tokenB");
        long h3 = RingLongSet.hash64(10, "tokenC");
        long h4 = RingLongSet.hash64(10, "tokenD");
        long h5 = RingLongSet.hash64(10, "tokenE");
        long h1OtherGroup = RingLongSet.hash64(11, "tokenA");

        assertNotEquals(h1, h2);
        assertNotEquals(h1, h1OtherGroup);
        assertEquals(h1, RingLongSet.hash64(10, "tokenA"));

        assertTrue(set.addIfAbsent(h1));
        assertFalse(set.addIfAbsent(h1)); // immediate cycle detected
        assertTrue(set.addIfAbsent(h2));
        assertTrue(set.addIfAbsent(h3));
        assertTrue(set.addIfAbsent(h4));
        assertEquals(4, set.size());
        assertFalse(set.addIfAbsent(h2));

        // 5th distinct entry evicts oldest (h1)
        assertTrue(set.addIfAbsent(h5));
        assertEquals(4, set.size());
        assertFalse(set.contains(h1));
        assertTrue(set.contains(h5));

        set.clear();
        assertEquals(0, set.size());
        assertTrue(set.addIfAbsent(h1));
    }

    @Test
    public void subtitleTrackTrimAndManualPriorityAreAntisymmetric() {
        String marker = TranslatedCaptionTrack.TRANSLATE_MARKER;
        assertNull(SubtitleTrack.trim(null));
        assertEquals("English", SubtitleTrack.trim("English"));
        assertEquals("English", SubtitleTrack.trim("English - CC"));
        assertEquals("English", SubtitleTrack.trim("English (United States) - auto-generated"));
        assertEquals("English", SubtitleTrack.trim("English" + marker));
        assertEquals("English", SubtitleTrack.trim("English (auto) - CC" + marker));

        SubtitleTrack manual = makeSubtitleTrack("English");
        SubtitleTrack asr = makeSubtitleTrack("English" + marker);

        assertEquals(1, manual.compare(asr));
        assertEquals(-1, asr.compare(manual));
        assertEquals(0, manual.compare(makeSubtitleTrack("English")));
        assertEquals(0, asr.compare(makeSubtitleTrack("English" + marker)));
    }

    @Test
    public void weakHashSetPreservesOrderDedupsAndStopsForEach() {
        WeakHashSet<String> set = new WeakHashSet<>();
        String a = "alpha";
        String b = "beta";
        String c = "gamma";

        assertTrue(set.add(a));
        assertFalse(set.add(a));
        assertTrue(set.add(b));
        assertTrue(set.add(0, c));
        assertTrue(set.contains(a));
        assertTrue(set.contains(b));
        assertTrue(set.contains(c));
        assertEquals(Arrays.asList(c, a, b), set.asList());

        List<String> visited = new ArrayList<>();
        set.forEach(item -> {
            visited.add(item);
            if (a.equals(item)) {
                set.stopForEach();
            }
        });
        assertEquals(Arrays.asList(c, a), visited);

        set.remove(a);
        assertFalse(set.contains(a));
        assertEquals(Arrays.asList(c, b), set.asList());

        set.clear();
        assertTrue(set.isEmpty());
    }

    @Test
    public void deviceHelpersRejectsVendorAndAospSoftwareDecoders() {
        assertFalse(DeviceHelpers.isHardwareAccelerated(null));
        assertFalse(DeviceHelpers.isHardwareAccelerated("OMX.google.av1.decoder"));
        assertFalse(DeviceHelpers.isHardwareAccelerated("c2.android.av1.decoder"));
        assertFalse(DeviceHelpers.isHardwareAccelerated("c2.gav1.av1.decoder"));
        assertFalse(DeviceHelpers.isHardwareAccelerated("c2.dav1d.av1.decoder"));
        assertFalse(DeviceHelpers.isHardwareAccelerated("OMX.ffmpeg.av1.decoder"));
        assertFalse(DeviceHelpers.isHardwareAccelerated("OMX.sec.av1.sw.dec"));

        assertTrue(DeviceHelpers.isHardwareAccelerated("c2.mtk.av1.decoder"));
        assertTrue(DeviceHelpers.isHardwareAccelerated("OMX.amlogic.vp9.decoder.awesome"));
        assertTrue(DeviceHelpers.isHardwareAccelerated("c2.qti.avc.decoder"));
    }

    private static SubtitleTrack makeSubtitleTrack(String language) {
        SubtitleTrack track = new SubtitleTrack(2);
        track.format = Format.createTextSampleFormat(
                "sub", "text/vtt", 0, language
        );
        return track;
    }
}
