package com.liskovsoft.smartyoutubetv2.common.app.models.data;

import android.content.Context;

import com.liskovsoft.sharedutils.helpers.FileHelpers;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Manages a playlist of videos.
 */
public class Playlist {
    private static final int LOW_RAM_PLAYLIST_MAX_SIZE = 50;
    private static final int HIGH_RAM_PLAYLIST_MAX_SIZE = 300;
    private final int mPlaylistMaxSize;
    private final List<Video> mPlaylist;
    private final List<Video> mSyncedItems;
    private int mCurrentIndex;
    private static Playlist sInstance;

    private Playlist() {
        mPlaylist = new ArrayList<>();
        mSyncedItems = new ArrayList<>();
        mCurrentIndex = -1;
        mPlaylistMaxSize = Utils.isEnoughRam() ? HIGH_RAM_PLAYLIST_MAX_SIZE : LOW_RAM_PLAYLIST_MAX_SIZE;
    }

    public static Playlist instance() {
        if (sInstance == null) {
            sInstance = new Playlist();
        }

        return sInstance;
    }

    /**
     * Clears the videos from the playlist.
     */
    public void clear() {
        mPlaylist.clear();
        mCurrentIndex = -1;
    }

    public void clearPosition() {
        mCurrentIndex = -1;
    }

    /**
     * Used to sync list with remotely added items
     */
    public void addAll(List<Video> videos) {
        mPlaylist.removeAll(videos);
        mPlaylist.addAll(videos);
    }

    /**
     * Adds a video to the end of the playlist.
     *
     * @param video to be added to the playlist.
     */
    public void add(Video video) {
        if (Video.isEmpty(video)) {
            return;
        }

        Video current = getCurrent();

        // Skip add currently playing item
        // And replace to correct position sync in fragments
        if (video.equals(current)) {
            replace(current, video);
            return;
        }

        boolean isLastElement = !mPlaylist.isEmpty() && video.equals(mPlaylist.get(mPlaylist.size() - 1));

        remove(video);

        mPlaylist.add(video);

        // Replacing last element? Increase index then.
        if (isLastElement) {
            mCurrentIndex++;
        }

        // Video opened from the browser or suggestions.
        // In this case remove all next items.
        trimPlaylist();
        stripPrevItem();
    }

    public void next(Video video) {
        if (Video.isEmpty(video)) {
            return;
        }

        remove(video);

        int nextIdx = mPlaylist.size() > mCurrentIndex ? mCurrentIndex + 1 : mPlaylist.size() - 1;

        // IndexOutOfBoundsException fix
        if (nextIdx < 0) {
            return;
        }

        mPlaylist.add(nextIdx, video);

        // Video opened from the browser or suggestions.
        // In this case remove all next items.
        trimPlaylist();
        stripPrevItem();
    }

    public void remove(Video video) {
        if (Video.isEmpty(video)) {
            return;
        }

        // Skip remove currently playing item
        //if (video.equals(getCurrent())) {
        //    return;
        //}

        int index = mPlaylist.indexOf(video);

        // If contains
        if (index >= 0) {
            mPlaylist.remove(video);

            // Shift video stack index if needed
            // Don't remove current index. Except this is the last element.
            // Give a chance to replace current element.
            if (index < mCurrentIndex) {
                mCurrentIndex--;
            }

            // Index out of bounds as the result of previous operation.
            // Select last element in this case.
            if (mCurrentIndex >= mPlaylist.size()) {
                mCurrentIndex = mPlaylist.size() - 1;
            }
        }
    }

    public boolean contains(Video video) {
        if (Video.isEmpty(video)) {
            return false;
        }

        return mPlaylist.contains(video);
    }

    public boolean containsAfterCurrent(Video video) {
        if (Video.isEmpty(video)) {
            return false;
        }

        List<Video> afterCurrent = getAllAfterCurrent();

        return afterCurrent != null && afterCurrent.contains(video);
    }

    ///**
    // * Trim playlist if one exceeds needed size or current element not last in the list
    // */
    //private void trimPlaylist() {
    //    int fromIndex = 0;
    //    int toIndex = mCurrentIndex + 1;
    //
    //    boolean isLastElement = mCurrentIndex == (mPlaylist.size() - 1);
    //    boolean playlistTooBig = mPlaylist.size() > PLAYLIST_MAX_SIZE;
    //
    //    if (playlistTooBig) {
    //        fromIndex = mPlaylist.size() - PLAYLIST_MAX_SIZE;
    //    }
    //
    //    if (!isLastElement || playlistTooBig) {
    //        mPlaylist = mPlaylist.subList(fromIndex, toIndex);
    //        mCurrentIndex = mPlaylist.size() - 1;
    //    }
    //}

