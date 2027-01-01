package com.liskovsoft.smartyoutubetv2.common.misc;

import android.os.SystemClock;
import androidx.annotation.Nullable;

import com.google.android.exoplayer2.upstream.PreStagedGopCache;
import com.google.android.exoplayer2.util.QuartzTelemetryRing;
import com.liskovsoft.mediaserviceinterfaces.MediaItemService;
import com.liskovsoft.mediaserviceinterfaces.data.MediaFormat;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.sharedutils.okhttp.OkHttpManager;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Playlist;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;

import java.net.InetAddress;
import java.net.URI;

import io.reactivex.Observable;
import io.reactivex.disposables.Disposable;
import io.reactivex.schedulers.Schedulers;
import io.reactivex.subjects.ReplaySubject;

/**
 * Pre-Surface SABR Ignition & Net-Zero-RAM Next-Video Pre-Stager.
 *
 * <p>Eliminates serialized click-to-play latency in two ways:
 * <ul>
 *   <li><strong>Pre-Surface Ignition:</strong> The instant a video is clicked in Browse (before
 *       {@code PlaybackActivity} spends ~550 ms inflating Leanback + {@code SurfaceView}), starts
 *       {@code /player} format fetch in parallel into a hot 1-slot {@link ReplaySubject} so
 *       {@code VideoLoaderController.onEngineInitialized()} receives it with ~0 ms extra wait!</li>
 *   <li><strong>Net-Zero-RAM Next-Video Pre-Staging:</strong> In the final 12 s of playback,
 *       pre-fetches the next queued video's {@link MediaItemFormatInfo} and pre-resolves its SABR
 *       CDN host so autoplay/Shorts transitions launch immediately.</li>
 * </ul>
 */
public final class NextVideoPreStager {
    private static final String TAG = NextVideoPreStager.class.getSimpleName();
    private static final long PRESTAGE_LEAD_MS = 12_000L;
    private static final long CACHE_TTL_MS = 45_000L;

    private static final Object LOCK = new Object();
    @Nullable private static String sStagedVideoId;
    @Nullable private static ReplaySubject<MediaItemFormatInfo> sStagedSubject;
    private static long sStagedTimestampMs;
    @Nullable private static Disposable sStagedDisposable;

    private static volatile float[] sCurrentHeatmap;

    private NextVideoPreStager() {}

    public static void setCurrentHeatmap(@Nullable float[] heatmap) {
        sCurrentHeatmap = heatmap;
    }

    @Nullable
    public static float[] getCurrentHeatmap() {
        return sCurrentHeatmap;
    }

    /**
     * Pre-Surface Ignition: kicks off /player format fetch immediately on video click BEFORE
     * PlaybackActivity inflates its SurfaceView, overlapping ~400-550 ms of Activity startup
     * directly underneath the YouTube /player network RTT!
     */
    public static void igniteEarlyFormatInfo(@Nullable String videoId) {
        startStagedFetch(videoId, /* preWarmHost= */ true, /* preStageFirstGop= */ false);
    }

