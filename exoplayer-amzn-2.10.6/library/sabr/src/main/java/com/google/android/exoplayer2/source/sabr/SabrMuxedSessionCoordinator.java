package com.google.android.exoplayer2.source.sabr;

import androidx.annotation.Nullable;
import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.source.sabr.parser.misc.EnabledTrackTypes;
import com.google.android.exoplayer2.source.sabr.protos.misc.FormatId;
import com.google.android.exoplayer2.source.sabr.protos.videostreaming.BufferedRange;
import com.google.android.exoplayer2.source.sabr.protos.videostreaming.ClientAbrState;
import com.google.android.exoplayer2.source.sabr.protos.videostreaming.StreamerContext;
import com.google.android.exoplayer2.source.sabr.protos.videostreaming.VideoPlaybackAbrRequest;
import com.google.protobuf.ByteString;
import java.util.ArrayList;
import java.util.List;

/**
 * Single-Socket Multiplexed SABR Session Coordinator.
 *
 * <p>Coordinates video + audio track state cleanly across a shared SABR session:
 * <ul>
 *   <li>Clamps audio ahead-of-video buffer watermark to {@code videoBufferedUs + 5_000 ms} so
 *       low-bitrate audio never races ahead and exhausts the 6 MB low-RAM {@code DefaultAllocator}
 *       pool.</li>
 *   <li>Provides {@link #buildMuxedAbrRequest} packing both video + audio {@code selected_format_ids}
 *       and {@code buffered_ranges} into a single {@code EnabledTrackTypes.VIDEO_AND_AUDIO}
 *       multiplexed {@link VideoPlaybackAbrRequest} for single-socket UMP streaming.</li>
 *   <li>Tracks cross-track {@code videoBufferedUs} / {@code audioBufferedUs} lock-free via
 *       volatile fields for low-buffer TTFB hedge gating ({@code min(v, a) < 3_500 ms}).</li>
 * </ul>
 */
public final class SabrMuxedSessionCoordinator {

  public static final long MAX_AUDIO_LEAD_OVER_VIDEO_US = 5_000_000L;
  public static final long CRITICAL_LOW_BUFFER_US = 3_500_000L;

  private volatile long videoBufferedUs;
  private volatile long audioBufferedUs;
  private volatile long playbackPositionUs;

  public void updateTrackBuffer(int trackType, long largestQueuedUs, long currentPosUs) {
    playbackPositionUs = currentPosUs;
    long aheadUs = Math.max(0L, largestQueuedUs - currentPosUs);
    if (trackType == C.TRACK_TYPE_VIDEO) {
      videoBufferedUs = aheadUs;
    } else if (trackType == C.TRACK_TYPE_AUDIO) {
      audioBufferedUs = aheadUs;
    }
  }

  /**
   * Returns true if audio should pause loading because it has raced more than 5 seconds ahead of
   * video (prevents audio from starving video under the 6 MB low-RAM DefaultAllocator budget).
   */
  public boolean shouldThrottleAudioLead() {
    long v = videoBufferedUs;
    long a = audioBufferedUs;
    return v > 0L && a > (v + MAX_AUDIO_LEAD_OVER_VIDEO_US);
  }

  /**
   * Returns the effective audio buffered duration clamped strictly to
   * {@code videoBufferedUs + 5_000 ms} for multiplexed SABR {@code buffered_ranges}.
   */
  public static long clampAudioBufferedUs(long videoBufUs, long audioBufUs) {
    long cap = videoBufUs + MAX_AUDIO_LEAD_OVER_VIDEO_US;
    return audioBufUs > cap ? cap : audioBufUs;
  }

  /**
   * Returns true when either track is in the critical low-buffer zone (< 3.5 s) where
   * Tail-at-Scale TTFB request hedging should be armed.
   */
  public boolean isCriticalLowBuffer() {
    long minBuf = Math.min(videoBufferedUs, audioBufferedUs);
    return minBuf < CRITICAL_LOW_BUFFER_US;
  }

  /**
   * Builds a single multiplexed {@link VideoPlaybackAbrRequest} requesting BOTH audio and video
   * interleaved over one TCP/TLS socket ({@code EnabledTrackTypes.VIDEO_AND_AUDIO}).
   */
  public static VideoPlaybackAbrRequest buildMuxedAbrRequest(
      long playerTimeMs,
      int videoHeight,
      int bandwidthEstimateBps,
      ByteString ustreamerConfig,
      StreamerContext streamerContext,
      @Nullable FormatId selectedVideo,
      @Nullable FormatId selectedAudio,
      List<FormatId> preferredVideo,
      List<FormatId> preferredAudio,
      List<BufferedRange> combinedBufferedRanges) {
    ClientAbrState.Builder abr = ClientAbrState.newBuilder()
        .setSabrForceMaxNetworkInterruptionDurationMs(0)
        .setPlaybackRate(1)
        .setPlayerTimeMs(Math.max(0L, playerTimeMs))
        .setClientViewportIsFlexible(false)
        .setBandwidthEstimate(bandwidthEstimateBps)
        .setDrcEnabled(false)
        .setEnabledTrackTypesBitfield(EnabledTrackTypes.VIDEO_AND_AUDIO);

    if (videoHeight > 0) {
      abr.setStickyResolution(videoHeight).setLastManualSelectedResolution(videoHeight);
    }

    List<FormatId> selected = new ArrayList<>(2);
    if (selectedVideo != null) {
      selected.add(selectedVideo);
    }
    if (selectedAudio != null) {
      selected.add(selectedAudio);
    }

    return VideoPlaybackAbrRequest.newBuilder()
        .setClientAbrState(abr.build())
        .addAllPreferredVideoFormatIds(preferredVideo)
        .addAllPreferredAudioFormatIds(preferredAudio)
        .addAllSelectedFormatIds(selected)
        .addAllBufferedRanges(combinedBufferedRanges)
        .setVideoPlaybackUstreamerConfig(ustreamerConfig)
        .setStreamerContext(streamerContext)
        .build();
  }

  public void reset() {
    videoBufferedUs = 0L;
    audioBufferedUs = 0L;
    playbackPositionUs = 0L;
  }

  /** Self-contained verification helper callable from modules without protobuf compile classpath. */
  public static boolean verifyMuxedBuilderForTesting() {
    FormatId vid = FormatId.newBuilder().setItag(303).build();
    FormatId aud = FormatId.newBuilder().setItag(251).build();
    VideoPlaybackAbrRequest muxed = buildMuxedAbrRequest(
        12_000L, 1080, 7_500_000, ByteString.copyFromUtf8("cfg"),
        StreamerContext.newBuilder().build(),
        vid, aud, java.util.Collections.singletonList(vid),
        java.util.Collections.singletonList(aud), java.util.Collections.emptyList());
    return muxed != null
        && muxed.getSelectedFormatIdsCount() == 2
        && muxed.getClientAbrState().getEnabledTrackTypesBitfield() == EnabledTrackTypes.VIDEO_AND_AUDIO;
  }
}
