package com.liskovsoft.smartyoutubetv2.common.misc;

import androidx.annotation.Nullable;

import com.liskovsoft.mediaserviceinterfaces.MediaItemService;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Playlist;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;

import io.reactivex.disposables.Disposable;

/**
 * Net-Zero-RAM Next-Video Pre-Stager for instant autoplay & Shorts switching (~300-500 ms TTFF).
 * When the active video enters its final 12 seconds, pre-fetches /player format info for the next
 * queued video on a background thread so FormatInfoWrapper's cache and TLS socket are already hot.
 */
public final class NextVideoPreStager {
    private static final String TAG = NextVideoPreStager.class.getSimpleName();
    private static final long PRESTAGE_LEAD_MS = 12_000L;

    private static volatile String sLastPreStagedVideoId;
    private static volatile float[] sCurrentHeatmap;
    private static Disposable sPreStageAction;

    private NextVideoPreStager() {}

    public static void setCurrentHeatmap(@Nullable float[] heatmap) {
        sCurrentHeatmap = heatmap;
    }

    @Nullable
    public static float[] getCurrentHeatmap() {
        return sCurrentHeatmap;
    }

    /**
     * Checks if the current video is within the final 12s and pre-warms the next queued video once.
     */
    public static void maybePreStageNext(@Nullable Video currentVideo, long positionMs, long durationMs) {
        if (currentVideo == null || currentVideo.isLive || durationMs <= 20_000L || positionMs <= 0L) {
            return;
        }
        long remainingMs = durationMs - positionMs;
        if (remainingMs <= 0L || remainingMs > PRESTAGE_LEAD_MS) {
            return;
        }
        Video next = Playlist.instance().getNext();
        if (next == null || next.videoId == null || next.videoId.equals(currentVideo.videoId)) {
            return;
        }
        if (next.videoId.equals(sLastPreStagedVideoId)) {
            return;
        }
        preStageVideoId(next.videoId);
    }

    public static void preStageVideoId(@Nullable String videoId) {
        if (videoId == null || videoId.isEmpty() || videoId.equals(sLastPreStagedVideoId)) {
            return;
        }
        sLastPreStagedVideoId = videoId;
        RxHelper.disposeActions(sPreStageAction);
        MediaItemService service = YouTubeServiceManager.instance().getMediaItemService();
        if (service == null) {
            return;
        }
        sPreStageAction = service.getFormatInfoObserve(videoId)
                .subscribe(
                        info -> Log.d(TAG, "Pre-staged next video format info: %s", videoId),
                        err -> Log.d(TAG, "Pre-stage skipped for %s: %s", videoId, err.getMessage())
                );
    }

    /**
     * Pure zero-allocation helper to locate the highest-intensity "Most Replayed" peak timestamp (ms),
     * skipping the first 3% intro region so it lands on the real highlight moment.
     */
    public static long findHeatmapPeakMs(@Nullable float[] heatmap, long durationMs) {
        if (heatmap == null || heatmap.length < 4 || durationMs <= 0L) {
            return -1L;
        }
        int startIdx = Math.max(1, (int) (heatmap.length * 0.03f));
        int bestIdx = startIdx;
        float bestVal = -1f;
        for (int i = startIdx; i < heatmap.length; i++) {
            if (heatmap[i] > bestVal) {
                bestVal = heatmap[i];
                bestIdx = i;
            }
        }
        if (bestVal <= 0f) {
            return -1L;
        }
        return (long) (((bestIdx + 0.5f) / heatmap.length) * durationMs);
    }

    public static void cancel() {
        RxHelper.disposeActions(sPreStageAction);
        sPreStageAction = null;
    }
}
