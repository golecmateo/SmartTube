package com.google.android.exoplayer2.source.sabr;

import android.net.Uri;
import android.os.SystemClock;
import android.util.LongSparseArray;
import android.util.SparseIntArray;

import androidx.annotation.Nullable;

import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.Format;
import com.google.android.exoplayer2.FormatHolder;
import com.google.android.exoplayer2.SeekParameters;
import com.google.android.exoplayer2.decoder.DecoderInputBuffer;
import com.google.android.exoplayer2.extractor.DefaultExtractorInput;
import com.google.android.exoplayer2.extractor.Extractor;
import com.google.android.exoplayer2.extractor.ExtractorInput;
import com.google.android.exoplayer2.extractor.ExtractorOutput;
import com.google.android.exoplayer2.extractor.PositionHolder;
import com.google.android.exoplayer2.extractor.SeekMap;
import com.google.android.exoplayer2.extractor.TrackOutput;
import com.google.android.exoplayer2.extractor.mkv.MatroskaExtractor;
import com.google.android.exoplayer2.extractor.mp4.FragmentedMp4Extractor;
import com.google.android.exoplayer2.source.CompositeSequenceableLoaderFactory;
import com.google.android.exoplayer2.source.MediaSourceEventListener.EventDispatcher;
import com.google.android.exoplayer2.source.SampleQueue;
import com.google.android.exoplayer2.source.SampleStream;
import com.google.android.exoplayer2.source.SequenceableLoader;
import com.google.android.exoplayer2.source.TrackGroup;
import com.google.android.exoplayer2.source.TrackGroupArray;
import com.google.android.exoplayer2.source.chunk.ChunkSampleStream;
import com.google.android.exoplayer2.source.sabr.manifest.AdaptationSet;
import com.google.android.exoplayer2.source.sabr.manifest.Period;
import com.google.android.exoplayer2.source.sabr.manifest.Representation;
import com.google.android.exoplayer2.source.sabr.manifest.SabrManifest;
import com.google.android.exoplayer2.source.sabr.parser.SabrStream;
import com.google.android.exoplayer2.source.sabr.parser.exceptions.BrokenResponseError;
import com.google.android.exoplayer2.source.sabr.parser.exceptions.PoTokenError;
import com.google.android.exoplayer2.source.sabr.parser.exceptions.SabrBackoffError;
import com.google.android.exoplayer2.source.sabr.parser.exceptions.SabrProtocolError;
import com.google.android.exoplayer2.source.sabr.parser.exceptions.SabrReloadPlayerError;
import com.google.android.exoplayer2.source.sabr.parser.exceptions.SabrStreamError;
import com.google.android.exoplayer2.source.sabr.parser.models.FormatSelector;
import com.google.android.exoplayer2.source.sabr.parser.parts.MediaSegmentDataSabrPart;
import com.google.android.exoplayer2.source.sabr.parser.parts.MediaSegmentEndSabrPart;
import com.google.android.exoplayer2.source.sabr.parser.parts.PoTokenStatusSabrPart;
import com.google.android.exoplayer2.source.sabr.parser.parts.RefreshPlayerResponseSabrPart;
import com.google.android.exoplayer2.source.sabr.parser.parts.SabrPart;
import com.google.android.exoplayer2.source.sabr.protos.misc.FormatId;
import com.google.android.exoplayer2.source.sabr.protos.videostreaming.MediaHeader;
import com.google.android.exoplayer2.trackselection.TrackSelection;
import com.google.android.exoplayer2.upstream.Allocator;
import com.google.android.exoplayer2.upstream.DataSource;
import com.google.android.exoplayer2.upstream.DataSpec;
import com.google.android.exoplayer2.upstream.HttpDataSource.InvalidResponseCodeException;
import com.google.android.exoplayer2.upstream.LoadErrorHandlingPolicy;
import com.google.android.exoplayer2.upstream.Loader;
import com.google.android.exoplayer2.upstream.Loader.LoadErrorAction;
import com.google.android.exoplayer2.upstream.Loader.Loadable;
import com.google.android.exoplayer2.upstream.LoaderErrorThrower;
import com.google.android.exoplayer2.upstream.StatsDataSource;
import com.google.android.exoplayer2.upstream.TransferListener;
import com.google.android.exoplayer2.util.Assertions;
import com.google.android.exoplayer2.util.Log;
import com.google.android.exoplayer2.util.MimeTypes;
import com.google.android.exoplayer2.util.ParsableByteArray;
import com.google.android.exoplayer2.util.Util;

import java.io.EOFException;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Single-socket multiplexed VOD {@link SabrPeriod} that fetches both video and audio over ONE
 * {@link Loader} thread, ONE TLS socket, and ONE interleaved {@code VideoPlaybackAbrRequest}.
 *
 * <p>Eliminates the duplicate {@code Loader:ChunkSampleStream} thread, duplicate BoringSSL socket,
 * duplicate HTTP POSTs, and 4-POST cold-start waterfall (init+first media segment for both tracks
 * arrive in a single {@code rn=0} response). External text/caption tracks still load lazily via
 * lightweight single-sample {@link ChunkSampleStream}s when selected.
 */