    /**
     * Moves to the next video in the playlist. If already at the end of the playlist, null will
     * be returned and the position will not change.
     *
     * @return The next video in the playlist.
     */
    public Video getNext() {
        if (mCurrentIndex >= 0 && (mCurrentIndex + 1) < mPlaylist.size()) {
            return mPlaylist.get(mCurrentIndex + 1);
        }

        return null;
    }

    /**
     * Moves to the previous video in the playlist. If the playlist is already at the beginning,
     * null will be returned and the position will not change.
     *
     * @return The previous video in the playlist.
     */
    public Video getPrevious() {
        if ((mCurrentIndex - 1) >= 0) {
            return mPlaylist.get(mCurrentIndex - 1);
        }

        return null;
    }

    public void setCurrent(Video video) {
        if (Video.isEmpty(video)) {
            return;
        }

        int currentPosition = mPlaylist.indexOf(video);

        if (currentPosition >= 0) {
            mCurrentIndex = currentPosition;
        } else {
            add(video);
            mCurrentIndex = mPlaylist.size() - 1;
        }
    }

    public Video getCurrent() {
        if (mCurrentIndex < mPlaylist.size() && mCurrentIndex >= 0) {
            return mPlaylist.get(mCurrentIndex);
        }

        return null;
    }

    public List<Video> getAll() {
        return Collections.unmodifiableList(mPlaylist);
    }

    public List<Video> getAllReversed() {
        List<Video> reversed = new ArrayList<>(mPlaylist.size());
        for (int i = mPlaylist.size() - 1; i >= 0; i--) {
            reversed.add(mPlaylist.get(i));
        }

        return reversed;
    }

    public List<Video> getChangedItems() {
        return Collections.unmodifiableList(mSyncedItems);
    }

    /** #5027: Interactive queue reordering — move item one slot earlier. */
    public boolean moveUp(Video video) {
        int idx = mPlaylist.indexOf(video);
        if (idx <= 0) {
            return false;
        }
        Collections.swap(mPlaylist, idx, idx - 1);
        if (mCurrentIndex == idx) {
            mCurrentIndex = idx - 1;
        } else if (mCurrentIndex == idx - 1) {
            mCurrentIndex = idx;
        }
        return true;
    }

    /** #5027: Interactive queue reordering — move item one slot later. */
    public boolean moveDown(Video video) {
        int idx = mPlaylist.indexOf(video);
        if (idx < 0 || idx >= mPlaylist.size() - 1) {
            return false;
        }
        Collections.swap(mPlaylist, idx, idx + 1);
        if (mCurrentIndex == idx) {
            mCurrentIndex = idx + 1;
        } else if (mCurrentIndex == idx + 1) {
            mCurrentIndex = idx;
        }
        return true;
    }

    private static final String QUEUE_FILE_NAME = "playback_queue_v1.dat";

    /** #4699: Persist playback queue history atomically so queue survives TV restarts / OOM. */
    public void saveToDisk(Context context) {
        if (context == null) {
            return;
        }
        saveToFile(new File(context.getApplicationContext().getFilesDir(), QUEUE_FILE_NAME));
    }

    public void saveToFile(File file) {
        if (file == null) {
            return;
        }
        try {
            StringBuilder sb = new StringBuilder(mPlaylist.size() * 64);
            sb.append(mCurrentIndex).append('\n');
            int max = Math.min(mPlaylist.size(), 50);
            for (int i = 0; i < max; i++) {
                Video v = mPlaylist.get(i);
                if (v == null || v.videoId == null) {
                    continue;
                }
                sb.append(safeField(v.videoId)).append('\t')
                  .append(safeField(v.getTitle())).append('\t')
                  .append(safeField(v.getAuthor())).append('\t')
                  .append(safeField(v.channelId)).append('\t')
                  .append(safeField(v.cardImageUrl)).append('\n');
            }
            FileHelpers.streamToFile(
                    new ByteArrayInputStream(sb.toString().getBytes(StandardCharsets.UTF_8)),
                    file);
        } catch (Throwable ignored) {
            // Best-effort persistence
        }
    }

