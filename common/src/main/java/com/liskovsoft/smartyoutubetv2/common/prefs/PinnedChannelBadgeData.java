package com.liskovsoft.smartyoutubetv2.common.prefs;

import android.annotation.SuppressLint;
import android.content.Context;

import com.liskovsoft.sharedutils.helpers.FileHelpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * #6184 / #5923 / #5940: Zero-polling new-upload dot tracker for pinned sidebar channels.
 * Passively inspects already-fetched Subscriptions feed items (0 extra HTTP requests!) and tracks
 * whether a channel has a newer videoId than the last time the user opened that channel.
 */
public final class PinnedChannelBadgeData {
    private static final String TAG = PinnedChannelBadgeData.class.getSimpleName();
    private static final String FILE_NAME = "pinned_channel_seen_v1.dat";
    private static final int MAX_ENTRIES = 256;

    @SuppressLint("StaticFieldLeak")
    private static PinnedChannelBadgeData sInstance;
    private final File mStoreFile;
    // Key = normalized channelId or lowercase channel title -> last seen/opened videoId
    private final Map<String, String> mSeenVideoIds = new HashMap<>();
    // Channels observed in Subscriptions with a newer videoId than last opened
    private final Set<String> mChannelsWithNewUpload = new HashSet<>();

    private PinnedChannelBadgeData(Context context) {
        mStoreFile = context != null ? new File(context.getFilesDir(), FILE_NAME) : null;
        load();
    }

    // Package-private for unit tests
    PinnedChannelBadgeData(File storeFile) {
        mStoreFile = storeFile;
        load();
    }

    public static synchronized PinnedChannelBadgeData instance(Context context) {
        if (sInstance == null) {
            sInstance = new PinnedChannelBadgeData(context.getApplicationContext());
        }
        return sInstance;
    }

    private static String normalizeKey(String key) {
        return key != null ? key.trim().toLowerCase() : null;
    }

    /**
     * Passively scans already-loaded Subscriptions videos (ordered newest first).
     * First occurrence of each channel is its newest upload; if it differs from the last opened
     * videoId (and we have a baseline), mark that channel as having a new upload.
     */
    public synchronized void recordSubscriptionsFeed(List<Video> videos) {
        if (videos == null || videos.isEmpty()) {
            return;
        }
        Set<String> seenInThisFeed = new HashSet<>();
        boolean dirty = false;
        for (int i = 0, n = videos.size(); i < n; i++) {
            Video v = videos.get(i);
            if (v == null || v.videoId == null || v.videoId.isEmpty()) {
                continue;
            }
            String idKey = normalizeKey(v.channelId);
            String titleKey = normalizeKey(v.getAuthor());
            if (idKey != null && seenInThisFeed.add(idKey)) {
                dirty |= recordChannelLatest(idKey, v.videoId);
            }
            if (titleKey != null && seenInThisFeed.add(titleKey)) {
                dirty |= recordChannelLatest(titleKey, v.videoId);
            }
        }
        if (dirty) {
            persist();
        }
    }

    private boolean recordChannelLatest(String key, String latestVideoId) {
        String prev = mSeenVideoIds.get(key);
        if (prev == null) {
            if (mSeenVideoIds.size() >= MAX_ENTRIES) {
                mSeenVideoIds.remove(mSeenVideoIds.keySet().iterator().next());
            }
            mSeenVideoIds.put(key, latestVideoId);
            return true;
        }
        if (!prev.equals(latestVideoId)) {
            mChannelsWithNewUpload.add(key);
        }
        return false;
    }

    public synchronized boolean hasNewUpload(String channelIdOrTitle) {
        String k = normalizeKey(channelIdOrTitle);
        return k != null && mChannelsWithNewUpload.contains(k);
    }

    public synchronized void markChannelOpened(String channelId, String channelTitle, String latestVideoId) {
        boolean dirty = false;
        String idKey = normalizeKey(channelId);
        String titleKey = normalizeKey(channelTitle);
        if (idKey != null) {
            mChannelsWithNewUpload.remove(idKey);
            if (latestVideoId != null && !latestVideoId.isEmpty()) {
                mSeenVideoIds.put(idKey, latestVideoId);
                dirty = true;
            }
        }
        if (titleKey != null) {
            mChannelsWithNewUpload.remove(titleKey);
            if (latestVideoId != null && !latestVideoId.isEmpty()) {
                mSeenVideoIds.put(titleKey, latestVideoId);
                dirty = true;
            }
        }
        if (dirty) {
            persist();
        }
    }

    private synchronized void load() {
        if (mStoreFile == null || !mStoreFile.exists()) {
            return;
        }
        try {
            String raw = FileHelpers.getFileContents(mStoreFile);
            if (raw == null || raw.isEmpty()) {
                return;
            }
            int start = 0;
            int len = raw.length();
            while (start < len) {
                int end = raw.indexOf('\n', start);
                if (end < 0) {
                    end = len;
                }
                String line = raw.substring(start, end);
                start = end + 1;
                int tab = line.indexOf('\t');
                if (tab > 0 && tab + 1 < line.length()) {
                    mSeenVideoIds.put(line.substring(0, tab), line.substring(tab + 1));
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to load pinned channel badges: %s", e.getMessage());
        }
    }

    private synchronized void persist() {
        if (mStoreFile == null) {
            return;
        }
        try {
            StringBuilder sb = new StringBuilder(mSeenVideoIds.size() * 32);
            for (Map.Entry<String, String> e : mSeenVideoIds.entrySet()) {
                sb.append(e.getKey()).append('\t').append(e.getValue()).append('\n');
            }
            FileHelpers.streamToFile(
                    new ByteArrayInputStream(sb.toString().getBytes(StandardCharsets.UTF_8)),
                    mStoreFile);
        } catch (Exception e) {
            Log.e(TAG, "Failed to persist pinned channel badges: %s", e.getMessage());
        }
    }
}
