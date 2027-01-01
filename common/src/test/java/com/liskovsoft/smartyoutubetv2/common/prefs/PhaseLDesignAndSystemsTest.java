package com.liskovsoft.smartyoutubetv2.common.prefs;

import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.track.MediaTrack;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PhaseLDesignAndSystemsTest {

    @Test
    public void themeTokensAndCardStyleDataDefaultsAreCalibrated() {
        CardStyleData style = new CardStyleData();
        assertEquals(CardStyleData.SKIN_MODERN_CARDLESS, style.getSkin());
        assertEquals(0, style.getAccentIndex());
        assertFalse(style.isOledBlackCanvas());
        assertTrue(style.isFixedHorizonFocusEnabled());
        assertTrue(style.isFocusDwellPrewarmEnabled());

        ThemeTokens obsidian = ThemeTokens.of(1, false);
        assertEquals(0xFF111215, obsidian.canvas);
        assertEquals(ThemeTokens.ACCENT_COLORS[1], obsidian.accent);
        assertEquals(0xFF5B93FF, ThemeTokens.ACCENT_COLORS[0]);

        ThemeTokens oled = ThemeTokens.of(99, true); // out-of-range clamps safely to index 0
        assertEquals(0xFF000000, oled.canvas);
        assertEquals(ThemeTokens.ACCENT_COLORS[0], oled.accent);
        assertEquals(12, ThemeTokens.ACCENT_COLORS.length);
        assertEquals(12, ThemeTokens.ACCENT_NAMES.length);
    }

    @Test
    public void homeRowComposerDefaultsOffAndTogglesCleanly() {
        HomeRowComposerData composer = new HomeRowComposerData();
        assertFalse(composer.hasAnyCustomHomeRow());
        composer.setShowSubscriptionsRow(true);
        assertTrue(composer.hasAnyCustomHomeRow());
        composer.setShowSubscriptionsRow(false);
        assertFalse(composer.hasAnyCustomHomeRow());
    }

    @Test
    public void mediaTrackPrefersOpusOverMp4aForStereoSuperPackets() {
        assertTrue(MediaTrack.getCodecWeight("opus") > MediaTrack.getCodecWeight("mp4a.40.2"));
        assertTrue(MediaTrack.getCodecWeight("mp4a.40.2") > 0);
        // Video codec weights remain strictly higher and unaffected.
        assertTrue(MediaTrack.getCodecWeight("vp9") > MediaTrack.getCodecWeight("opus"));
        assertTrue(MediaTrack.getCodecWeight("avc1.640028") > MediaTrack.getCodecWeight("opus"));
    }
}
