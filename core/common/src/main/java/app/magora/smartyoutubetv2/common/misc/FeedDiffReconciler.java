package app.magora.smartyoutubetv2.common.misc;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.magora.sharedutils.helpers.Helpers;
import app.magora.sharedutils.helpers.VideoIdCodec;
import app.magora.smartyoutubetv2.common.app.models.data.Video;

import java.util.List;

/**
 * Surgical keyed feed reconciliation engine that updates an existing list of {@link Video} cards
 * in place without ever issuing a full-screen clear/redraw flash.
 *
 * <p>Uses lossless 64-bit {@link VideoIdCodec} keys so unchanged cards keep their existing
 * ViewHolder and decoded thumbnail untouched, metadata changes patch in place, and only genuinely
 * changed or inserted/removed slots emit adapter notifications.
 */
public final class FeedDiffReconciler {
    public interface Listener {
        void onItemChanged(int index);
        void onItemRangeInserted(int start, int count);
        void onItemRangeRemoved(int start, int count);
    }

    public static final class DiffStats {
        public int unchanged;
        public int metadataPatched;
        public int replaced;
        public int inserted;
        public int removed;
    }

    private FeedDiffReconciler() {}

    public static long stableKey(@Nullable Video v) {
        if (v == null) {
            return 0L;
        }
        if (v.videoId != null && !v.videoId.isEmpty()) {
            return VideoIdCodec.encodeOrHash(v.videoId);
        }
        if (v.playlistId != null && !v.playlistId.isEmpty()) {
            return VideoIdCodec.encodeOrHash("PL:" + v.playlistId);
        }
        if (v.channelId != null && !v.channelId.isEmpty()) {
            return VideoIdCodec.encodeOrHash("CH:" + v.channelId);
        }
        return VideoIdCodec.encodeOrHash(v.title);
    }

    /**
     * Reconciles {@code current} in place to match {@code incoming}, invoking {@code listener}
     * strictly for mutated slots. Never calls {@code clear()} on a populated list.
     */
    @NonNull
    public static DiffStats reconcileInPlace(
            @NonNull List<Video> current,
            @NonNull List<Video> incoming,
            @Nullable Listener listener) {
        DiffStats stats = new DiffStats();
        int oldSize = current.size();
        int newSize = incoming.size();
        int common = Math.min(oldSize, newSize);

        for (int i = 0; i < common; i++) {
            Video oldItem = current.get(i);
            Video newItem = incoming.get(i);
            long oldKey = stableKey(oldItem);
            long newKey = stableKey(newItem);

            if (oldKey != 0L && oldKey == newKey) {
                boolean visualChanged = hasVisibleDifference(oldItem, newItem);
                // Keep existing object/ViewHolder identity while updating group pointer & metadata.
                oldItem.sync(newItem);
                if (newItem.getGroup() != null) {
                    oldItem.setGroup(newItem.getGroup());
                }
                if (visualChanged) {
                    stats.metadataPatched++;
                    if (listener != null) {
                        listener.onItemChanged(i);
                    }
                } else {
                    stats.unchanged++;
                }
            } else {
                current.set(i, newItem);
                stats.replaced++;
                if (listener != null) {
                    listener.onItemChanged(i);
                }
            }
        }

        if (newSize > oldSize) {
            for (int i = oldSize; i < newSize; i++) {
                current.add(incoming.get(i));
            }
            stats.inserted = newSize - oldSize;
            if (listener != null) {
                listener.onItemRangeInserted(oldSize, stats.inserted);
            }
        } else if (oldSize > newSize) {
            int removeCount = oldSize - newSize;
            for (int i = oldSize - 1; i >= newSize; i--) {
                current.remove(i);
            }
            stats.removed = removeCount;
            if (listener != null) {
                listener.onItemRangeRemoved(newSize, removeCount);
            }
        }

        return stats;
    }

    private static boolean hasVisibleDifference(@Nullable Video a, @Nullable Video b) {
        if (a == b) {
            return false;
        }
        if (a == null || b == null) {
            return true;
        }
        if (Math.round(a.percentWatched) != Math.round(b.percentWatched)) {
            return true;
        }
        if (a.isLive != b.isLive || a.hasNewContent != b.hasNewContent || a.isUpcoming != b.isUpcoming) {
            return true;
        }
        if (!Helpers.equals(a.badge, b.badge)) {
            return true;
        }
        if (!Helpers.equals(a.title, b.title)) {
            return true;
        }
        String aSub = a.secondTitle != null ? a.secondTitle.toString() : null;
        String bSub = b.secondTitle != null ? b.secondTitle.toString() : null;
        return !Helpers.equals(aSub, bSub);
    }
}
