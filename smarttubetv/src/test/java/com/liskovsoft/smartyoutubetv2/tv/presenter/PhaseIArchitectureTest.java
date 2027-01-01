package com.liskovsoft.smartyoutubetv2.tv.presenter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/** Unit tests for Phase I browse thumbnail canonicalization. */
public class PhaseIArchitectureTest {

    @Test
    public void testCanonicalizeThumbUrlApi21PlusToMqdefaultWebp() {
        String hq720 = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hq720.jpg?sqp=-oaymwEcCNAFEJQDSFXyq4qpAw4IARUAAIhCGAFwAcABBg==";
        assertEquals(
                "https://i.ytimg.com/vi_webp/dQw4w9WgXcQ/mqdefault.webp",
                VideoCardPresenter.canonicalizeCardThumbUrl(hq720, 320, 34));

        String maxres = "https://i.ytimg.com/vi_webp/abc_123-XYZ/maxresdefault.webp";
        assertEquals(
                "https://i.ytimg.com/vi_webp/abc_123-XYZ/mqdefault.webp",
                VideoCardPresenter.canonicalizeCardThumbUrl(maxres, 280, 21));
    }

    @Test
    public void testCanonicalizeThumbUrlPreApi21ToMqdefaultJpg() {
        String hq = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg";
        assertEquals(
                "https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg",
                VideoCardPresenter.canonicalizeCardThumbUrl(hq, 300, 19));
    }

    @Test
    public void testCanonicalizeLeavesLargeCardsClickbaitFramesAndChannelIconsUntouched() {
        String hq720 = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hq720.jpg";
        // Large card (> 360px) preserves HD thumbnail
        assertEquals(hq720, VideoCardPresenter.canonicalizeCardThumbUrl(hq720, 480, 34));

        // ClickbaitRemover mid-video frame (hq1/hq2/hq3) is preserved
        String clickbait = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hq2.jpg";
        assertEquals(clickbait, VideoCardPresenter.canonicalizeCardThumbUrl(clickbait, 320, 34));

        // Channel avatars / banners are untouched
        String avatar = "https://yt3.ggpht.com/ytc/AIdro_kxyz=s176-c-k-c0x00ffffff-no-rj";
        assertEquals(avatar, VideoCardPresenter.canonicalizeCardThumbUrl(avatar, 320, 34));

        // Null / invalid IDs
        assertNull(VideoCardPresenter.canonicalizeCardThumbUrl(null, 320, 34));
        String shortId = "https://i.ytimg.com/vi/short/hq720.jpg";
        assertEquals(shortId, VideoCardPresenter.canonicalizeCardThumbUrl(shortId, 320, 34));
    }
}