    /** #4699: Restore persisted queue once if current in-memory queue is empty. */
    public void restoreFromDiskIfEmpty(Context context) {
        if (context == null || !mPlaylist.isEmpty()) {
            return;
        }
        restoreFromFileIfEmpty(new File(context.getApplicationContext().getFilesDir(), QUEUE_FILE_NAME));
    }

    public void restoreFromFileIfEmpty(File file) {
        if (file == null || !file.exists() || !mPlaylist.isEmpty()) {
            return;
        }
        try {
            String raw = FileHelpers.getFileContents(file);
            if (raw == null || raw.isEmpty()) {
                return;
            }
            String[] lines = raw.split("\n");
            if (lines.length < 2) {
                return;
            }
            int savedIdx = Integer.parseInt(lines[0].trim());
            for (int i = 1; i < lines.length; i++) {
                String[] parts = lines[i].split("\t", -1);
                if (parts.length < 1 || parts[0].isEmpty()) {
                    continue;
                }
                Video v = new Video();
                v.videoId = parts[0];
                v.title = parts.length > 1 && !parts[1].isEmpty() ? parts[1] : null;
                v.secondTitle = parts.length > 2 && !parts[2].isEmpty() ? parts[2] : null;
                v.channelId = parts.length > 3 && !parts[3].isEmpty() ? parts[3] : null;
                v.cardImageUrl = parts.length > 4 && !parts[4].isEmpty() ? parts[4] : null;
                v.fromQueue = true;
                mPlaylist.add(v);
            }
            if (!mPlaylist.isEmpty()) {
                mCurrentIndex = Math.max(0, Math.min(savedIdx, mPlaylist.size() - 1));
            }
        } catch (Throwable ignored) {
            // Ignore malformed cache
        }
    }

    private static String safeField(String s) {
        return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    public boolean hasNext() {
        return getNext() != null;
    }

    public List<Video> getAllAfterCurrent() {
        if (mCurrentIndex == -1) {
            return mPlaylist;
        }

        int fromIndex = mCurrentIndex + 1;
        if (fromIndex > 0 && fromIndex < mPlaylist.size()) {
            return mPlaylist.subList(fromIndex, mPlaylist.size());
        }

        return null;
    }

    public void removeAllAfterCurrent() {
        if (mCurrentIndex == -1) {
            return;
        }

        int fromIndex = mCurrentIndex + 1;
        int size = mPlaylist.size();
        if (fromIndex > 0 && fromIndex < size) {
            //mPlaylist = mPlaylist.subList(0, fromIndex);
            mPlaylist.subList(fromIndex, size).clear();
        }
    }

    /**
     * Trim playlist if one exceeds needed size or current element not last in the list
     */
    private void trimPlaylist() {
        int size = mPlaylist.size();
        boolean playlistTooBig = size > mPlaylistMaxSize;

        if (playlistTooBig) {
            int toIndex = size - mPlaylistMaxSize;
            mPlaylist.subList(0, toIndex).clear();
            mCurrentIndex -= toIndex;
        }
    }

    /**
     * Do some cleanup to prevent possible OOM exception
     */
    private void stripPrevItem() {
        if (mCurrentIndex == -1) {
            return;
        }

        int prevPosition = mCurrentIndex - 1;

        if (prevPosition < mPlaylist.size() && prevPosition >= 0) {
            Video prevItem = mPlaylist.get(prevPosition);
            if (prevItem != null) {
                //prevItem.mediaItem = null; // Don't remove: stores feedback tokens
                prevItem.nextMediaItem = null;
                prevItem.shuffleMediaItem = null;
            }
        }
    }

    private void replace(Video origin, Video newItem) {
        int index = mPlaylist.indexOf(origin);

        if (index != -1) {
            mPlaylist.set(index, newItem);
        }
    }

    public void onNewSession() {
        mSyncedItems.clear();
    }

    /**
     * Since all items are clones (saves memory) we need to sync sometimes.
     */
    public void sync(Video origin) {
        if (origin == null) {
            return;
        }

        // Sync to maintain order. Item may be cloned.
        for (Video video : mPlaylist) {
            if (video.equals(origin)) {
                video.sync(origin);
                break;
            }
        }

        // Replace if exists. Item may be cloned.
        mSyncedItems.remove(origin);
        mSyncedItems.add(origin);
    }
}