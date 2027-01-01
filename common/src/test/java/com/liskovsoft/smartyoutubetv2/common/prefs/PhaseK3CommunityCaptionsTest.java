package com.liskovsoft.smartyoutubetv2.common.prefs;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.Playlist;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.other.SubtitleManager;
import com.liskovsoft.smartyoutubetv2.common.misc.SponsorBlockSubmitter;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
public class PhaseK3CommunityCaptionsTest {

    @Test
    public void pinnedChannelBadgeTracksNewUploadsWithoutPolling() throws Exception {
        File tmp = File.createTempFile("pinned_badges_test", ".dat");
        tmp.deleteOnExit();
        tmp.delete();

        PinnedChannelBadgeData badges = new PinnedChannelBadgeData(tmp);

        Video v1 = new Video();
        v1.videoId = "vid_old";
        v1.channelId = "UC_CHAN_1";
        v1.secondTitle = "TechChannel";

        // First observation establishes baseline (no false dot on cold install).
        badges.recordSubscriptionsFeed(Collections.singletonList(v1));
        assertFalse(badges.hasNewUpload("UC_CHAN_1"));
        assertFalse(badges.hasNewUpload("TechChannel"));

        // Newer video appears in Subscriptions -> dot lights up for both id & title.
        Video v2 = new Video();
        v2.videoId = "vid_new";
        v2.channelId = "UC_CHAN_1";
        v2.secondTitle = "TechChannel";
        badges.recordSubscriptionsFeed(Arrays.asList(v2, v1));
        assertTrue(badges.hasNewUpload("UC_CHAN_1"));
        assertTrue(badges.hasNewUpload("TechChannel"));

        // Opening the channel clears the dot and updates baseline.
        badges.markChannelOpened("UC_CHAN_1", "TechChannel", "vid_new");
        assertFalse(badges.hasNewUpload("UC_CHAN_1"));
        assertFalse(badges.hasNewUpload("TechChannel"));
    }

    @Test
    public void playlistMoveUpDownAndAtomicDiskPersistenceWork() throws Exception {
        File tmp = File.createTempFile("queue_test", ".dat");
        tmp.deleteOnExit();
        tmp.delete();

        Playlist playlist = Playlist.instance();
        playlist.clear();

        Video a = new Video();
        a.videoId = "vidA";
        a.title = "First";
        Video b = new Video();
        b.videoId = "vidB";
        b.title = "Second";
        Video c = new Video();
        c.videoId = "vidC";
        c.title = "Third";

        playlist.add(a);
        playlist.add(b);
        playlist.add(c);
        playlist.setCurrent(a);

        assertTrue(playlist.moveUp(c));
        assertEquals("vidC", playlist.getAll().get(1).videoId);
        assertTrue(playlist.moveDown(a));
        assertEquals("vidA", playlist.getAll().get(1).videoId);
        assertEquals("vidA", playlist.getCurrent().videoId);

        playlist.saveToFile(tmp);
        playlist.clear();
        assertTrue(playlist.getAll().isEmpty());

        playlist.restoreFromFileIfEmpty(tmp);
        assertEquals(3, playlist.getAll().size());
        assertEquals("vidC", playlist.getAll().get(0).videoId);
        assertEquals("vidA", playlist.getCurrent().videoId);

        playlist.clear();
    }

    @Test
    public void sponsorBlockPayloadAndProfanityScannerWorkCorrectly() {
        String json = SponsorBlockSubmitter.buildSubmitPayload("dQw4w9WgXcQ", 12.5, 45.25, "sponsor", 212.0, "user123");
        assertTrue(json.contains("\"videoID\":\"dQw4w9WgXcQ\""));
        assertTrue(json.contains("\"category\":\"sponsor\""));
        assertTrue(json.contains("[12.500,45.250]"));

        assertTrue(SubtitleManager.containsCensoredProfanity("what the [__] was that"));
        assertTrue(SubtitleManager.containsCensoredProfanity("oh [ __ ] no"));
        assertTrue(SubtitleManager.containsCensoredProfanity("[\u00A0__\u00A0]"));
        assertFalse(SubtitleManager.containsCensoredProfanity("normal [music] caption"));
        assertFalse(SubtitleManager.containsCensoredProfanity("hello [_] single underscore"));
        assertFalse(SubtitleManager.containsCensoredProfanity(null));
    }
}
