package com.liskovsoft.smartyoutubetv2.common.prefs;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.misc.FuzzySettingsIndex;

import org.junit.Test;

import java.io.File;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class PhaseK2PowerUxTest {

    @Test
    public void fuzzySettingsIndexScoresAndRanksRelevantEntries() {
        List<FuzzySettingsIndex.Entry> sbResults = FuzzySettingsIndex.search("spon", 5);
        assertFalse(sbResults.isEmpty());
        assertTrue(sbResults.get(0).title.toLowerCase().contains("sponsorblock"));

        List<FuzzySettingsIndex.Entry> amoledResults = FuzzySettingsIndex.search("amoled", 5);
        assertFalse(amoledResults.isEmpty());
        assertTrue(amoledResults.get(0).title.toLowerCase().contains("amoled"));

        // Subsequence match ("sblk" -> SponsorBlock)
        assertTrue(FuzzySettingsIndex.scoreSubsequence("sblk".toCharArray(), "SponsorBlock Categories") > 0);
        assertEquals(0, FuzzySettingsIndex.scoreSubsequence("zzzz".toCharArray(), "SponsorBlock Categories"));
    }

    @Test
    public void channelRulesPersistsFlagsAndSubtitleLanguageAtomically() throws Exception {
        File tmp = File.createTempFile("channel_rules_test", ".dat");
        tmp.deleteOnExit();
        tmp.delete();

        ChannelRulesData rules = new ChannelRulesData(tmp);
        rules.setOriginalAudioLocked("UC_TEST_1", true);
        rules.setSponsorBlockWhitelisted("UC_TEST_1", true);
        rules.setDeArrowSkipped("UC_TEST_1", true);
        rules.setRememberSubtitlesEnabled("UC_TEST_1", true);
        rules.setSubtitleLanguage("UC_TEST_1", "en");

        ChannelRulesData reloaded = new ChannelRulesData(tmp);
        assertTrue(reloaded.isOriginalAudioLocked("UC_TEST_1"));
        assertTrue(reloaded.isSponsorBlockWhitelisted("UC_TEST_1"));
        assertTrue(reloaded.isDeArrowSkipped("UC_TEST_1"));
        assertTrue(reloaded.isRememberSubtitlesEnabled("UC_TEST_1"));
        assertEquals("en", reloaded.getSubtitleLanguage("UC_TEST_1"));

        reloaded.setRememberSubtitlesEnabled("UC_TEST_1", false);
        assertNull(reloaded.getSubtitleLanguage("UC_TEST_1"));
        assertFalse(reloaded.isOriginalAudioLocked("UC_OTHER"));
    }

    @Test
    public void feedHygieneKeywordBlockerAndBedtimeAndSortWorkCorrectly() {
        FeedHygieneData hygiene = new FeedHygieneData();
        hygiene.setBlockedKeywordsRaw("Spoiler, REACTION ; clickbait");

        assertTrue(hygiene.matchesBlockedKeyword("Huge SPOILER Ending Explained"));
        assertTrue(hygiene.matchesBlockedKeyword("My Reaction to the Finale"));
        assertFalse(hygiene.matchesBlockedKeyword("Pure Engineering Deep Dive"));

        Video shortVid = new Video();
        shortVid.videoId = "v1";
        shortVid.badge = "4:30";
        shortVid.isShorts = false;

        Video longVid = new Video();
        longVid.videoId = "v2";
        longVid.badge = "45:00";
        longVid.isShorts = false;

        Video mixVid = new Video();
        mixVid.videoId = "v3";
        mixVid.playlistId = "RDMM12345";
        mixVid.title = "Mix - Lo-fi Beats";

        hygiene.setBedtimeMaxDurationMs(20L * 60_000L);
        assertFalse(hygiene.exceedsBedtimeCap(shortVid));
        assertTrue(hygiene.exceedsBedtimeCap(longVid));
        assertTrue(FeedHygieneData.isHomeMix(mixVid));

        hygiene.setWatchLaterSortOrder(FeedHygieneData.WL_SORT_SHORTEST_FIRST);
        List<Video> list = Arrays.asList(longVid, shortVid);
        hygiene.sortWatchLaterInPlace(list);
        assertEquals("v1", list.get(0).videoId);

        hygiene.setWatchLaterSortOrder(FeedHygieneData.WL_SORT_LONGEST_FIRST);
        hygiene.sortWatchLaterInPlace(list);
        assertEquals("v2", list.get(0).videoId);
    }
}
