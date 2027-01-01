package com.liskovsoft.smartyoutubetv2.common.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.liskovsoft.mediaserviceinterfaces.data.PlaylistInfo;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.controllers.SuggestionsController;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.dialogs.menu.VideoMenuPresenter;

import org.junit.Test;

/** Unit tests for Wave K1 UI/UX pure-Java logic (offline QR, chapter detection, playlist filter, description header). */
public class PhaseK1UiTest {

    @Test
    public void testLocalQrCodeGeneratorShortAndLongUrls() {
        // Short YouTube URL -> Version 2 (25x25) or V3 (29x29)
        LocalQrCodeGenerator.Matrix shortQr = LocalQrCodeGenerator.encode("https://youtu.be/LXb3EKWsInQ?t=42");
        assertNotNull(shortQr);
        assertTrue("QR size must be valid 4*V+17", shortQr.size >= 21 && (shortQr.size - 17) % 4 == 0);
        // Verify top-left 7x7 finder pattern outer ring and 3x3 dark core
        assertTrue(shortQr.get(0, 0));
        assertTrue(shortQr.get(6, 0));
        assertTrue(shortQr.get(0, 6));
        assertTrue(shortQr.get(3, 3));
        assertFalse(shortQr.get(1, 1)); // inner white ring of finder
        assertFalse(shortQr.get(7, 0)); // white separator
        // Verify mandatory dark module at (8, size - 8)
        assertTrue(shortQr.get(8, shortQr.size - 8));

        // Long Google Device OAuth URL -> Version 4..6
        LocalQrCodeGenerator.Matrix oauthQr = LocalQrCodeGenerator.encode(
                "https://www.google.com/device?user_code=ABCD-EFGH-IJKL&utm_source=smarttube");
        assertNotNull(oauthQr);
        assertTrue(oauthQr.size >= 29);

        // Empty or oversized (>271 B) returns null safely
        assertNull(LocalQrCodeGenerator.encode(""));
        assertNull(LocalQrCodeGenerator.encode(null));
    }

    @Test
    public void testCreatorTimestampDetectionForAutoChapters() {
        String creatorDesc = "Check out our benchmarks!\n0:00 Intro\n2:15 RAM Analysis\n10:42 Conclusion";
        assertTrue(SuggestionsController.hasCreatorTimestampsInDescription(creatorDesc));

        String noChaptersDesc = "Follow us at https://example.com:8080 for more videos!";
        assertFalse(SuggestionsController.hasCreatorTimestampsInDescription(noChaptersDesc));
        assertFalse(SuggestionsController.hasCreatorTimestampsInDescription(null));
    }

    @Test
    public void testEditablePlaylistFilter() {
        PlaylistInfo wl = fakePlaylist("WL", "Watch Later");
        PlaylistInfo userPl = fakePlaylist("PL1234567890", "My Tech Videos");
        PlaylistInfo radioMix = fakePlaylist("RDCLAK5uy_xyz", "My Mix");
        PlaylistInfo album = fakePlaylist("OLAK5uy_abc", "Album");
        PlaylistInfo liked = fakePlaylist("LL", "Liked Videos");

        assertTrue(AppDialogUtil.isEditablePlaylist(wl));
        assertTrue(AppDialogUtil.isEditablePlaylist(userPl));
        assertFalse(AppDialogUtil.isEditablePlaylist(radioMix));
        assertFalse(AppDialogUtil.isEditablePlaylist(album));
        assertFalse(AppDialogUtil.isEditablePlaylist(liked));
    }

    @Test
    public void testDescriptionMetadataHeaderFormatting() {
        Video v = new Video();
        v.secondTitle = "1.4M views • Dec 2026";
        v.likeCount = "42K";
        String out = VideoMenuPresenter.formatDescriptionWithHeader(v, "Actual video description");
        assertTrue(out.startsWith("1.4M views • Dec 2026"));
        assertTrue(out.contains("42K"));
        assertTrue(out.endsWith("Actual video description"));
    }

    private static PlaylistInfo fakePlaylist(String id, String title) {
        return new PlaylistInfo() {
            @Override public String getTitle() { return title; }
            @Override public String getPlaylistId() { return id; }
            @Override public boolean isSelected() { return false; }
            @Override public int getSize() { return 10; }
            @Override public int getCurrentIndex() { return 0; }
        };
    }
}
