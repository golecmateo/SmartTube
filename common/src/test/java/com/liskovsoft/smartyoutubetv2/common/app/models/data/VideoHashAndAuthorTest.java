package com.liskovsoft.smartyoutubetv2.common.app.models.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.liskovsoft.sharedutils.helpers.Helpers;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class VideoHashAndAuthorTest {

    @Test
    public void hashCodeMatchesHelpersHashCodeAnyAcrossFieldCombinations() {
        Video v1 = new Video();
        v1.videoId = "dQw4w9WgXcQ";
        assertEquals(Helpers.hashCodeAny(v1.videoId, v1.playlistId, v1.reloadPageKey, v1.playlistParams, v1.channelId, v1.sectionId, v1.channelGroupId, v1.mediaItem), v1.hashCode());

        Video v2 = new Video();
        v2.playlistId = "PL12345";
        assertEquals(Helpers.hashCodeAny(v2.videoId, v2.playlistId, v2.reloadPageKey, v2.playlistParams, v2.channelId, v2.sectionId, v2.channelGroupId, v2.mediaItem), v2.hashCode());

        Video v3 = new Video();
        v3.sectionId = 0; // Home section id == 0 must not be skipped
        assertEquals(Helpers.hashCodeAny(v3.videoId, v3.playlistId, v3.reloadPageKey, v3.playlistParams, v3.channelId, v3.sectionId, v3.channelGroupId, v3.mediaItem), v3.hashCode());

        Video v4 = new Video();
        v4.channelId = "UC_x5XG1OV2P6uZZ5FSM9Ttw";
        assertEquals(Helpers.hashCodeAny(v4.videoId, v4.playlistId, v4.reloadPageKey, v4.playlistParams, v4.channelId, v4.sectionId, v4.channelGroupId, v4.mediaItem), v4.hashCode());
    }

    @Test
    public void isMixMatchesTextBadgesWithoutRegex() {
        Video mix = new Video();
        mix.videoId = "abc";
        mix.playlistId = "RDabc";
        mix.badge = "Mix";
        assertTrue(mix.isMix());

        Video unicodeMix = new Video();
        unicodeMix.videoId = "abc";
        unicodeMix.playlistId = "RDabc";
        unicodeMix.badge = "Микс";
        assertTrue(unicodeMix.isMix());

        Video normal = new Video();
        normal.videoId = "abc";
        normal.playlistId = "PLabc";
        normal.badge = "12:34";
        assertFalse(normal.isMix());

        assertFalse(mix.equals(normal));
        assertTrue(mix.equals(mix));
    }

    @Test
    public void extractAuthorPreservesSubtitleParsing() {
        Video v1 = new Video();
        v1.videoId = "v1";
        v1.secondTitle = "Dave's Garage \u00A0 840K \u00A0 2mo ago";
        assertEquals("Dave's Garage", v1.getAuthor());

        Video v2 = new Video();
        v2.videoId = "v2";
        v2.secondTitle = "4K • Channel Name • 10K views • 2 days ago";
        assertEquals("Channel Name", v2.getAuthor());

        Video v3 = new Video();
        v3.videoId = "v3";
        v3.secondTitle = "Live Creator • LIVE • 5K watching";
        assertEquals("Live Creator", v3.getAuthor());

        Video v4 = new Video();
        v4.videoId = "v4";
        v4.secondTitle = "Solo Author • ";
        assertEquals("Solo Author", v4.getAuthor());
    }

    @Test
    public void removeAllBeforeDropsPrefixWithoutRetainingOldList() {
        List<Video> items = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            Video v = new Video();
            v.videoId = "v" + i;
            items.add(v);
        }
        VideoGroup group = VideoGroup.from(items);
        group.removeAllBefore(2);

        assertEquals(3, group.getSize());
        assertEquals("v2", group.get(0).videoId);
        assertEquals("v4", group.get(2).videoId);
        assertNull(group.findVideoById("v0"));
    }
}
