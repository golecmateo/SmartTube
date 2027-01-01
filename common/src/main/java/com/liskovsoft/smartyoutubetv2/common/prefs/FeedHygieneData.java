package com.liskovsoft.smartyoutubetv2.common.prefs;

import android.annotation.SuppressLint;
import android.content.Context;

import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.prefs.common.DataChangeBase;

import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Smart Feed Hygiene Suite (#5883, #6718, #6710, #6319, #5336, #3867).
 * - Pre-compiled lowercase char[][] blocked keywords (zero regex, zero per-card allocations)
 * - "Watch Until..." bedtime max duration cap
 * - Hide Home Mixes (RD* / Mix cards)
 * - Playlist Shorts/Videos filter
 * - In-place Watch Later / Playlist duration sort
 */
public final class FeedHygieneData extends DataChangeBase {
    private static final String PREF_KEY = "feed_hygiene_data_v1";

    public static final int PLAYLIST_FILTER_ALL = 0;
    public static final int PLAYLIST_FILTER_VIDEOS_ONLY = 1;
    public static final int PLAYLIST_FILTER_SHORTS_ONLY = 2;

    public static final int WL_SORT_DEFAULT = 0;
    public static final int WL_SORT_SHORTEST_FIRST = 1;
    public static final int WL_SORT_LONGEST_FIRST = 2;

    @SuppressLint("StaticFieldLeak")
    private static FeedHygieneData sInstance;
    private final AppPrefs mPrefs;

    private String mBlockedKeywordsRaw = "";
    private char[][] mCompiledKeywords = new char[0][];
    private long mBedtimeMaxDurationMs; // 0 = disabled
    private boolean mHideHomeMixes;
    private int mPlaylistContentFilter = PLAYLIST_FILTER_ALL;
    private int mWatchLaterSortOrder = WL_SORT_DEFAULT;

    private FeedHygieneData(Context context) {
        mPrefs = context != null ? AppPrefs.instance(context) : null;
        restoreData();
    }

    // Package-private for unit tests without Android Context
    FeedHygieneData() {
        mPrefs = null;
    }

    public static synchronized FeedHygieneData instance(Context context) {
        if (sInstance == null) {
            sInstance = new FeedHygieneData(context.getApplicationContext());
        }
        return sInstance;
    }

    public String getBlockedKeywordsRaw() {
        return mBlockedKeywordsRaw;
    }

    public void setBlockedKeywordsRaw(String raw) {
        mBlockedKeywordsRaw = raw != null ? raw.trim() : "";
        mCompiledKeywords = compileKeywords(mBlockedKeywordsRaw);
        persistData();
    }

    public boolean hasBlockedKeywords() {
        return mCompiledKeywords.length > 0;
    }

    public long getBedtimeMaxDurationMs() {
        return mBedtimeMaxDurationMs;
    }

    public void setBedtimeMaxDurationMs(long maxDurationMs) {
        mBedtimeMaxDurationMs = Math.max(0L, maxDurationMs);
        persistData();
    }

    public boolean isHideHomeMixesEnabled() {
        return mHideHomeMixes;
    }

    public void setHideHomeMixesEnabled(boolean hide) {
        mHideHomeMixes = hide;
        persistData();
    }

    public int getPlaylistContentFilter() {
        return mPlaylistContentFilter;
    }

    public void setPlaylistContentFilter(int filter) {
        mPlaylistContentFilter = filter;
        persistData();
    }

    public int getWatchLaterSortOrder() {
        return mWatchLaterSortOrder;
    }

    public void setWatchLaterSortOrder(int sortOrder) {
        mWatchLaterSortOrder = sortOrder;
        persistData();
    }

    /**
     * Compiles comma/semicolon-separated keywords into a flat lowercase char[][] array once on edit.
     */
    public static char[][] compileKeywords(String raw) {
        if (raw == null || raw.isEmpty()) {
            return new char[0][];
        }
        String[] parts = raw.split("[,;\n]+");
        int valid = 0;
        for (String p : parts) {
            if (p != null && !p.trim().isEmpty()) {
                valid++;
            }
        }
        if (valid == 0) {
            return new char[0][];
        }
        char[][] out = new char[valid][];
        int idx = 0;
        for (String p : parts) {
            if (p == null) {
                continue;
            }
            String t = p.trim();
            if (t.isEmpty()) {
                continue;
            }
            char[] chars = new char[t.length()];
            for (int i = 0; i < t.length(); i++) {
                chars[i] = Character.toLowerCase(t.charAt(i));
            }
            out[idx++] = chars;
        }
        return out;
    }

    /**
     * Zero-allocation case-insensitive substring check against pre-compiled char[][] keywords.
     */
    public boolean matchesBlockedKeyword(String text) {
        return matchesAnyKeyword(text, mCompiledKeywords);
    }

    public static boolean matchesAnyKeyword(String text, char[][] keywords) {
        if (text == null || text.isEmpty() || keywords == null || keywords.length == 0) {
            return false;
        }
        final int tLen = text.length();
        for (int k = 0; k < keywords.length; k++) {
            char[] needle = keywords[k];
            final int nLen = needle.length;
            if (nLen == 0 || nLen > tLen) {
                continue;
            }
            final char first = needle[0];
            final int maxStart = tLen - nLen;
            for (int i = 0; i <= maxStart; i++) {
                if (Character.toLowerCase(text.charAt(i)) != first) {
                    continue;
                }
                int j = 1;
                while (j < nLen && Character.toLowerCase(text.charAt(i + j)) == needle[j]) {
                    j++;
                }
                if (j == nLen) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * #6710: Detects YouTube auto-generated Mix cards (playlistId starts with "RD" or title starts with "Mix -").
     */
    public static boolean isHomeMix(Video video) {
        if (video == null) {
            return false;
        }
        if (video.playlistId != null && video.playlistId.startsWith("RD")) {
            return true;
        }
        String title = video.getTitle();
        return title != null && (title.startsWith("Mix - ") || title.startsWith("Mix – "));
    }

    /**
     * #6718: Returns true if the video should be hidden because it exceeds the active bedtime duration cap.
     */
    public boolean exceedsBedtimeCap(Video video) {
        if (mBedtimeMaxDurationMs <= 0L || video == null || video.isLive) {
            return false;
        }
        long durationMs = resolveDurationMs(video);
        return durationMs > 0L && durationMs > mBedtimeMaxDurationMs;
    }

    /** Zero-regex duration resolver: uses video.getDurationMs() or falls back to "MM:SS"/"H:MM:SS" badge. */
    public static long resolveDurationMs(Video video) {
        if (video == null) {
            return -1L;
        }
        long d = video.getDurationMs();
        if (d > 0L) {
            return d;
        }
        String b = video.badge;
        if (b == null || b.isEmpty()) {
            return -1L;
        }
        long totalSec = 0L;
        long part = 0L;
        int colons = 0;
        for (int i = 0, n = b.length(); i < n; i++) {
            char c = b.charAt(i);
            if (c >= '0' && c <= '9') {
                part = part * 10L + (c - '0');
            } else if (c == ':') {
                totalSec = totalSec * 60L + part;
                part = 0L;
                colons++;
            } else {
                return -1L;
            }
        }
        if (colons == 0) {
            return -1L;
        }
        totalSec = totalSec * 60L + part;
        return totalSec > 0L ? totalSec * 1_000L : -1L;
    }

    /**
     * #6319: Returns true if a playlist item should be hidden by the active Shorts/Videos filter.
     */
    public boolean shouldFilterPlaylistItem(Video video) {
        if (mPlaylistContentFilter == PLAYLIST_FILTER_ALL || video == null) {
            return false;
        }
        if (mPlaylistContentFilter == PLAYLIST_FILTER_VIDEOS_ONLY) {
            return video.isShorts;
        }
        if (mPlaylistContentFilter == PLAYLIST_FILTER_SHORTS_ONLY) {
            return !video.isShorts;
        }
        return false;
    }

    /**
     * #5336 / #3867: In-place duration sort for Watch Later / Playlist video lists.
     */
    public void sortWatchLaterInPlace(List<Video> videos) {
        if (mWatchLaterSortOrder == WL_SORT_DEFAULT || videos == null || videos.size() < 2) {
            return;
        }
        final boolean ascending = (mWatchLaterSortOrder == WL_SORT_SHORTEST_FIRST);
        Collections.sort(videos, new Comparator<Video>() {
            @Override
            public int compare(Video a, Video b) {
                long da = resolveDurationMs(a);
                long db = resolveDurationMs(b);
                if (da <= 0L) da = Long.MAX_VALUE;
                if (db <= 0L) db = Long.MAX_VALUE;
                return ascending ? Long.compare(da, db) : Long.compare(db, da);
            }
        });
    }

    public boolean isAnyBrowseFilterActive() {
        return hasBlockedKeywords() || mBedtimeMaxDurationMs > 0L || mHideHomeMixes
                || mPlaylistContentFilter != PLAYLIST_FILTER_ALL
                || mWatchLaterSortOrder != WL_SORT_DEFAULT;
    }

    private void restoreData() {
        if (mPrefs == null) {
            return;
        }
        String data = mPrefs.getData(PREF_KEY);
        String[] split = Helpers.splitData(data);
        mBlockedKeywordsRaw = Helpers.parseStr(split, 0, "");
        mCompiledKeywords = compileKeywords(mBlockedKeywordsRaw);
        mBedtimeMaxDurationMs = Helpers.parseLong(split, 1, 0L);
        mHideHomeMixes = Helpers.parseBoolean(split, 2, false);
        mPlaylistContentFilter = Helpers.parseInt(split, 3, PLAYLIST_FILTER_ALL);
        mWatchLaterSortOrder = Helpers.parseInt(split, 4, WL_SORT_DEFAULT);
    }

    private void persistData() {
        if (mPrefs != null) {
            mPrefs.setData(PREF_KEY, Helpers.mergeData(
                    mBlockedKeywordsRaw,
                    mBedtimeMaxDurationMs,
                    mHideHomeMixes,
                    mPlaylistContentFilter,
                    mWatchLaterSortOrder
            ));
        }
        onDataChange();
    }
}