public final class SabrMuxedMediaPeriod
        implements SabrPeriod,
        Loader.Callback<SabrMuxedMediaPeriod.SabrMuxedLoadable>,
        Loader.ReleaseCallback,
        SequenceableLoader.Callback<ChunkSampleStream<SabrChunkSource>>,
        ChunkSampleStream.ReleaseCallback<SabrChunkSource> {

    private static final String TAG = "SabrMuxedPeriod";
    private static final int SLOT_VIDEO = 0;
    private static final int SLOT_AUDIO = 1;
    private static final int SLOT_COUNT = 2;

    private static final long END_OF_STREAM_SEEK_TOLERANCE_US = 500_000L;
    private static final long NEAR_END_TOLERANCE_US = 700_000L;
    private static final long NO_MEDIA_NEAR_END_WINDOW_US = 5_000_000L;
    private static final int END_ANSWERS = 2;
    private static final long MAX_BACKOFF_MS = 15_000L;
    private static final long SESSION_WAIT_POLL_MS = 50L;
    private static final String MALFORMED_CONFIG = "sabr.malformed_config";
    private static final int FIFO_SLAB_BYTES = 32 * 1024;
    private static final int FIFO_YIELD_THRESHOLD_BYTES = 64 * 1024;
    private static final int MAX_POOLED_SLABS = 16;
    @Nullable private static volatile java.lang.ref.WeakReference<SabrMuxedMediaPeriod> sActivePeriod;

    private static final Map<String, String> SABR_HEADERS;
    static {
        Map<String, String> h = new HashMap<>(2);
        h.put("Content-Type", "application/x-protobuf");
        h.put("Accept", "application/vnd.yt-ump");
        SABR_HEADERS = Collections.unmodifiableMap(h);
    }

    private final int id;
    private final SabrChunkSource.Factory chunkSourceFactory;
    @Nullable private final TransferListener transferListener;
    private final LoadErrorHandlingPolicy loadErrorHandlingPolicy;
    private final EventDispatcher eventDispatcher;
    private final long elapsedRealtimeOffsetMs;
    private final LoaderErrorThrower manifestLoaderErrorThrower;
    private final Allocator allocator;
    private final CompositeSequenceableLoaderFactory compositeSequenceableLoaderFactory;

    private final TrackGroupArray trackGroups;
    private final int[] trackGroupTypes;
    private final int[][] trackGroupAdaptationSetIndices;

    private final Loader loader;
    private final DataSource rawDataSource;
    private final StatsDataSource statsDataSource;
    private final SabrStream sabrStream;
    private final TrackSlot[] slots = new TrackSlot[SLOT_COUNT];
    private final ArrayDeque<byte[]> slabPool = new ArrayDeque<>(MAX_POOLED_SLABS);

    private SabrManifest manifest;
    private int periodIndex;
    private long periodDurationUs;

    @Nullable private Callback callback;
    private ChunkSampleStream<SabrChunkSource>[] auxSampleStreams;
    private SequenceableLoader auxCompositeLoader;
    private boolean notifiedReadingStarted;
    private boolean released;

    private long lastPlaybackPositionUs;
    private long lastSeekPositionUs;
    private long pendingResetPositionUs = C.TIME_UNSET;
    private long pendingSeekForRequestUs = C.TIME_UNSET;
    private boolean pendingHardReset;
    private boolean loadingFinished;
    private int requestSessionId;
    private long nextLoadNotBeforeMs = C.TIME_UNSET;
    private int loadEpoch;

    public static boolean canMuxPeriod(Period period) {
        if (period == null || period.adaptationSets == null || period.adaptationSets.isEmpty()) {
            return false;
        }
        boolean hasVideo = false;
        boolean hasAudio = false;
        for (int i = 0; i < period.adaptationSets.size(); i++) {
            AdaptationSet set = period.adaptationSets.get(i);
            if (set.representations == null || set.representations.isEmpty()) {
                continue;
            }
            if (set.type == C.TRACK_TYPE_VIDEO) {
                hasVideo = true;
            } else if (set.type == C.TRACK_TYPE_AUDIO) {
                hasAudio = true;
            }
        }
        return hasVideo && hasAudio;
    }

    /** Canonical PreStagedGopCache key for SABR VOD POST requests. */
    public static String buildSabrCacheKey(
            @Nullable String videoId, int videoItag, int audioItag, long timeMs) {
        if (videoId == null || videoId.isEmpty()) {
            return null;
        }
        long secBucket = Math.max(0L, timeMs) / 1_000L;
        return "sabr:" + videoId + ":" + videoItag + ":" + audioItag + ":" + secBucket;
    }

    public SabrMuxedMediaPeriod(
            int id,
            SabrManifest manifest,
            int periodIndex,
            DefaultSabrChunkSource.Factory chunkSourceFactory,
            @Nullable TransferListener transferListener,
            LoadErrorHandlingPolicy loadErrorHandlingPolicy,
            EventDispatcher eventDispatcher,
            long elapsedRealtimeOffsetMs,
            LoaderErrorThrower manifestLoaderErrorThrower,
            Allocator allocator,
            CompositeSequenceableLoaderFactory compositeSequenceableLoaderFactory) {
        this.id = id;
        this.manifest = manifest;
        this.periodIndex = periodIndex;
        this.periodDurationUs = manifest.getPeriodDurationUs(periodIndex);
        this.chunkSourceFactory = chunkSourceFactory;
        this.transferListener = transferListener;
        this.loadErrorHandlingPolicy = loadErrorHandlingPolicy;
        this.eventDispatcher = eventDispatcher;
        this.elapsedRealtimeOffsetMs = elapsedRealtimeOffsetMs;
        this.manifestLoaderErrorThrower = manifestLoaderErrorThrower;
        this.allocator = allocator;
        this.compositeSequenceableLoaderFactory = compositeSequenceableLoaderFactory;

        Period period = manifest.getPeriod(periodIndex);
        List<AdaptationSet> adaptationSets = period.adaptationSets;
        int count = adaptationSets.size();
        TrackGroup[] groups = new TrackGroup[count];
        trackGroupTypes = new int[count];
        trackGroupAdaptationSetIndices = new int[count][];
        for (int i = 0; i < count; i++) {
            AdaptationSet set = adaptationSets.get(i);
            List<Representation> reps = set.representations;
            Format[] formats = new Format[reps.size()];
            for (int j = 0; j < reps.size(); j++) {
                formats[j] = reps.get(j).format;
            }
            groups[i] = new TrackGroup(formats);
            trackGroupTypes[i] = set.type;
            trackGroupAdaptationSetIndices[i] = new int[]{i};
        }
        this.trackGroups = new TrackGroupArray(groups);

        this.loader = new Loader("Loader:SabrMuxed");
        DataSource ds = chunkSourceFactory.getDataSourceFactory().createDataSource();
        if (transferListener != null) {
            ds.addTransferListener(transferListener);
        }
        this.rawDataSource = ds;
        this.statsDataSource = new StatsDataSource(ds);
        this.sabrStream = manifest.getMuxedSabrStream();

        if (ds instanceof SabrNextHost.Receiver) {
            ((SabrNextHost.Receiver) ds).setNextHost(this::moveToNextHost);
        }
        if (!manifest.isLive() && ds instanceof SabrSessionRenewal.Receiver) {
            ((SabrSessionRenewal.Receiver) ds).setSessionRenewal(new SabrSessionRenewal() {
                @Override
                public int getSessionId() {
                    return SabrMuxedMediaPeriod.this.manifest.getSessionId();
                }

                @Override
                public int getRequestSessionId() {
                    return requestSessionId;
                }

                @Override
                public boolean renewSession(int reqSessionId) {
                    return SabrMuxedMediaPeriod.this.manifest.requestSessionRenewal(reqSessionId);
                }
            });
        }

        slots[SLOT_VIDEO] = new TrackSlot(SLOT_VIDEO, C.TRACK_TYPE_VIDEO, allocator, slabPool);
        slots[SLOT_AUDIO] = new TrackSlot(SLOT_AUDIO, C.TRACK_TYPE_AUDIO, allocator, slabPool);

        auxSampleStreams = newChunkSampleStreamArray(0);
        auxCompositeLoader =
                compositeSequenceableLoaderFactory.createCompositeSequenceableLoader(auxSampleStreams);
        sActivePeriod = new java.lang.ref.WeakReference<>(this);
        eventDispatcher.mediaPeriodCreated();
    }

    /**
     * Builds a read-only post-skip SABR POST request for the currently playing VOD video at
     * {@code targetPosMs} without mutating the active stream's buffered ranges. Returns null when
     * no matching single-socket muxed VOD period is active.
     */
    @Nullable
    public static SabrPreStageHelper.PreStageRequest buildActivePostSkipRequest(
            @Nullable String videoId, long targetPosMs) {
        if (videoId == null || videoId.isEmpty() || targetPosMs < 0L) {
            return null;
        }
        java.lang.ref.WeakReference<SabrMuxedMediaPeriod> ref = sActivePeriod;
        SabrMuxedMediaPeriod period = ref != null ? ref.get() : null;
        if (period == null || period.released) {
            return null;
        }
        SabrManifest m = period.manifest;
        if (m == null || m.isLive() || !videoId.equals(m.getVideoId())) {
            return null;
        }
        TrackSlot vSlot = period.slots[SLOT_VIDEO];
        TrackSlot aSlot = period.slots[SLOT_AUDIO];
        if (!vSlot.enabled || !aSlot.enabled || vSlot.selector == null || aSlot.selector == null) {
            return null;
        }
        int vItag = vSlot.getItag();
        int aItag = aSlot.getItag();
        String cacheKey = buildSabrCacheKey(videoId, vItag, aItag, targetPosMs);
        if (cacheKey == null) {
            return null;
        }
        try {
            byte[] body = m.createMuxedVideoPlaybackAbrRequestBytes(
                    vSlot.selector,
                    aSlot.selector,
                    false,
                    false,
                    targetPosMs * 1_000L,
                    0L,
                    0L,
                    false,
                    false);
            String url = m.getRequestUrl(SabrManifest.TRACK_TYPE_MUXED);
            return new SabrPreStageHelper.PreStageRequest(url, body, cacheKey);
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override
    public int getId() {
        return id;
    }

    @Override
    public void updateManifest(SabrManifest manifest, int periodIndex) {
        this.manifest = manifest;
        this.periodIndex = periodIndex;
        this.periodDurationUs = manifest.getPeriodDurationUs(periodIndex);
        for (ChunkSampleStream<SabrChunkSource> aux : auxSampleStreams) {
            aux.getChunkSource().updateManifest(manifest, periodIndex);
        }
        if (callback != null && !released) {
            callback.onContinueLoadingRequested(this);
        }
    }

    @Override
    public void release() {
        released = true;
        java.lang.ref.WeakReference<SabrMuxedMediaPeriod> ref = sActivePeriod;
        if (ref != null && ref.get() == this) {
            sActivePeriod = null;
        }
        for (TrackSlot slot : slots) {
            slot.sampleQueue.discardToEnd();
        }
        loader.release(/* callback= */ this);
        for (ChunkSampleStream<SabrChunkSource> aux : auxSampleStreams) {
            aux.release(this);
        }
        callback = null;
        eventDispatcher.mediaPeriodReleased();
    }

    @Override
    public void onLoaderReleased() {
        for (TrackSlot slot : slots) {
            slot.sampleQueue.reset();
            slot.releaseExtractor();
            slot.fifo.clear();
        }
        slabPool.clear();
    }

    @Override
    public void prepare(Callback callback, long positionUs) {
        this.callback = callback;
        this.lastPlaybackPositionUs = positionUs;
        this.lastSeekPositionUs = positionUs;
        if (positionUs > 0) {
            this.pendingSeekForRequestUs = positionUs;
        }
        callback.onPrepared(this);
    }

    @Override
    public void maybeThrowPrepareError() throws IOException {
        manifestLoaderErrorThrower.maybeThrowError();
    }

    @Override
    public TrackGroupArray getTrackGroups() {
        return trackGroups;
    }

    @Override
    public long selectTracks(
            @Nullable TrackSelection[] selections,
            boolean[] mayRetainStreamFlags,
            @Nullable SampleStream[] streams,
            boolean[] streamResetFlags,
            long positionUs) {
        this.lastPlaybackPositionUs = positionUs;
        boolean avSelectionChanged = false;
        boolean hadAnyEnabled = hasAnyEnabledAvTrack();

        // 1. Release disabled / non-retained streams.
        for (int i = 0; i < selections.length; i++) {
            if (selections[i] == null || !mayRetainStreamFlags[i]) {
                if (streams[i] instanceof MuxedSampleStream) {
                    int slotIdx = ((MuxedSampleStream) streams[i]).slotIndex;
                    slots[slotIdx].enabled = false;
                    slots[slotIdx].selection = null;
                    avSelectionChanged = true;
                } else if (streams[i] instanceof ChunkSampleStream) {
                    @SuppressWarnings("unchecked")
                    ChunkSampleStream<SabrChunkSource> aux =
                            (ChunkSampleStream<SabrChunkSource>) streams[i];
                    aux.release(this);
                }
                streams[i] = null;
            }
        }

        // 2. Select new or retained streams.
        ArrayList<ChunkSampleStream<SabrChunkSource>> auxList = new ArrayList<>();
        for (int i = 0; i < selections.length; i++) {
            TrackSelection selection = selections[i];
            if (selection == null) {
                continue;
            }
            int groupIndex = trackGroups.indexOf(selection.getTrackGroup());
            int trackType = trackGroupTypes[groupIndex];

            if (trackType == C.TRACK_TYPE_VIDEO || trackType == C.TRACK_TYPE_AUDIO) {
                int slotIdx = trackType == C.TRACK_TYPE_VIDEO ? SLOT_VIDEO : SLOT_AUDIO;
                TrackSlot slot = slots[slotIdx];
                Format newFormat = selection.getSelectedFormat();
                Representation newRep = findRepresentation(groupIndex, newFormat);

                boolean formatChanged = slot.selectedFormat == null
                        || !Util.areEqual(slot.selectedFormat.id, newFormat.id);

                slot.selection = selection;
                slot.groupIndex = groupIndex;
                slot.enabled = true;

                if (streams[i] == null || formatChanged) {
                    streams[i] = new MuxedSampleStream(slotIdx);
                    streamResetFlags[i] = true;
                    slot.pendingFormat = newFormat;
                    slot.pendingRepresentation = newRep;
                    slot.needsFormatReconfigure = true;
                    avSelectionChanged = true;
                }
            } else {
                // External text/caption tracks load lazily via lightweight single-sample stream.
                if (streams[i] == null) {
                    streamResetFlags[i] = true;
                    SabrChunkSource chunkSource = chunkSourceFactory.createSabrChunkSource(
                            manifestLoaderErrorThrower,
                            manifest,
                            periodIndex,
                            trackGroupAdaptationSetIndices[groupIndex],
                            selection,
                            trackType,
                            elapsedRealtimeOffsetMs,
                            false,
                            Collections.emptyList(),
                            null,
                            transferListener);
                    ChunkSampleStream<SabrChunkSource> aux = new ChunkSampleStream<>(
                            trackType,
                            null,
                            null,
                            chunkSource,
                            this,
                            allocator,
                            positionUs,
                            loadErrorHandlingPolicy,
                            eventDispatcher);
                    streams[i] = aux;
                } else if (streams[i] instanceof ChunkSampleStream) {
                    @SuppressWarnings("unchecked")
                    ChunkSampleStream<SabrChunkSource> aux =
                            (ChunkSampleStream<SabrChunkSource>) streams[i];
                    aux.getChunkSource().updateTrackSelection(selection);
                }
                if (streams[i] instanceof ChunkSampleStream) {
                    @SuppressWarnings("unchecked")
                    ChunkSampleStream<SabrChunkSource> aux =
                            (ChunkSampleStream<SabrChunkSource>) streams[i];
                    auxList.add(aux);
                }
            }
        }

        auxSampleStreams = newChunkSampleStreamArray(auxList.size());
        auxList.toArray(auxSampleStreams);
        auxCompositeLoader =
                compositeSequenceableLoaderFactory.createCompositeSequenceableLoader(auxSampleStreams);

        if (avSelectionChanged) {
            lastSeekPositionUs = positionUs;
            loadingFinished = false;
            if (!hasAnyEnabledAvTrack()) {
                if (loader.isLoading()) {
                    for (TrackSlot slot : slots) {
                        slot.sampleQueue.discardToEnd();
                    }
                    loader.cancelLoading();
                } else {
                    for (TrackSlot slot : slots) {
                        slot.sampleQueue.reset();
                    }
                }
            } else if (loader.isLoading()) {
                pendingResetPositionUs = positionUs;
                pendingSeekForRequestUs = positionUs;
                pendingHardReset = true;
                loader.cancelLoading();
            } else {
                applyFormatChangesAndReset(positionUs, hadAnyEnabled);
            }
        }

        return positionUs;
    }

    private void applyFormatChangesAndReset(long positionUs, boolean hadAnyEnabled) {
        boolean anyFormatChanged = false;
        for (TrackSlot slot : slots) {
            if (!slot.enabled) {
                slot.sampleQueue.reset();
                slot.fifo.clear();
                slot.ended = false;
                continue;
            }
            if (slot.needsFormatReconfigure && slot.pendingFormat != null) {
                anyFormatChanged = true;
                if (slot.selector != null) {
                    sabrStream.clearSelectedFormatForSelector(slot.selector);
                }
                slot.selectedFormat = slot.pendingFormat;
                slot.representation = slot.pendingRepresentation;
                slot.needsFormatReconfigure = false;
                slot.selector = new FormatSelector(
                        slot.slotIndex == SLOT_VIDEO ? "selected_video" : "selected_audio",
                        false,
                        slot.selectedFormat);
                slot.initDone = false;
                slot.hasReceivedMedia = false;
                slot.ended = false;
                slot.noMediaNearEndCount = 0;
                slot.lastSequenceNumber = -1;
                slot.sampleQueue.reset();
                if (slot.representation != null && slot.representation.presentationTimeOffsetUs != 0) {
                    slot.sampleQueue.setSampleOffsetUs(-slot.representation.presentationTimeOffsetUs);
                } else {
                    slot.sampleQueue.setSampleOffsetUs(0);
                }
                slot.fifo.clear();
                slot.dedupReset();
                slot.createExtractor();
            }
        }

        // Bind primary + secondary FormatSelectors on the single SabrStream.
        FormatSelector vSel = slots[SLOT_VIDEO].enabled ? slots[SLOT_VIDEO].selector : null;
        FormatSelector aSel = slots[SLOT_AUDIO].enabled ? slots[SLOT_AUDIO].selector : null;
        if (vSel != null) {
            sabrStream.setFormatSelector(vSel);
            sabrStream.setSecondaryFormatSelector(aSel);
        } else if (aSel != null) {
            sabrStream.setFormatSelector(aSel);
            sabrStream.setSecondaryFormatSelector(null);
        }

        if (hadAnyEnabled && anyFormatChanged) {
            resetTracksForSeek(positionUs);
        } else if (positionUs > 0) {
            pendingSeekForRequestUs = positionUs;
        }
        pendingHardReset = false;
        pendingResetPositionUs = C.TIME_UNSET;
    }

    private void resetTracksForSeek(long positionUs) {
        sabrStream.onNewResponse();
        for (TrackSlot slot : slots) {
            if (!slot.enabled) {
                continue;
            }
            slot.sampleQueue.reset();
            slot.fifo.clear();
            slot.dedupReset();
            slot.ended = false;
            slot.noMediaNearEndCount = 0;
            slot.lastSequenceNumber = -1;
            int itag = slot.getItag();
            if (itag >= 0) {
                sabrStream.resetForSeek(itag);
            }
            if (slot.extractor != null && slot.initDone) {
                slot.extractor.seek(0, positionUs);
            }
        }
        pendingSeekForRequestUs = positionUs;
        loadingFinished = false;
        nextLoadNotBeforeMs = C.TIME_UNSET;
    }

    @Override
    public void discardBuffer(long positionUs, boolean toKeyframe) {
        if (!isPendingReset()) {
            for (TrackSlot slot : slots) {
                if (slot.enabled) {
                    slot.sampleQueue.discardTo(positionUs, toKeyframe, true);
                }
            }
        }
        for (ChunkSampleStream<SabrChunkSource> aux : auxSampleStreams) {
            aux.discardBuffer(positionUs, toKeyframe);
        }
    }

    @Override
    public long readDiscontinuity() {
        if (!notifiedReadingStarted) {
            eventDispatcher.readingStarted();
            notifiedReadingStarted = true;
        }
        return C.TIME_UNSET;
    }

    @Override
    public long seekToUs(long positionUs) {
        positionUs = clampSeekPositionUs(positionUs);
        lastSeekPositionUs = positionUs;
        lastPlaybackPositionUs = positionUs;
        for (ChunkSampleStream<SabrChunkSource> aux : auxSampleStreams) {
            aux.seekToUs(positionUs);
        }

        if (isPendingReset()) {
            pendingResetPositionUs = positionUs;
            pendingSeekForRequestUs = positionUs;
            return positionUs;
        }

        // Fast zero-network in-buffer seek when target is already queued in all enabled AV queues.
        if (trySeekInsideBufferUs(positionUs)) {
            return positionUs;
        }

        pendingResetPositionUs = positionUs;
        pendingSeekForRequestUs = positionUs;
        pendingHardReset = true;
        loadingFinished = false;
        if (loader.isLoading()) {
            loader.cancelLoading();
        } else {
            loader.clearFatalError();
            applyPendingHardReset();
        }
        return positionUs;
    }

    private boolean trySeekInsideBufferUs(long positionUs) {
        if (!hasAnyEnabledAvTrack()) {
            return false;
        }
        for (TrackSlot slot : slots) {
            if (!slot.enabled) {
                continue;
            }
            SampleQueue queue = slot.sampleQueue;
            queue.rewind();
            boolean seekInside = queue.advanceTo(positionUs, true, false) != SampleQueue.ADVANCE_FAILED;
            if (!seekInside) {
                return false;
            }
        }
        return true;
    }

    private void applyPendingHardReset() {
        long targetUs = pendingResetPositionUs != C.TIME_UNSET
                ? pendingResetPositionUs : lastSeekPositionUs;
        applyFormatChangesAndReset(targetUs, true);
        resetTracksForSeek(targetUs);
        pendingHardReset = false;
        pendingResetPositionUs = C.TIME_UNSET;
    }

    @Override
    public long getAdjustedSeekPositionUs(long positionUs, SeekParameters seekParameters) {
        return clampSeekPositionUs(positionUs);
    }

    private long clampSeekPositionUs(long positionUs) {
        if (periodDurationUs != C.TIME_UNSET && positionUs >= periodDurationUs) {
            return Math.max(0L, periodDurationUs - END_OF_STREAM_SEEK_TOLERANCE_US);
        }
        return Math.max(0L, positionUs);
    }

    @Override
    public long getBufferedPositionUs() {
        if (loadingFinished) {
            return C.TIME_END_OF_SOURCE;
        }
        if (isPendingReset()) {
            return pendingResetPositionUs;
        }
        long minBufferedUs = Long.MAX_VALUE;
        for (TrackSlot slot : slots) {
            if (slot.enabled && !slot.ended) {
                long largest = slot.sampleQueue.getLargestQueuedTimestampUs();
                minBufferedUs = Math.min(minBufferedUs, largest);
            }
        }
        if (minBufferedUs == Long.MAX_VALUE || minBufferedUs == Long.MIN_VALUE) {
            return lastSeekPositionUs;
        }
        return minBufferedUs;
    }

    @Override
    public long getNextLoadPositionUs() {
        long avNext = (!hasAnyEnabledAvTrack() || loadingFinished)
                ? C.TIME_END_OF_SOURCE : getBufferedPositionUs();
        long auxNext = auxCompositeLoader.getNextLoadPositionUs();
        if (avNext == C.TIME_END_OF_SOURCE) {
            return auxNext;
        }
        if (auxNext == C.TIME_END_OF_SOURCE) {
            return avNext;
        }
        return Math.min(avNext, auxNext);
    }

    @Override
    public boolean continueLoading(long playbackPositionUs) {
        this.lastPlaybackPositionUs = playbackPositionUs;
        boolean auxProgressed = auxCompositeLoader.continueLoading(playbackPositionUs);
        if (loadingFinished || loader.hasFatalError() || !hasAnyEnabledAvTrack()) {
            return auxProgressed;
        }
        if (loader.isLoading()) {
            return true;
        }
        if (pendingHardReset) {
            applyPendingHardReset();
        }
        startNextLoad(playbackPositionUs);
        return true;
    }

    @Override
    public void reevaluateBuffer(long positionUs) {
        this.lastPlaybackPositionUs = positionUs;
        auxCompositeLoader.reevaluateBuffer(positionUs);
    }

    private void startNextLoad(long playbackPositionUs) {
        if (released || loadingFinished) {
            return;
        }

        // Check for ABR track quality changes before issuing the next multiplexed POST.
        boolean abrChanged = false;
        for (TrackSlot slot : slots) {
            if (!slot.enabled || slot.selection == null || slot.selection.length() < 2) {
                continue;
            }
            long bufferedUs = Math.max(0L, slot.sampleQueue.getLargestQueuedTimestampUs() - playbackPositionUs);
            slot.selection.updateSelectedTrack(playbackPositionUs, bufferedUs, C.TIME_UNSET,
                    Collections.emptyList(), new com.google.android.exoplayer2.source.chunk.MediaChunkIterator[slot.selection.length()]);
            Format latest = slot.selection.getSelectedFormat();
            if (slot.selectedFormat != null && !Util.areEqual(slot.selectedFormat.id, latest.id)) {
                slot.pendingFormat = latest;
                slot.pendingRepresentation = findRepresentation(slot.groupIndex, latest);
                slot.needsFormatReconfigure = true;
                abrChanged = true;
            }
        }
        if (abrChanged) {
            long resumePosUs = getBufferedPositionUs();
            if (resumePosUs == C.TIME_END_OF_SOURCE || resumePosUs < playbackPositionUs) {
                resumePosUs = playbackPositionUs;
            }
            applyFormatChangesAndReset(resumePosUs, true);
        }

        TrackSlot vSlot = slots[SLOT_VIDEO];
        TrackSlot aSlot = slots[SLOT_AUDIO];

        long vAheadUs = vSlot.enabled
                ? Math.max(0L, vSlot.sampleQueue.getLargestQueuedTimestampUs() - playbackPositionUs) : 0L;
        long aAheadUs = aSlot.enabled
                ? Math.max(0L, aSlot.sampleQueue.getLargestQueuedTimestampUs() - playbackPositionUs) : 0L;

        long seekUs = pendingSeekForRequestUs;
        long reqTimeMs = seekUs != C.TIME_UNSET ? Math.max(0L, seekUs / 1_000L)
                : Math.max(0L, Math.min(
                        vSlot.enabled && vSlot.initDone ? sabrStream.getSegmentStartTimeMs(vSlot.getItag()) : 0L,
                        aSlot.enabled && aSlot.initDone ? sabrStream.getSegmentStartTimeMs(aSlot.getItag()) : 0L));

        requestSessionId = manifest.getSessionId();
        boolean isInitial = (!vSlot.enabled || !vSlot.initDone) && (!aSlot.enabled || !aSlot.initDone);
        byte[] body = manifest.createMuxedVideoPlaybackAbrRequestBytes(
                vSlot.enabled ? vSlot.selector : null,
                aSlot.enabled ? aSlot.selector : null,
                vSlot.initDone,
                aSlot.initDone,
                seekUs,
                vAheadUs,
                aAheadUs,
                vSlot.ended,
                aSlot.ended);

        int flags = DataSpec.FLAG_MEDIA_AT_LINE_SPEED;
        if (isInitial) {
            flags |= DataSpec.FLAG_INITIALIZATION;
        } else if (seekUs != C.TIME_UNSET) {
            flags |= DataSpec.FLAG_AFTER_SEEK;
        }

        String cacheKey = (isInitial || seekUs != C.TIME_UNSET)
                ? buildSabrCacheKey(manifest.getVideoId(), vSlot.getItag(), aSlot.getItag(), reqTimeMs)
                : null;

        DataSpec dataSpec = new DataSpec(
                Uri.parse(manifest.getRequestUrl(SabrManifest.TRACK_TYPE_MUXED)),
                DataSpec.HTTP_METHOD_POST,
                body,
                0,
                0,
                C.LENGTH_UNSET,
                cacheKey,
                flags,
                SABR_HEADERS);

        long waitUntilMs = nextLoadNotBeforeMs;
        nextLoadNotBeforeMs = C.TIME_UNSET;
        pendingResetPositionUs = C.TIME_UNSET;
        int epoch = ++loadEpoch;

        SabrMuxedLoadable loadable = new SabrMuxedLoadable(
                dataSpec, seekUs, waitUntilMs, epoch, manifest.isSessionRefreshPending());

        long elapsedRealtimeMs = loader.startLoading(
                loadable,
                this,
                loadErrorHandlingPolicy.getMinimumLoadableRetryCount(C.DATA_TYPE_MEDIA));
        eventDispatcher.loadStarted(
                dataSpec,
                C.DATA_TYPE_MEDIA,
                C.TRACK_TYPE_UNKNOWN,
                vSlot.enabled ? vSlot.selectedFormat : aSlot.selectedFormat,
                C.SELECTION_REASON_UNKNOWN,
                null,
                seekUs != C.TIME_UNSET ? seekUs : lastPlaybackPositionUs,
                periodDurationUs,
                elapsedRealtimeMs);
    }

    @Override
    public void onLoadCompleted(
            SabrMuxedLoadable loadable, long elapsedRealtimeMs, long loadDurationMs) {
        eventDispatcher.loadCompleted(
                loadable.dataSpec,
                statsDataSource.getLastOpenedUri(),
                statsDataSource.getLastResponseHeaders(),
                C.DATA_TYPE_MEDIA,
                C.TRACK_TYPE_UNKNOWN,
                slots[SLOT_VIDEO].enabled ? slots[SLOT_VIDEO].selectedFormat : slots[SLOT_AUDIO].selectedFormat,
                C.SELECTION_REASON_UNKNOWN,
                null,
                loadable.seekTimeUs != C.TIME_UNSET ? loadable.seekTimeUs : lastPlaybackPositionUs,
                periodDurationUs,
                elapsedRealtimeMs,
                loadDurationMs,
                statsDataSource.getBytesRead());

        if (loadable.sessionWaitOnly) {
            if (!released && callback != null) {
                callback.onContinueLoadingRequested(this);
            }
            return;
        }

        if (loadable.receivedMedia[SLOT_VIDEO] || loadable.receivedMedia[SLOT_AUDIO]) {
            pendingSeekForRequestUs = C.TIME_UNSET;
        }

        IOException responseError = sabrStream.pollResponseError();
        if (responseError != null
                && isEndpointConnectionFailure(statsDataSource.getBytesRead(), responseError)
                && manifest.maybeUseNextCdn(loadable.dataSpec.uri.toString())) {
            Log.w(TAG, "Muxed response broke mid-stream; switched CDN for next request");
        }

        // Honor server backoff if no media came back.
        if (!loadable.receivedMedia[SLOT_VIDEO] && !loadable.receivedMedia[SLOT_AUDIO]) {
            int backoffMs = sabrStream.getBackoffTimeMs();
            if (backoffMs > 0) {
                nextLoadNotBeforeMs = SystemClock.elapsedRealtime() + Math.min(backoffMs, MAX_BACKOFF_MS);
            }
        }

        updateTrackEndStates(loadable, responseError);

        if (!released && callback != null) {
            callback.onContinueLoadingRequested(this);
        }
    }

    private void updateTrackEndStates(SabrMuxedLoadable loadable, @Nullable IOException responseError) {
        if (periodDurationUs == C.TIME_UNSET) {
            return;
        }
        String streamUrl = sabrStream.getUrl();
        boolean sameHostClean = responseError == null && streamUrl != null
                && loadable.dataSpec.uri.toString().startsWith(streamUrl);

        boolean allEnabledEnded = true;
        for (TrackSlot slot : slots) {
            if (!slot.enabled) {
                continue;
            }
            if (slot.ended) {
                continue;
            }
            int itag = slot.getItag();
            long offsetUs = slot.representation != null ? slot.representation.presentationTimeOffsetUs : 0L;

            if (responseError == null && itag >= 0 && sabrStream.hasSegmentStartTime(itag)) {
                long endSegNum = sabrStream.getEndSegmentNumber(itag);
                MediaHeader header = sabrStream.getInitializedFormat(itag);
                long lastSeq = header != null && header.hasSequenceNumber() ? header.getSequenceNumber() : -1;
                long endUs = sabrStream.getSegmentStartTimeMs(itag) * 1_000L - offsetUs;

                if ((endSegNum > 0 && lastSeq >= endSegNum)
                        || (endUs + NEAR_END_TOLERANCE_US) >= periodDurationUs) {
                    slot.ended = true;
                    slot.noMediaNearEndCount = 0;
                    continue;
                }

                if (sameHostClean && !loadable.receivedMedia[slot.slotIndex]
                        && (periodDurationUs - endUs) <= NO_MEDIA_NEAR_END_WINDOW_US) {
                    if (++slot.noMediaNearEndCount >= END_ANSWERS) {
                        slot.ended = true;
                        continue;
                    }
                } else {
                    slot.noMediaNearEndCount = 0;
                }
            }
            allEnabledEnded = false;
        }

        if (allEnabledEnded && hasAnyEnabledAvTrack()) {
            loadingFinished = true;
        }
    }

    @Override
    public void onLoadCanceled(
            SabrMuxedLoadable loadable, long elapsedRealtimeMs, long loadDurationMs, boolean released) {
        eventDispatcher.loadCanceled(
                loadable.dataSpec,
                statsDataSource.getLastOpenedUri(),
                statsDataSource.getLastResponseHeaders(),
                C.DATA_TYPE_MEDIA,
                C.TRACK_TYPE_UNKNOWN,
                null,
                C.SELECTION_REASON_UNKNOWN,
                null,
                loadable.seekTimeUs != C.TIME_UNSET ? loadable.seekTimeUs : lastPlaybackPositionUs,
                periodDurationUs,
                elapsedRealtimeMs,
                loadDurationMs,
                statsDataSource.getBytesRead());

        if (!released && !this.released) {
            if (pendingHardReset) {
                applyPendingHardReset();
            }
            if (hasAnyEnabledAvTrack() && callback != null) {
                callback.onContinueLoadingRequested(this);
            }
        }
    }

    @Override
    public LoadErrorAction onLoadError(
            SabrMuxedLoadable loadable,
            long elapsedRealtimeMs,
            long loadDurationMs,
            IOException error,
            int errorCount) {
        Throwable cause = error.getCause();
        if (cause instanceof SabrStreamError && loadable.dataSpec.uri != null) {
            ((SabrStreamError) cause).setHost(loadable.dataSpec.uri.getHost());
        }

        boolean handled = false;
        if (cause instanceof SabrReloadPlayerError
                && manifest.requestSessionRefresh(requestSessionId, ((SabrReloadPlayerError) cause).reloadPlaybackToken)) {
            Log.w(TAG, "Muxed SABR reload requested: swapping session seamlessly");
            handled = true;
        } else if (cause instanceof SabrProtocolError
                && MALFORMED_CONFIG.equals(((SabrProtocolError) cause).type)
                && manifest.requestSessionRefresh(requestSessionId, null)) {
            Log.w(TAG, "Muxed SABR malformed_config: refreshing session seamlessly");
            handled = true;
        } else if (!(cause instanceof SabrReloadPlayerError
                || cause instanceof SabrBackoffError
                || cause instanceof PoTokenError
                || cause instanceof SabrProtocolError)
                && isEndpointConnectionFailure(statsDataSource.getBytesRead(), error)
                && ValidatedNetwork.isAvailable()
                && manifest.maybeUseNextCdn(loadable.dataSpec.uri.toString())) {
            Log.w(TAG, "Muxed SABR connection error: switching CDN host");
            handled = true;
        }

        LoadErrorAction action;
        if (handled) {
            action = Loader.DONT_RETRY;
        } else if (cause instanceof SabrReloadPlayerError
                || cause instanceof SabrBackoffError
                || cause instanceof PoTokenError
                || cause instanceof SabrProtocolError) {
            action = Loader.DONT_RETRY_FATAL;
        } else {
            long retryDelayMs = loadErrorHandlingPolicy.getRetryDelayMsFor(
                    C.DATA_TYPE_MEDIA, loadDurationMs, error, errorCount);
            action = retryDelayMs == C.TIME_UNSET
                    ? Loader.DONT_RETRY_FATAL
                    : Loader.createRetryAction(/* resetErrorCount= */ false, retryDelayMs);
        }

        eventDispatcher.loadError(
                loadable.dataSpec,
                statsDataSource.getLastOpenedUri(),
                statsDataSource.getLastResponseHeaders(),
                C.DATA_TYPE_MEDIA,
                C.TRACK_TYPE_UNKNOWN,
                null,
                C.SELECTION_REASON_UNKNOWN,
                null,
                loadable.seekTimeUs != C.TIME_UNSET ? loadable.seekTimeUs : lastPlaybackPositionUs,
                periodDurationUs,
                elapsedRealtimeMs,
                loadDurationMs,
                statsDataSource.getBytesRead(),
                error,
                /* wasCanceled= */ !action.isRetry());

        if (handled && !released && callback != null) {
            callback.onContinueLoadingRequested(this);
        }
        return action;
    }

    @Override
    public void onContinueLoadingRequested(ChunkSampleStream<SabrChunkSource> source) {
        if (!released && callback != null) {
            callback.onContinueLoadingRequested(this);
        }
    }

    @Override
    public void onSampleStreamReleased(ChunkSampleStream<SabrChunkSource> stream) {
        // Nothing to release for external subtitle streams.
    }

    @Nullable
    private String moveToNextHost(String unansweredUrl) {
        if (!ValidatedNetwork.isAvailable() || !manifest.maybeUseNextCdn(unansweredUrl)) {
            return null;
        }
        String url = manifest.getRequestUrl(SabrManifest.TRACK_TYPE_MUXED);
        String host = GoogleVideoHosts.getHost(url);
        return host != null && !host.equalsIgnoreCase(GoogleVideoHosts.getHost(unansweredUrl)) ? url : null;
    }

    private boolean isPendingReset() {
        return pendingResetPositionUs != C.TIME_UNSET || pendingHardReset;
    }

    private boolean hasAnyEnabledAvTrack() {
        return slots[SLOT_VIDEO].enabled || slots[SLOT_AUDIO].enabled;
    }

    @Nullable
    private Representation findRepresentation(int groupIndex, Format format) {
        Period period = manifest.getPeriod(periodIndex);
        if (groupIndex < 0 || groupIndex >= period.adaptationSets.size()) {
            return null;
        }
        List<Representation> reps = period.adaptationSets.get(groupIndex).representations;
        for (int i = 0; i < reps.size(); i++) {
            Representation r = reps.get(i);
            if (Util.areEqual(r.format.id, format.id)) {
                return r;
            }
        }
        return reps.isEmpty() ? null : reps.get(0);
    }

    private static boolean isEndpointConnectionFailure(long bytesLoaded, Exception error) {
        if (!(error instanceof IOException) || error instanceof InvalidResponseCodeException) {
            return false;
        }
        return bytesLoaded == 0 || hasCause(error, SocketTimeoutException.class);
    }

    private static boolean hasCause(Throwable error, Class<? extends Throwable> type) {
        for (Throwable c = error; c != null; c = c.getCause()) {
            if (type.isInstance(c)) {
                return true;
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private static ChunkSampleStream<SabrChunkSource>[] newChunkSampleStreamArray(int length) {
        return new ChunkSampleStream[length];
    }

    // ---- SampleStream implementation ----

    private final class MuxedSampleStream implements SampleStream {
        final int slotIndex;

        MuxedSampleStream(int slotIndex) {
            this.slotIndex = slotIndex;
        }

        @Override
        public boolean isReady() {
            if (isPendingReset()) {
                return false;
            }
            TrackSlot slot = slots[slotIndex];
            return loadingFinished || slot.ended || slot.sampleQueue.hasNextSample();
        }

        @Override
        public void maybeThrowError() throws IOException {
            loader.maybeThrowError(
                    loadErrorHandlingPolicy.getMinimumLoadableRetryCount(C.DATA_TYPE_MEDIA));
        }

        @Override
        public int readData(
                FormatHolder formatHolder, DecoderInputBuffer buffer, boolean formatRequired) {
            if (isPendingReset()) {
                return C.RESULT_NOTHING_READ;
            }
            TrackSlot slot = slots[slotIndex];
            return slot.sampleQueue.read(
                    formatHolder,
                    buffer,
                    formatRequired,
                    loadingFinished || slot.ended,
                    lastSeekPositionUs);
        }

        @Override
        public int skipData(long positionUs) {
            if (isPendingReset()) {
                return 0;
            }
            TrackSlot slot = slots[slotIndex];
            SampleQueue queue = slot.sampleQueue;
            if ((loadingFinished || slot.ended) && positionUs > queue.getLargestQueuedTimestampUs()) {
                return queue.advanceToEnd();
            }
            int skipped = queue.advanceTo(positionUs, true, true);
            return skipped == SampleQueue.ADVANCE_FAILED ? 0 : skipped;
        }
    }

    // ---- Single-thread cooperative UMP demuxer Loadable ----

    /* package */ final class SabrMuxedLoadable implements Loadable {
        final DataSpec dataSpec;
        final long seekTimeUs;
        final long waitUntilMs;
        final int epoch;
        final boolean sessionWaitOnly;
        final boolean[] receivedMedia = new boolean[SLOT_COUNT];

        private volatile boolean loadCanceled;
        private boolean socketEof;
        @Nullable private ExtractorInput rawInput;
        @Nullable private MediaSegmentDataSabrPart directPart;
        private int directSlot = -1;
        private int directRemaining;

        SabrMuxedLoadable(
                DataSpec dataSpec,
                long seekTimeUs,
                long waitUntilMs,
                int epoch,
                boolean sessionWaitOnly) {
            this.dataSpec = dataSpec;
            this.seekTimeUs = seekTimeUs;
            this.waitUntilMs = waitUntilMs;
            this.epoch = epoch;
            this.sessionWaitOnly = sessionWaitOnly;
        }

        @Override
        public void cancelLoad() {
            loadCanceled = true;
        }

        @Override
        public void load() throws IOException, InterruptedException {
            if (sessionWaitOnly) {
                while (!loadCanceled && manifest.isSessionRefreshPending()) {
                    Thread.sleep(SESSION_WAIT_POLL_MS);
                }
                return;
            }

            if (waitUntilMs != C.TIME_UNSET) {
                long remainingMs = waitUntilMs - SystemClock.elapsedRealtime();
                if (remainingMs > 0) {
                    Thread.sleep(remainingMs);
                }
            }
            if (loadCanceled) {
                return;
            }

            sabrStream.setInitRequest(false);
            sabrStream.pollResponseError();
            sabrStream.onResponseStart();

            try {
                statsDataSource.open(dataSpec);
                rawInput = new DefaultExtractorInput(statsDataSource, 0, C.LENGTH_UNSET);
                PositionHolder posHolder = new PositionHolder();
                MuxedTrackExtractorInput vInput = new MuxedTrackExtractorInput(SLOT_VIDEO, this);
                MuxedTrackExtractorInput aInput = new MuxedTrackExtractorInput(SLOT_AUDIO, this);
                MuxedTrackExtractorInput[] inputs = new MuxedTrackExtractorInput[]{vInput, aInput};

                for (TrackSlot slot : slots) {
                    slot.activeEpoch = epoch;
                }

                int activeSlot = slots[SLOT_VIDEO].enabled ? SLOT_VIDEO : SLOT_AUDIO;
                while (!loadCanceled) {
                    int otherSlot = 1 - activeSlot;
                    TrackSlot slot = slots[activeSlot];
                    if (slot.enabled && slot.extractor != null
                            && (!socketEof || slot.fifo.availableBytes() > 0 || (directSlot == activeSlot && directRemaining > 0))) {
                        int res = slot.extractor.read(inputs[activeSlot], posHolder);
                        if (res == Extractor.RESULT_END_OF_INPUT) {
                            if (socketEof && slots[otherSlot].fifo.availableBytes() == 0) {
                                break;
                            }
                            if (slots[otherSlot].enabled && slots[otherSlot].fifo.availableBytes() > 0) {
                                activeSlot = otherSlot;
                                continue;
                            }
                            if (socketEof) {
                                break;
                            }
                        } else {
                            // Yield cooperatively to drain the other track once it has queued >= 64 KB
                            // and the active direct part is cleanly finished, bounding FIFO RAM.
                            if (directRemaining == 0
                                    && slots[otherSlot].enabled
                                    && slots[otherSlot].fifo.availableBytes() >= FIFO_YIELD_THRESHOLD_BYTES) {
                                activeSlot = otherSlot;
                            } else if (activeSlot == SLOT_AUDIO
                                    && slots[SLOT_VIDEO].enabled
                                    && slots[SLOT_AUDIO].fifo.availableBytes() == 0
                                    && directRemaining == 0
                                    && !socketEof) {
                                // Audio FIFO drained cleanly; return primary direct path to video.
                                activeSlot = SLOT_VIDEO;
                            }
                        }
                    } else if (slots[otherSlot].enabled && slots[otherSlot].fifo.availableBytes() > 0) {
                        activeSlot = otherSlot;
                    } else if (socketEof) {
                        break;
                    } else {
                        // Pump next UMP part directly if active slot was disabled.
                        if (!pumpNextPartForSlot(activeSlot)) {
                            break;
                        }
                    }
                }
            } catch (SabrReloadPlayerError | SabrBackoffError | PoTokenError
                    | SabrProtocolError | BrokenResponseError e) {
                throw new IOException(e.getMessage(), e);
            } catch (IOException | IllegalStateException e) {
                IOException connErr = SabrStream.getConnectionError(e);
                if (connErr != null && (receivedMedia[SLOT_VIDEO] || receivedMedia[SLOT_AUDIO])) {
                    Log.w(TAG, "Muxed SABR response ended mid-stream: " + e.getMessage());
                    sabrStream.setResponseError(connErr);
                } else if (e instanceof IOException) {
                    throw (IOException) e;
                } else {
                    throw new IOException(e.getMessage(), e);
                }
            } finally {
                // Ensure any unconsumed partial FIFO bytes from a broken mid-segment response
                // don't poison the next clean response.
                if (loadCanceled) {
                    for (TrackSlot slot : slots) {
                        slot.fifo.clear();
                    }
                }
                Util.closeQuietly(statsDataSource);
            }
        }

        boolean pumpNextPartForSlot(int targetSlot) throws IOException, InterruptedException {
            while (!loadCanceled) {
                if (slots[targetSlot].fifo.availableBytes() > 0) {
                    return true;
                }
                if (directPart != null && directSlot == targetSlot && directRemaining > 0) {
                    return true;
                }
                if (socketEof || rawInput == null) {
                    return false;
                }
                // If an unrelated direct part somehow has remaining bytes, spill it cleanly first.
                if (directPart != null && directRemaining > 0) {
                    int ds = directSlot;
                    int rem = directRemaining;
                    directRemaining = 0;
                    MediaSegmentDataSabrPart part = directPart;
                    directPart = null;
                    directSlot = -1;
                    if (ds >= 0 && slots[ds].enabled) {
                        slots[ds].fifo.writeFrom(part.data, rem);
                    } else {
                        part.data.skipFully(rem);
                    }
                    continue;
                }

                SabrPart sabrPart = sabrStream.parse(rawInput);
                if (sabrPart == null) {
                    socketEof = true;
                    PoTokenStatusSabrPart.PoTokenStatus pendingStatus =
                            sabrStream.onResponseEnd(receivedMedia[SLOT_VIDEO] || receivedMedia[SLOT_AUDIO]);
                    if (pendingStatus != null) {
                        throw new PoTokenError(pendingStatus);
                    }
                    return slots[targetSlot].fifo.availableBytes() > 0;
                }

                if (sabrPart instanceof MediaSegmentDataSabrPart) {
                    MediaSegmentDataSabrPart dataPart = (MediaSegmentDataSabrPart) sabrPart;
                    int partSlot = resolveSlot(dataPart.formatSelector);
                    if (partSlot < 0 || !slots[partSlot].enabled) {
                        dataPart.data.skipFully(dataPart.contentLength);
                        continue;
                    }
                    TrackSlot ts = slots[partSlot];
                    ts.currentSeqNum = dataPart.sequenceNumber;
                    ts.currentItag = dataPart.formatId != null ? dataPart.formatId.getItag() : ts.getItag();
                    if (!dataPart.isInitSegment) {
                        receivedMedia[partSlot] = true;
                        ts.hasReceivedMedia = true;
                        ts.lastSequenceNumber = dataPart.sequenceNumber;
                    }
                    if (partSlot == targetSlot) {
                        directPart = dataPart;
                        directSlot = partSlot;
                        directRemaining = dataPart.contentLength;
                        return true;
                    } else {
                        ts.fifo.writeFrom(dataPart.data, dataPart.contentLength);
                    }
                    continue;
                }

                if (sabrPart instanceof MediaSegmentEndSabrPart) {
                    MediaSegmentEndSabrPart endPart = (MediaSegmentEndSabrPart) sabrPart;
                    int endSlot = resolveSlot(endPart.formatSelector);
                    if (endSlot >= 0) {
                        if (endPart.isInitSegment) {
                            slots[endSlot].initDone = true;
                        } else {
                            receivedMedia[endSlot] = true;
                            slots[endSlot].hasReceivedMedia = true;
                        }
                    }
                    continue;
                }

                if (sabrPart instanceof RefreshPlayerResponseSabrPart) {
                    RefreshPlayerResponseSabrPart reload = (RefreshPlayerResponseSabrPart) sabrPart;
                    throw new SabrReloadPlayerError(reload.reloadPlaybackToken);
                }

                if (sabrPart instanceof PoTokenStatusSabrPart) {
                    PoTokenStatusSabrPart.PoTokenStatus status = ((PoTokenStatusSabrPart) sabrPart).status;
                    if (status == PoTokenStatusSabrPart.PoTokenStatus.INVALID
                            || status == PoTokenStatusSabrPart.PoTokenStatus.MISSING) {
                        throw new PoTokenError(status);
                    }
                }
            }
            return false;
        }

        private int resolveSlot(@Nullable FormatSelector selector) {
            if (selector == null) {
                return -1;
            }
            if (selector == slots[SLOT_VIDEO].selector) {
                return SLOT_VIDEO;
            }
            if (selector == slots[SLOT_AUDIO].selector) {
                return SLOT_AUDIO;
            }
            return -1;
        }
    }

    // ---- Per-track ExtractorInput backed by direct socket + bounded slab FIFO ----

    private final class MuxedTrackExtractorInput implements ExtractorInput {
        private final int slotIndex;
        private final SabrMuxedLoadable loadable;

        MuxedTrackExtractorInput(int slotIndex, SabrMuxedLoadable loadable) {
            this.slotIndex = slotIndex;
            this.loadable = loadable;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException, InterruptedException {
            if (length == 0) {
                return 0;
            }
            if (!loadable.pumpNextPartForSlot(slotIndex)) {
                return C.RESULT_END_OF_INPUT;
            }
            TrackSlot slot = slots[slotIndex];
            int fifoAvail = slot.fifo.availableBytes();
            if (fifoAvail > 0) {
                int read = slot.fifo.read(buffer, offset, Math.min(length, fifoAvail));
                slot.streamPosition += read;
                return read;
            }
            int toRead = Math.min(length, loadable.directRemaining);
            int read = loadable.directPart.data.read(buffer, offset, toRead);
            if (read > 0) {
                loadable.directRemaining -= read;
                if (loadable.directRemaining == 0) {
                    loadable.directPart = null;
                    loadable.directSlot = -1;
                }
                slot.streamPosition += read;
            }
            return read;
        }

        @Override
        public boolean readFully(byte[] target, int offset, int length, boolean allowEndOfInput)
                throws IOException, InterruptedException {
            int total = 0;
            while (total < length) {
                int read = read(target, offset + total, length - total);
                if (read == C.RESULT_END_OF_INPUT) {
                    if (total == 0 && allowEndOfInput) {
                        return false;
                    }
                    throw new EOFException();
                }
                total += read;
            }
            return true;
        }

        @Override
        public void readFully(byte[] target, int offset, int length)
                throws IOException, InterruptedException {
            readFully(target, offset, length, false);
        }

        @Override
        public int skip(int length) throws IOException, InterruptedException {
            if (length == 0) {
                return 0;
            }
            if (!loadable.pumpNextPartForSlot(slotIndex)) {
                return C.RESULT_END_OF_INPUT;
            }
            TrackSlot slot = slots[slotIndex];
            int fifoAvail = slot.fifo.availableBytes();
            if (fifoAvail > 0) {
                int skipped = slot.fifo.skip(Math.min(length, fifoAvail));
                slot.streamPosition += skipped;
                return skipped;
            }
            int toSkip = Math.min(length, loadable.directRemaining);
            int skipped = loadable.directPart.data.skip(toSkip);
            if (skipped > 0) {
                loadable.directRemaining -= skipped;
                if (loadable.directRemaining == 0) {
                    loadable.directPart = null;
                    loadable.directSlot = -1;
                }
                slot.streamPosition += skipped;
            }
            return skipped;
        }

        @Override
        public boolean skipFully(int length, boolean allowEndOfInput)
                throws IOException, InterruptedException {
            int total = 0;
            while (total < length) {
                int skipped = skip(length - total);
                if (skipped == C.RESULT_END_OF_INPUT) {
                    if (total == 0 && allowEndOfInput) {
                        return false;
                    }
                    throw new EOFException();
                }
                total += skipped;
            }
            return true;
        }

        @Override
        public void skipFully(int length) throws IOException, InterruptedException {
            skipFully(length, false);
        }

        @Override
        public long getPosition() {
            return slots[slotIndex].streamPosition;
        }

        @Override
        public long getLength() {
            return C.LENGTH_UNSET;
        }

        @Override
        public boolean peekFully(byte[] target, int offset, int length, boolean allowEndOfInput) {
            throw new UnsupportedOperationException("peekFully not supported on SABR muxed input");
        }

        @Override
        public void peekFully(byte[] target, int offset, int length) {
            throw new UnsupportedOperationException("peekFully not supported on SABR muxed input");
        }

        @Override
        public boolean advancePeekPosition(int length, boolean allowEndOfInput) {
            throw new UnsupportedOperationException("advancePeekPosition not supported on SABR muxed input");
        }

        @Override
        public void advancePeekPosition(int length) {
            throw new UnsupportedOperationException("advancePeekPosition not supported on SABR muxed input");
        }

        @Override
        public void resetPeekPosition() {
            throw new UnsupportedOperationException("resetPeekPosition not supported on SABR muxed input");
        }

        @Override
        public long getPeekPosition() {
            throw new UnsupportedOperationException("getPeekPosition not supported on SABR muxed input");
        }

        @Override
        public <E extends Throwable> void setRetryPosition(long position, E e) throws E {
            throw e;
        }
    }

    // ---- Per-track state (SampleQueue + persistent Extractor + dedup + FIFO) ----

    private static final class TrackSlot implements ExtractorOutput {
        final int slotIndex;
        final int trackType;
        final SampleQueue sampleQueue;
        final TrackByteFifo fifo;

        boolean enabled;
        int groupIndex = C.INDEX_UNSET;
        @Nullable TrackSelection selection;
        @Nullable Format selectedFormat;
        @Nullable Format pendingFormat;
        @Nullable Representation representation;
        @Nullable Representation pendingRepresentation;
        boolean needsFormatReconfigure;
        @Nullable FormatSelector selector;
        @Nullable Extractor extractor;

        boolean initDone;
        boolean hasReceivedMedia;
        boolean ended;
        int noMediaNearEndCount;
        long streamPosition;
        long lastSequenceNumber = -1;

        // Per-segment deduplication state (updated on loader thread).
        int activeEpoch;
        int currentItag = -1;
        long currentSeqNum = -1;
        private int dedupItag = -1;
        private long dedupSeq = -1;
        private final LongSparseArray<Integer> queuedEpochs = new LongSparseArray<>();
        private final TrackOutput deduplicatingOutput;

        TrackSlot(int slotIndex, int trackType, Allocator allocator, ArrayDeque<byte[]> slabPool) {
            this.slotIndex = slotIndex;
            this.trackType = trackType;
            this.sampleQueue = new SampleQueue(allocator);
            this.fifo = new TrackByteFifo(slabPool);
            this.deduplicatingOutput = new TrackOutput() {
                @Override
                public void format(Format format) {
                    Format merged = selectedFormat != null
                            ? format.copyWithManifestFormatInfo(selectedFormat) : format;
                    sampleQueue.format(merged);
                }

                @Override
                public int sampleData(ExtractorInput input, int length, boolean allowEndOfInput)
                        throws IOException, InterruptedException {
                    return sampleQueue.sampleData(input, length, allowEndOfInput);
                }

                @Override
                public void sampleData(ParsableByteArray data, int length) {
                    sampleQueue.sampleData(data, length);
                }

                @Override
                public void sampleMetadata(
                        long timeUs, int flags, int size, int offset, @Nullable CryptoData cryptoData) {
                    if (shouldQueueSample(timeUs)) {
                        sampleQueue.sampleMetadata(timeUs, flags, size, offset, cryptoData);
                    }
                }
            };
        }

        int getItag() {
            if (selector != null && selector.getSelectedFormatId() != null) {
                return selector.getSelectedFormatId().getItag();
            }
            if (selectedFormat != null && selectedFormat.id != null) {
                try {
                    return Integer.parseInt(selectedFormat.id);
                } catch (NumberFormatException ignored) {
                }
            }
            return -1;
        }

        void createExtractor() {
            releaseExtractor();
            streamPosition = 0;
            String mime = selectedFormat != null ? selectedFormat.containerMimeType : null;
            if (mime != null && (mime.startsWith(MimeTypes.VIDEO_WEBM)
                    || mime.startsWith(MimeTypes.AUDIO_WEBM)
                    || mime.startsWith(MimeTypes.APPLICATION_WEBM))) {
                extractor = new MatroskaExtractor(MatroskaExtractor.FLAG_DISABLE_SEEK_FOR_CUES);
            } else {
                extractor = new FragmentedMp4Extractor(0);
            }
            extractor.init(this);
        }

        void releaseExtractor() {
            if (extractor != null) {
                extractor.release();
                extractor = null;
            }
        }

        void dedupReset() {
            dedupItag = -1;
            dedupSeq = -1;
            queuedEpochs.clear();
        }

        private boolean shouldQueueSample(long timeUs) {
            if (currentSeqNum < 0) {
                return true;
            }
            if (dedupItag != currentItag || dedupSeq != currentSeqNum) {
                dedupItag = currentItag;
                dedupSeq = currentSeqNum;
                queuedEpochs.clear();
            }
            int size = queuedEpochs.size();
            if (size == 0 || timeUs > queuedEpochs.keyAt(size - 1)) {
                queuedEpochs.append(timeUs, activeEpoch);
                return true;
            }
            int idx = queuedEpochs.indexOfKey(timeUs);
            if (idx >= 0) {
                Integer prevEpoch = queuedEpochs.valueAt(idx);
                if (prevEpoch != null && prevEpoch != activeEpoch) {
                    return false;
                }
                queuedEpochs.setValueAt(idx, activeEpoch);
                return true;
            }
            queuedEpochs.put(timeUs, activeEpoch);
            return true;
        }

        @Override
        public TrackOutput track(int id, int type) {
            return deduplicatingOutput;
        }

        @Override
        public void endTracks() {
            // Single track per slot.
        }

        @Override
        public void seekMap(SeekMap seekMap) {
            // SABR manages seeking out-of-band.
        }
    }

    // ---- Pooled 32 KB slab byte FIFO (zero steady-state GC) ----

    /* package */ static final class TrackByteFifo {
        private final ArrayDeque<byte[]> slabPool;
        private final ArrayDeque<byte[]> slabs = new ArrayDeque<>();
        private int headOffset;
        private int tailLength;
        private int totalBytes;

        TrackByteFifo(ArrayDeque<byte[]> slabPool) {
            this.slabPool = slabPool;
        }

        int availableBytes() {
            return totalBytes;
        }

        void writeFrom(ExtractorInput src, int length) throws IOException, InterruptedException {
            int remaining = length;
            while (remaining > 0) {
                byte[] tail = slabs.peekLast();
                if (tail == null || tailLength == FIFO_SLAB_BYTES) {
                    tail = acquireSlab();
                    slabs.addLast(tail);
                    tailLength = 0;
                }
                int space = FIFO_SLAB_BYTES - tailLength;
                int chunk = Math.min(space, remaining);
                src.readFully(tail, tailLength, chunk);
                tailLength += chunk;
                totalBytes += chunk;
                remaining -= chunk;
            }
        }

        void writeBytes(byte[] src, int offset, int length) {
            int remaining = length;
            int pos = offset;
            while (remaining > 0) {
                byte[] tail = slabs.peekLast();
                if (tail == null || tailLength == FIFO_SLAB_BYTES) {
                    tail = acquireSlab();
                    slabs.addLast(tail);
                    tailLength = 0;
                }
                int space = FIFO_SLAB_BYTES - tailLength;
                int chunk = Math.min(space, remaining);
                System.arraycopy(src, pos, tail, tailLength, chunk);
                pos += chunk;
                tailLength += chunk;
                totalBytes += chunk;
                remaining -= chunk;
            }
        }

        int read(byte[] dst, int offset, int length) {
            int toRead = Math.min(length, totalBytes);
            int copied = 0;
            while (copied < toRead) {
                byte[] head = slabs.peekFirst();
                int headEnd = slabs.size() == 1 ? tailLength : FIFO_SLAB_BYTES;
                int availInHead = headEnd - headOffset;
                int chunk = Math.min(availInHead, toRead - copied);
                System.arraycopy(head, headOffset, dst, offset + copied, chunk);
                headOffset += chunk;
                copied += chunk;
                totalBytes -= chunk;
                if (headOffset == headEnd) {
                    recycleSlab(slabs.removeFirst());
                    headOffset = 0;
                    if (slabs.isEmpty()) {
                        tailLength = 0;
                    }
                }
            }
            return copied;
        }

        int skip(int length) {
            int toSkip = Math.min(length, totalBytes);
            int skipped = 0;
            while (skipped < toSkip) {
                int headEnd = slabs.size() == 1 ? tailLength : FIFO_SLAB_BYTES;
                int availInHead = headEnd - headOffset;
                int chunk = Math.min(availInHead, toSkip - skipped);
                headOffset += chunk;
                skipped += chunk;
                totalBytes -= chunk;
                if (headOffset == headEnd) {
                    recycleSlab(slabs.removeFirst());
                    headOffset = 0;
                    if (slabs.isEmpty()) {
                        tailLength = 0;
                    }
                }
            }
            return skipped;
        }

        void clear() {
            while (!slabs.isEmpty()) {
                recycleSlab(slabs.removeFirst());
            }
            headOffset = 0;
            tailLength = 0;
            totalBytes = 0;
        }

        private byte[] acquireSlab() {
            byte[] slab = slabPool.pollFirst();
            return slab != null ? slab : new byte[FIFO_SLAB_BYTES];
        }

        private void recycleSlab(byte[] slab) {
            if (slabPool.size() < MAX_POOLED_SLABS) {
                slabPool.addFirst(slab);
            }
        }
    }

    /** Self-contained verification helper for unit tests across module boundaries. */
    public static boolean verifyTrackFifoRoundTripForTesting() {
        ArrayDeque<byte[]> pool = new ArrayDeque<>();
        TrackByteFifo fifo = new TrackByteFifo(pool);
        byte[] payload = new byte[FIFO_SLAB_BYTES * 2 + 137];
        for (int i = 0; i < payload.length; i++) {
            payload[i] = (byte) ((i * 31 + 7) & 0xFF);
        }
        fifo.writeBytes(payload, 0, payload.length);
        if (fifo.availableBytes() != payload.length) {
            return false;
        }
        byte[] out = new byte[payload.length];
        int pos = 0;
        while (pos < out.length) {
            int n = fifo.read(out, pos, Math.min(4099, out.length - pos));
            if (n <= 0) {
                return false;
            }
            pos += n;
        }
        if (fifo.availableBytes() != 0 || pool.isEmpty()) {
            return false;
        }
        for (int i = 0; i < payload.length; i++) {
            if (out[i] != payload[i]) {
                return false;
            }
        }
        return true;
    }
}
