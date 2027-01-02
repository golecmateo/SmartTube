package app.magora.smartyoutubetv2.common.misc;

import android.os.SystemClock;
import androidx.annotation.Nullable;

import com.google.android.exoplayer2.source.sabr.SabrMuxedMediaPeriod;
import com.google.android.exoplayer2.source.sabr.SabrPreStageHelper;
import com.google.android.exoplayer2.upstream.PreStagedGopCache;
import com.google.android.exoplayer2.util.QuartzTelemetryRing;
import app.magora.mediaserviceinterfaces.MediaItemService;
import app.magora.mediaserviceinterfaces.data.MediaFormat;
import app.magora.mediaserviceinterfaces.data.MediaItemFormatInfo;
import app.magora.sharedutils.mylogger.Log;
import app.magora.sharedutils.okhttp.OkHttpManager;
import app.magora.sharedutils.rx.RxHelper;
import app.magora.smartyoutubetv2.common.app.models.data.Playlist;
import app.magora.smartyoutubetv2.common.app.models.data.Video;
import app.magora.youtubeapi.service.YouTubeServiceManager;

import java.net.InetAddress;
import java.net.URI;

import io.reactivex.Observable;
import io.reactivex.disposables.Disposable;
import io.reactivex.schedulers.Schedulers;
import io.reactivex.subjects.ReplaySubject;

/**
 * Predictive /player format pre-stager and net-zero-RAM first-GOP pre-bufferer.
 *
 * <p>Overlaps network latency across three distinct paths:
 * <ul>
 *   <li><strong>Adaptive Focus-Dwell Prefetch:</strong> Uses an EWMA inter-keystroke cadence
 *       estimator to prefetch {@code /player} format info into a 2-slot LRU micro-cache while the
 *       user reads a video title on Browse, warming the SABR CDN TLS 1.3 socket before OK is pressed.</li>
 *   <li><strong>Pre-Surface Ignition:</strong> Immediately kicks off {@code /player} fetch on click
 *       before {@code PlaybackActivity} inflates its {@code SurfaceView} when dwell didn't hit.</li>
 *   <li><strong>Next-Video Autoplay Pre-Staging:</strong> In the final 12 s of Video N, pre-stages
 *       Video N+1's format info, warms its SABR TLS socket, and buffers up to 900 KB of initial
 *       media bytes into {@link PreStagedGopCache}.</li>
 * </ul>
 */
public final class NextVideoPreStager {
    private static final String TAG = NextVideoPreStager.class.getSimpleName();
    private static final long PRESTAGE_LEAD_MS = 12_000L;
    private static final long DWELL_CACHE_TTL_MS = 90_000L;
    private static final long PLAYBACK_CACHE_TTL_MS = 45_000L;
    private static final int MAX_SLOTS = 2;

    public static final long MIN_DWELL_MS = 380L;
    public static final long MAX_DWELL_MS = 850L;

    private static final class StagedSlot {
        String videoId;
        ReplaySubject<MediaItemFormatInfo> subject;
        long timestampMs;
        long ttlMs;
        @Nullable Disposable disposable;
    }

    private static final Object LOCK = new Object();
    private static final StagedSlot[] SLOTS = new StagedSlot[MAX_SLOTS];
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
     * Computes adaptive focus-dwell trigger delay from the user's EWMA DPAD step cadence:
     * {@code clamp(1.75 * ewmaStepMs, 380 ms, 850 ms)}. Rapid scroll-and-stop triggers quickly
     * (380 ms), while slow card-by-card grazing waits longer (850 ms) to avoid wasted fetches.
     */
    public static long computeAdaptiveDwellMs(long ewmaStepMs) {
        long scaled = (ewmaStepMs * 7L) >>> 2; // 1.75x without float math
        long lo = scaled < MIN_DWELL_MS ? MIN_DWELL_MS : scaled;
        return lo > MAX_DWELL_MS ? MAX_DWELL_MS : lo;
    }

    /**
     * Updates an alpha=1/4 EWMA inter-keystroke step interval in milliseconds.
     */
    public static long updateEwmaStepMs(long currentEwmaMs, long observedDeltaMs) {
        if (observedDeltaMs < 80L || observedDeltaMs > 1_200L) {
            return currentEwmaMs;
        }
        return currentEwmaMs + ((observedDeltaMs - currentEwmaMs) >> 2);
    }

