package com.liskovsoft.smartyoutubetv2.common.prefs;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.misc.FuzzySettingsIndex;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PhaseNElectricEelReplacementTest {

    @Test
    public void homeRowComposer_reordersAndPinsIndividualChannels() {
        HomeRowComposerData data = new HomeRowComposerData();
        data.setShowHistoryRow(true);
        data.setShowSubscriptionsRow(true);
        data.setShowWatchLaterRow(true);
        assertTrue(data.pinChannelRow("UC12345", "Veritasium"));
        assertTrue(data.isChannelPinned("UC12345"));

        List<HomeRowComposerData.HomeRowSpec> rows = data.getActiveOrderedRows();
        assertEquals(4, rows.size());
        assertEquals(HomeRowComposerData.ROW_HISTORY, rows.get(0).id);
        assertEquals("ch:UC12345", rows.get(3).id);

        // Move pinned channel up twice
        assertTrue(data.moveRowUp("ch:UC12345"));
        assertTrue(data.moveRowUp("ch:UC12345"));
        List<HomeRowComposerData.HomeRowSpec> afterMove = data.getActiveOrderedRows();
        assertEquals("ch:UC12345", afterMove.get(1).id);
        assertEquals("Veritasium", afterMove.get(1).title);

        assertTrue(data.unpinChannelRow("UC12345"));
        assertFalse(data.isChannelPinned("UC12345"));
        assertEquals(3, data.getActiveOrderedRows().size());
    }

    @Test
    public void feedHygiene2_wordPickerAgeParserNotInterestedAndAiDetection() {
        FeedHygieneData hygiene = new FeedHygieneData();

        // 1-click word picker extracts >=3-char unique words and skips already blocked ones
        List<String> words = hygiene.extractBlockableWords("TOP 10 SHOCKING Reaction to AI Video!");
        assertTrue(words.contains("TOP"));
        assertTrue(words.contains("SHOCKING"));
        assertTrue(words.contains("Reaction"));
        assertFalse(words.contains("to"));
        assertFalse(words.contains("AI"));

        assertTrue(hygiene.addBlockedKeyword("Reaction"));
        assertTrue(hygiene.matchesBlockedKeyword("My honest reaction"));
        assertFalse(hygiene.extractBlockableWords("TOP 10 Reaction").contains("Reaction"));

        // Localized age parser (English & German)
        assertEquals(730, FeedHygieneData.estimateAgeDays("2 years ago"));
        assertEquals(730, FeedHygieneData.estimateAgeDays("7,7 Mio. Aufrufe • vor 2 Jahren"));
        assertEquals(90, FeedHygieneData.estimateAgeDays("vor 3 Monaten"));
        assertEquals(14, FeedHygieneData.estimateAgeDays("2 weeks ago"));
        assertEquals(5, FeedHygieneData.estimateAgeDays("vor 5 Tagen"));
        assertEquals(0, FeedHygieneData.estimateAgeDays("3 hours ago"));

        hygiene.setMaxAgeDays(30);
        Video oldVid = new Video();
        oldVid.secondTitle = "Veritasium • vor 2 Jahren";
        Video freshVid = new Video();
        freshVid.secondTitle = "Veritasium • vor 4 Tagen";
        assertTrue(hygiene.isOlderThanMaxAge(oldVid));
        assertFalse(hygiene.isOlderThanMaxAge(freshVid));

        // Persistent Not Interested FIFO ring buffer
        hygiene.markNotInterested("abc12345678");
        assertTrue(hygiene.isNotInterested("abc12345678"));
        assertEquals(1, hygiene.getNotInterestedCount());
        hygiene.clearNotInterested();
        assertFalse(hygiene.isNotInterested("abc12345678"));

        // AI-labeled disclosure detection
        Video aiVid = new Video();
        aiVid.description = "Altered or synthetic content disclosed by creator.";
        assertTrue(FeedHygieneData.isAiLabeled(aiVid));
        Video normalVid = new Video();
        normalVid.description = "Filmed live in Costa Rica.";
        assertFalse(FeedHygieneData.isAiLabeled(normalVid));
    }

    @Test
    public void fuzzySettingsIndex_findsAllPhaseNFeatures() {
        assertFalse(FuzzySettingsIndex.search("quick toggles", 5).isEmpty());
        assertFalse(FuzzySettingsIndex.search("reorder home", 5).isEmpty());
        assertFalse(FuzzySettingsIndex.search("audio only", 5).isEmpty());
        assertFalse(FuzzySettingsIndex.search("frame step", 5).isEmpty());
        assertFalse(FuzzySettingsIndex.search("client fallback", 5).isEmpty());
        assertFalse(FuzzySettingsIndex.search("copy settings", 5).isEmpty());
    }
}