    /**
     * Checks if the current video is within the final 12 s and pre-stages the next queued video once
     * (including net-zero-RAM <= 900 KB first-GOP staging while Video N's buffer drains).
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
        startStagedFetch(next.videoId, /* preWarmHost= */ true, /* preStageFirstGop= */ true);
    }

    public static void preStageVideoId(@Nullable String videoId) {
        startStagedFetch(videoId, /* preWarmHost= */ true, /* preStageFirstGop= */ false);
    }

    private static void startStagedFetch(@Nullable String videoId, boolean preWarmHost, boolean preStageFirstGop) {
        if (videoId == null || videoId.isEmpty()) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        synchronized (LOCK) {
            if (videoId.equals(sStagedVideoId)
                    && sStagedSubject != null
                    && !sStagedSubject.hasThrowable()
                    && (now - sStagedTimestampMs) < CACHE_TTL_MS) {
                return;
            }
            RxHelper.disposeActions(sStagedDisposable);
            MediaItemService service = YouTubeServiceManager.instance().getMediaItemService();
            if (service == null) {
                return;
            }
            ReplaySubject<MediaItemFormatInfo> subject = ReplaySubject.createWithSize(1);
            sStagedVideoId = videoId;
            sStagedSubject = subject;
            sStagedTimestampMs = now;

            sStagedDisposable = service.getFormatInfoObserve(videoId)
                    .subscribeOn(Schedulers.io())
                    .subscribe(
                            info -> {
                                if (info != null) {
                                    if (preWarmHost) {
                                        preWarmMediaCdnHostAsync(info.getServerAbrStreamingUrl(), preStageFirstGop);
                                    }
                                    if (preStageFirstGop && !info.isLive()) {
                                        preStageFirstGopAsync(info);
                                    }
                                }
                                subject.onNext(info);
                                subject.onComplete();
                            },
                            err -> {
                                Log.d(TAG, "Pre-stage failed for %s: %s", videoId, err.getMessage());
                                synchronized (LOCK) {
                                    if (sStagedSubject == subject) {
                                        sStagedVideoId = null;
                                        sStagedSubject = null;
                                    }
                                }
                                subject.onError(err);
                            }
                    );
        }
    }

    /**
     * Consumes an already in-flight or completed pre-staged format Observable if it matches
     * {@code videoId} and is fresh within {@link #CACHE_TTL_MS}; otherwise returns {@code null}.
     */
    @Nullable
    public static Observable<MediaItemFormatInfo> consumePreStagedObserve(@Nullable String videoId) {
        if (videoId == null || videoId.isEmpty()) {
            return null;
        }
        long now = SystemClock.elapsedRealtime();
        synchronized (LOCK) {
            if (videoId.equals(sStagedVideoId)
                    && sStagedSubject != null
                    && !sStagedSubject.hasThrowable()
                    && (now - sStagedTimestampMs) < CACHE_TTL_MS) {
                ReplaySubject<MediaItemFormatInfo> hit = sStagedSubject;
                // Consume once so a manual reload always fetches a fresh session.
                sStagedVideoId = null;
                sStagedSubject = null;
                sStagedDisposable = null;
                QuartzTelemetryRing.getInstance().recordPreSurfaceHit();
                return hit;
            }
        }
        return null;
    }

    /**
     * Warms DNS (and when {@code warmTlsPool} is true, opens a reusable TLS 1.3 socket into
     * OkHttp's ConnectionPool via HEAD /generate_204) for the upcoming SABR edge host.
     */
    private static void preWarmMediaCdnHostAsync(@Nullable String sabrUrl, boolean warmTlsPool) {
        if (sabrUrl == null || sabrUrl.isEmpty()) {
            return;
        }
        Schedulers.io().scheduleDirect(() -> {
            try {
                String host = URI.create(sabrUrl).getHost();
                if (host != null && !host.isEmpty()) {
                    InetAddress.getByName(host);
                    if (warmTlsPool) {
                        okhttp3.Request req = new okhttp3.Request.Builder()
                                .url("https://" + host + "/generate_204")
                                .head()
                                .build();
                        try (okhttp3.Response ignored = OkHttpManager.instance().getClient().newCall(req).execute()) {
                            // Keeps TLS 1.3 socket warm in OkHttp ConnectionPool for Video N+1's first SABR POST.
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        });
    }

    /**
     * Net-Zero-RAM First-GOP Pre-Buffer: during Video N's final 12 s draining tail, stages up to
     * 900 KB of Video N+1's first direct/DASH video init+GOP bytes into {@link PreStagedGopCache}
     * so transitions open with 0 network RTT when direct URLs are available.
     */
    private static void preStageFirstGopAsync(MediaItemFormatInfo info) {
        java.util.List<MediaFormat> formats = info.getAdaptiveFormats();
        if (formats == null || formats.isEmpty()) {
            return;
        }
        String candidateUrl = null;
        for (int i = 0; i < formats.size(); i++) {
            MediaFormat f = formats.get(i);
            if (f != null && f.getWidth() > 0 && f.getWidth() <= 1920
                    && !f.isSr() && !f.isDubPicture()
                    && f.getUrl() != null && !f.getUrl().isEmpty()) {
                candidateUrl = f.getUrl();
                break;
            }
        }
        if (candidateUrl == null) {
            return;
        }
        final String targetUrl = candidateUrl;
        Schedulers.io().scheduleDirect(() -> {
            try {
                okhttp3.Request req = new okhttp3.Request.Builder()
                        .url(targetUrl)
                        .header("Range", "bytes=0-" + (PreStagedGopCache.MAX_GOP_BYTES - 1))
                        .build();
                try (okhttp3.Response resp = OkHttpManager.instance().getClient().newCall(req).execute()) {
                    if (!resp.isSuccessful() || resp.body() == null) {
                        return;
                    }
                    java.io.InputStream is = resp.body().byteStream();
                    byte[] buf = new byte[PreStagedGopCache.MAX_GOP_BYTES];
                    int total = 0;
                    while (total < buf.length) {
                        int n = is.read(buf, total, buf.length - total);
                        if (n <= 0) {
                            break;
                        }
                        total += n;
                    }
                    if (total > 0) {
                        PreStagedGopCache.put(targetUrl, buf, total);
                    }
                }
            } catch (Throwable ignored) {
            }
        });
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
        PreStagedGopCache.clear();
        synchronized (LOCK) {
            RxHelper.disposeActions(sStagedDisposable);
            sStagedDisposable = null;
            sStagedVideoId = null;
            sStagedSubject = null;
        }
    }
}