    /**
     * Adaptive Focus-Dwell Prefetch: caches /player format info for up to 2 recently dwelled cards
     * and warms the SABR CDN host TLS 1.3 socket before OK is pressed.
     */
    public static void preStageOnFocusDwell(@Nullable String videoId) {
        startStagedFetch(videoId, /* preWarmHost= */ true, /* warmTlsPool= */ true,
                /* preStageFirstGop= */ false, DWELL_CACHE_TTL_MS);
    }

    /**
     * Pre-Surface Ignition: starts /player format fetch immediately on video click before
     * PlaybackActivity inflates its SurfaceView.
     */
    public static void igniteEarlyFormatInfo(@Nullable String videoId) {
        startStagedFetch(videoId, /* preWarmHost= */ true, /* warmTlsPool= */ true,
                /* preStageFirstGop= */ false, PLAYBACK_CACHE_TTL_MS);
    }

    /**
     * Checks if the current video is within the final 12 s and pre-stages the next queued video once
     * (including <= 900 KB first-GOP staging while Video N's buffer drains).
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
        startStagedFetch(next.videoId, /* preWarmHost= */ true, /* warmTlsPool= */ true,
                /* preStageFirstGop= */ true, PLAYBACK_CACHE_TTL_MS);
    }

    public static void preStageVideoId(@Nullable String videoId) {
        startStagedFetch(videoId, /* preWarmHost= */ true, /* warmTlsPool= */ false,
                /* preStageFirstGop= */ false, PLAYBACK_CACHE_TTL_MS);
    }

    private static void startStagedFetch(
            @Nullable String videoId,
            boolean preWarmHost,
            boolean warmTlsPool,
            boolean preStageFirstGop,
            long ttlMs) {
        if (videoId == null || videoId.isEmpty()) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        synchronized (LOCK) {
            // Check if already hot in either LRU slot.
            for (int i = 0; i < MAX_SLOTS; i++) {
                StagedSlot s = SLOTS[i];
                if (s != null && videoId.equals(s.videoId)
                        && s.subject != null && !s.subject.hasThrowable()
                        && (now - s.timestampMs) < s.ttlMs) {
                    // Promote to MRU slot 0
                    if (i != 0) {
                        SLOTS[i] = SLOTS[0];
                        SLOTS[0] = s;
                    }
                    return;
                }
            }

            MediaItemService service = YouTubeServiceManager.instance().getMediaItemService();
            if (service == null) {
                return;
            }

            // Evict oldest slot (index MAX_SLOTS - 1), shift MRU down, insert new slot at index 0.
            StagedSlot evicted = SLOTS[MAX_SLOTS - 1];
            if (evicted != null) {
                RxHelper.disposeActions(evicted.disposable);
                evicted.disposable = null;
            }
            for (int i = MAX_SLOTS - 1; i > 0; i--) {
                SLOTS[i] = SLOTS[i - 1];
            }

            final StagedSlot slot = new StagedSlot();
            final ReplaySubject<MediaItemFormatInfo> subject = ReplaySubject.createWithSize(1);
            slot.videoId = videoId;
            slot.subject = subject;
            slot.timestampMs = now;
            slot.ttlMs = ttlMs;
            SLOTS[0] = slot;

            slot.disposable = service.getFormatInfoObserve(videoId)
                    .subscribeOn(Schedulers.io())
                    .subscribe(
                            info -> {
                                if (info != null) {
                                    if (preWarmHost) {
                                        preWarmMediaCdnHostAsync(info.getServerAbrStreamingUrl(), warmTlsPool);
                                    }
                                    if (preStageFirstGop && !info.isLive()) {
                                        preStageFirstGopAsync(videoId, info);
                                    }
                                }
                                subject.onNext(info);
                                subject.onComplete();
                            },
                            err -> {
                                Log.d(TAG, "Pre-stage failed for %s: %s", videoId, err.getMessage());
                                synchronized (LOCK) {
                                    for (int i = 0; i < MAX_SLOTS; i++) {
                                        if (SLOTS[i] == slot) {
                                            SLOTS[i] = null;
                                        }
                                    }
                                }
                                subject.onError(err);
                            }
                    );
        }
    }

    /**
     * Consumes an already in-flight or completed pre-staged format Observable if it matches
     * {@code videoId} and is fresh within its slot TTL; otherwise returns {@code null}.
     */
    @Nullable
    public static Observable<MediaItemFormatInfo> consumePreStagedObserve(@Nullable String videoId) {
        if (videoId == null || videoId.isEmpty()) {
            return null;
        }
        long now = SystemClock.elapsedRealtime();
        synchronized (LOCK) {
            for (int i = 0; i < MAX_SLOTS; i++) {
                StagedSlot s = SLOTS[i];
                if (s != null && videoId.equals(s.videoId)
                        && s.subject != null && !s.subject.hasThrowable()
                        && (now - s.timestampMs) < s.ttlMs) {
                    ReplaySubject<MediaItemFormatInfo> hit = s.subject;
                    SLOTS[i] = null;
                    QuartzTelemetryRing.getInstance().recordPreSurfaceHit();
                    return hit;
                }
            }
        }
        return null;
    }

    /**
     * Warms DNS (and when {@code warmTlsPool} is true, opens a reusable TLS 1.3 socket into
     * OkHttp's ConnectionPool via HEAD /generate_204) for the upcoming SABR edge host.
     */
    public static void preWarmMediaCdnHostAsync(@Nullable String sabrUrl, boolean warmTlsPool) {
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
                            // Keeps TLS 1.3 socket warm in OkHttp ConnectionPool for the first SABR POST.
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        });
    }

    /**
     * Stages up to 900 KB of Video N+1's initial bytes into {@link PreStagedGopCache} during
     * Video N's final draining tail: handles both direct/DASH range URLs and SABR init+GOP POSTs.
     */
    private static void preStageFirstGopAsync(String videoId, MediaItemFormatInfo info) {
        // Path 1: Direct/DASH range URL if available
        java.util.List<MediaFormat> formats = info.getAdaptiveFormats();
        if (formats != null && !formats.isEmpty()) {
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
            if (candidateUrl != null) {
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
                return;
            }
        }

        // Path 2: SABR VOD streams — execute a lightweight background rn=0 POST (<= 900 KB trimmed
        // to an exact UMP part boundary) into PreStagedGopCache so Video N+1 starts from RAM.
        SabrPreStageHelper.PreStageRequest sabrReq = SabrPreStageHelper.buildAutoplayInitRequest(videoId, info);
        if (sabrReq != null) {
            preStageSabrPostAsync(sabrReq.url, sabrReq.body, sabrReq.cacheKey);
            return;
        }

        String sabrUrl = info.getServerAbrStreamingUrl();
        if (sabrUrl != null && !sabrUrl.isEmpty()) {
            preWarmMediaCdnHostAsync(sabrUrl, true);
        }
    }

    /**
     * Executes a single background SABR POST reading at most {@link PreStagedGopCache#MAX_GOP_BYTES}
     * (900 KB) and stores the UMP-part-aligned prefix in {@link PreStagedGopCache} for 0 ms RAM
     * playback on autoplay N+1 or RTT-adaptive SponsorBlock post-skip seeks.
     */
    public static void preStageSabrPostAsync(
            @Nullable String url, @Nullable byte[] requestBody, @Nullable String cacheKey) {
        if (url == null || url.isEmpty() || requestBody == null || requestBody.length == 0
                || cacheKey == null || cacheKey.isEmpty()) {
            return;
        }
        Schedulers.io().scheduleDirect(() -> {
            try {
                okhttp3.RequestBody body = okhttp3.RequestBody.create(
                        okhttp3.MediaType.parse("application/x-protobuf"), requestBody);
                okhttp3.Request req = new okhttp3.Request.Builder()
                        .url(url)
                        .post(body)
                        .header("Accept", "application/vnd.yt-ump")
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
                        PreStagedGopCache.putSabr(cacheKey, buf, total);
                    }
                }
            } catch (Throwable ignored) {
            }
        });
    }

    /**
     * Locates the highest-intensity "Most Replayed" peak timestamp (ms), skipping the first 3%
     * intro region so it lands on the real highlight moment.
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
            for (int i = 0; i < MAX_SLOTS; i++) {
                StagedSlot s = SLOTS[i];
                if (s != null) {
                    RxHelper.disposeActions(s.disposable);
                    SLOTS[i] = null;
                }
            }
        }
    }
}
