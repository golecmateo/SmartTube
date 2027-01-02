package com.google.android.exoplayer2.source.sabr;

import android.util.Base64;

import androidx.annotation.Nullable;

import com.google.android.exoplayer2.source.sabr.manifest.SabrManifestParser;
import com.google.android.exoplayer2.source.sabr.parser.misc.EnabledTrackTypes;
import com.google.android.exoplayer2.source.sabr.parser.misc.Utils;
import com.google.android.exoplayer2.source.sabr.protos.misc.FormatId;
import com.google.android.exoplayer2.source.sabr.protos.videostreaming.ClientAbrState;
import com.google.android.exoplayer2.source.sabr.protos.videostreaming.StreamerContext;
import com.google.android.exoplayer2.source.sabr.protos.videostreaming.VideoPlaybackAbrRequest;
import com.google.protobuf.ByteString;
import app.magora.mediaserviceinterfaces.data.MediaFormat;
import app.magora.mediaserviceinterfaces.data.MediaItemFormatInfo;
import app.magora.sharedutils.helpers.Helpers;

import java.util.Collections;
import java.util.List;

/**
 * Builds read-only SABR {@link VideoPlaybackAbrRequest} payloads for background first-GOP
 * autoplay pre-staging and RTT-adaptive SponsorBlock post-skip pre-staging without mutating any
 * active playback stream state.
 */
public final class SabrPreStageHelper {

    public static final class PreStageRequest {
        public final String url;
        public final byte[] body;
        public final String cacheKey;

        public PreStageRequest(String url, byte[] body, String cacheKey) {
            this.url = url;
            this.body = body;
            this.cacheKey = cacheKey;
        }
    }

    private SabrPreStageHelper() {}

    /**
     * Builds an initial {@code rn=0} multiplexed SABR request for an upcoming VOD video from its
     * pre-fetched {@link MediaItemFormatInfo}, selecting a preferred <= 1080p video format and
     * Opus/AAC stereo audio format.
     */
    @Nullable
    public static PreStageRequest buildAutoplayInitRequest(
            @Nullable String videoId, @Nullable MediaItemFormatInfo info) {
        if (videoId == null || videoId.isEmpty() || info == null || info.isLive()) {
            return null;
        }
        String sabrUrl = info.getServerAbrStreamingUrl();
        String ustreamerConfig = info.getVideoPlaybackUstreamerConfig();
        MediaItemFormatInfo.ClientInfo rawClientInfo = info.getClientInfo();
        List<MediaFormat> formats = info.getAdaptiveFormats();
        if (sabrUrl == null || sabrUrl.isEmpty()
                || ustreamerConfig == null || ustreamerConfig.isEmpty()
                || rawClientInfo == null || formats == null || formats.isEmpty()) {
            return null;
        }

        MediaFormat bestVideo = null;
        MediaFormat bestAudio = null;
        for (int i = 0; i < formats.size(); i++) {
            MediaFormat f = formats.get(i);
            if (f == null || f.getITag() == null) {
                continue;
            }
            if (f.getWidth() > 0 && f.getWidth() <= 1920 && !f.isSr() && !f.isDubPicture()) {
                if (bestVideo == null || f.getWidth() > bestVideo.getWidth()
                        || (f.getWidth() == bestVideo.getWidth()
                                && Helpers.parseInt(f.getFps()) > Helpers.parseInt(bestVideo.getFps()))) {
                    bestVideo = f;
                }
            } else if (f.getWidth() <= 0) {
                int itag = Helpers.parseInt(f.getITag());
                if (itag == 251 || (bestAudio == null && (itag == 140 || itag == 250 || itag == 249))) {
                    bestAudio = f;
                }
            }
        }
        if (bestVideo == null || bestAudio == null) {
            return null;
        }

        int vItag = Helpers.parseInt(bestVideo.getITag());
        int aItag = Helpers.parseInt(bestAudio.getITag());
        if (vItag <= 0 || aItag <= 0) {
            return null;
        }

        try {
            StreamerContext.ClientInfo clientInfo = SabrManifestParser.createClientInfo(rawClientInfo);
            ByteString decodedCfg = ByteString.copyFrom(Base64.decode(ustreamerConfig, Base64.URL_SAFE));

            FormatId vId = toFormatId(bestVideo, vItag);
            FormatId aId = toFormatId(bestAudio, aItag);

            int height = bestVideo.getHeight() > 0 ? bestVideo.getHeight() : 1080;
            int bw = Math.max(2_500_000, Helpers.parseInt(bestVideo.getBitrate()));

            ClientAbrState abr = ClientAbrState.newBuilder()
                    .setSabrForceMaxNetworkInterruptionDurationMs(0)
                    .setPlaybackRate(1)
                    .setPlayerTimeMs(0L)
                    .setClientViewportIsFlexible(false)
                    .setBandwidthEstimate(bw)
                    .setDrcEnabled(false)
                    .setStickyResolution(height)
                    .setLastManualSelectedResolution(height)
                    .setEnabledTrackTypesBitfield(EnabledTrackTypes.VIDEO_AND_AUDIO)
                    .build();

            StreamerContext.Builder ctx = StreamerContext.newBuilder()
                    .setPlaybackCookie(ByteString.EMPTY)
                    .setClientInfo(clientInfo);
            String poToken = info.getPoToken();
            if (poToken != null && !poToken.isEmpty()) {
                ctx.setPoToken(ByteString.copyFrom(Base64.decode(poToken, Base64.URL_SAFE)));
            }

            VideoPlaybackAbrRequest req = VideoPlaybackAbrRequest.newBuilder()
                    .setClientAbrState(abr)
                    .addAllPreferredVideoFormatIds(Collections.singletonList(vId))
                    .addAllPreferredAudioFormatIds(Collections.singletonList(aId))
                    .setVideoPlaybackUstreamerConfig(decodedCfg)
                    .setStreamerContext(ctx.build())
                    .build();

            String url = Utils.updateQuery(sabrUrl, "rn", 0);
            String cacheKey = SabrMuxedMediaPeriod.buildSabrCacheKey(videoId, vItag, aItag, 0L);
            if (cacheKey == null) {
                return null;
            }
            return new PreStageRequest(url, req.toByteArray(), cacheKey);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static FormatId toFormatId(MediaFormat format, int itag) {
        FormatId.Builder b = FormatId.newBuilder().setItag(itag);
        long lmt = Helpers.parseLong(format.getLmt());
        if (lmt > 0L) {
            b.setLastModified(lmt);
        }
        String xtags = format.getXtags();
        if (xtags != null && !xtags.isEmpty()) {
            b.setXtags(xtags);
        }
        return b.build();
    }
}
