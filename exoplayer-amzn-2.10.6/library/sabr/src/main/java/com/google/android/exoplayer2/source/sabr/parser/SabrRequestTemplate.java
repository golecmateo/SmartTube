package com.google.android.exoplayer2.source.sabr.parser;

import androidx.annotation.Nullable;
import com.google.android.exoplayer2.source.sabr.protos.misc.FormatId;
import com.google.android.exoplayer2.source.sabr.protos.videostreaming.BufferedRange;
import com.google.android.exoplayer2.source.sabr.protos.videostreaming.ClientAbrState;
import com.google.android.exoplayer2.source.sabr.protos.videostreaming.StreamerContext;
import com.google.android.exoplayer2.source.sabr.protos.videostreaming.VideoPlaybackAbrRequest;
import com.google.android.exoplayer2.util.QuartzTelemetryRing;
import com.google.protobuf.ByteString;
import com.google.protobuf.CodedOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;

/**
 * HFT FIX-template style wire-level Protobuf serializer for {@link VideoPlaybackAbrRequest}.
 *
 * <p>Pre-serializes the ~90% invariant fields ({@code video_playback_ustreamer_config},
 * {@code preferred_video_format_ids}, {@code preferred_audio_format_ids},
 * {@code preferred_subtitle_format_ids}, {@code selected_format_ids}) ONCE per video/quality into
 * {@code staticPrefix}, then appends only the dynamic suffix ({@code client_abr_state},
 * {@code buffered_ranges}, {@code streamer_context}) into a reusable {@code byte[]} buffer using
 * strictly valid Protobuf wire concatenation (RFC/Protobuf spec: merging concatenated messages
 * yields an identical parsed {@link VideoPlaybackAbrRequest}!).
 */
public final class SabrRequestTemplate {

  private static final int INITIAL_SCRATCH_BYTES = 4096;

  @Nullable private byte[] staticPrefix;
  private int staticPrefixHash;
  private byte[] scratchBuffer = new byte[INITIAL_SCRATCH_BYTES];

  /** Pre-interned query string numbers "0".."255" avoiding Integer.toString() per SABR POST. */
  private static final String[] INTERNED_RN = new String[256];

  static {
    for (int i = 0; i < INTERNED_RN.length; i++) {
      INTERNED_RN[i] = Integer.toString(i);
    }
  }

  public static String internRn(int rn) {
    return (rn >= 0 && rn < INTERNED_RN.length) ? INTERNED_RN[rn] : Integer.toString(rn);
  }

  public void invalidate() {
    staticPrefix = null;
    staticPrefixHash = 0;
  }

  /**
   * Serializes a {@link VideoPlaybackAbrRequest} into wire bytes by reusing the cached invariant
   * static prefix and concatenating only the dynamic fields via {@link CodedOutputStream}.
   */
  public byte[] encode(
      ByteString ustreamerConfig,
      List<FormatId> preferredVideo,
      List<FormatId> preferredAudio,
      List<FormatId> preferredSubtitle,
      List<FormatId> selectedFormats,
      ClientAbrState clientAbrState,
      List<BufferedRange> bufferedRanges,
      StreamerContext streamerContext) {
    int keyHash = computePrefixHash(
        ustreamerConfig, preferredVideo, preferredAudio, preferredSubtitle, selectedFormats);

    if (staticPrefix == null || staticPrefixHash != keyHash) {
      VideoPlaybackAbrRequest prefixMsg = VideoPlaybackAbrRequest.newBuilder()
          .addAllPreferredVideoFormatIds(preferredVideo)
          .addAllPreferredAudioFormatIds(preferredAudio)
          .addAllPreferredSubtitleFormatIds(preferredSubtitle)
          .addAllSelectedFormatIds(selectedFormats)
          .setVideoPlaybackUstreamerConfig(ustreamerConfig)
          .build();
      staticPrefix = prefixMsg.toByteArray();
      staticPrefixHash = keyHash;
    } else {
      QuartzTelemetryRing.getInstance().recordSabrTemplateHit();
    }

    VideoPlaybackAbrRequest dynamicMsg = VideoPlaybackAbrRequest.newBuilder()
        .setClientAbrState(clientAbrState)
        .addAllBufferedRanges(bufferedRanges)
        .setStreamerContext(streamerContext)
        .build();

    int prefixLen = staticPrefix.length;
    int dynLen = dynamicMsg.getSerializedSize();
    int totalLen = prefixLen + dynLen;

    if (scratchBuffer.length < totalLen) {
      scratchBuffer = new byte[Math.max(totalLen, scratchBuffer.length << 1)];
    }
    System.arraycopy(staticPrefix, 0, scratchBuffer, 0, prefixLen);
    try {
      CodedOutputStream cos = CodedOutputStream.newInstance(scratchBuffer, prefixLen, dynLen);
      dynamicMsg.writeTo(cos);
      cos.checkNoSpaceLeft();
    } catch (IOException e) {
      // Defensive fallback to standard copy if CodedOutputStream ever throws.
      byte[] dynBytes = dynamicMsg.toByteArray();
      byte[] combined = new byte[prefixLen + dynBytes.length];
      System.arraycopy(staticPrefix, 0, combined, 0, prefixLen);
      System.arraycopy(dynBytes, 0, combined, prefixLen, dynBytes.length);
      return combined;
    }
    return Arrays.copyOf(scratchBuffer, totalLen);
  }

  private static int computePrefixHash(
      ByteString ustreamerConfig,
      List<FormatId> preferredVideo,
      List<FormatId> preferredAudio,
      List<FormatId> preferredSubtitle,
      List<FormatId> selectedFormats) {
    int h = ustreamerConfig != null ? ustreamerConfig.hashCode() : 0;
    h = 31 * h + hashFormatIds(preferredVideo);
    h = 31 * h + hashFormatIds(preferredAudio);
    h = 31 * h + hashFormatIds(preferredSubtitle);
    h = 31 * h + hashFormatIds(selectedFormats);
    return h;
  }

  private static int hashFormatIds(@Nullable List<FormatId> list) {
    if (list == null || list.isEmpty()) {
      return 0;
    }
    int h = list.size();
    for (int i = 0; i < list.size(); i++) {
      FormatId id = list.get(i);
      h = 31 * h + (id != null ? id.getItag() : 0);
    }
    return h;
  }

  /**
   * Self-contained round-trip verification helper callable from modules without direct protobuf
   * compile classpath dependency. Returns true iff wire-concatenated Protobuf parses identically
   * and increments the template cache hit counter.
   */
  public static boolean verifyRoundTripForTesting() {
    try {
      QuartzTelemetryRing ring = QuartzTelemetryRing.getInstance();
      int before = ring.getSabrTemplateHits();
      SabrRequestTemplate tpl = new SabrRequestTemplate();
      FormatId vid = FormatId.newBuilder().setItag(303).build();
      FormatId aud = FormatId.newBuilder().setItag(251).build();
      ByteString cfg = ByteString.copyFromUtf8("ustreamer-config-test");
      StreamerContext ctx = StreamerContext.newBuilder().build();

      ClientAbrState s1 = ClientAbrState.newBuilder()
          .setPlayerTimeMs(10_000L).setStickyResolution(1080).build();
      byte[] wire1 = tpl.encode(cfg, java.util.Collections.singletonList(vid),
          java.util.Collections.singletonList(aud), java.util.Collections.emptyList(),
          java.util.Collections.singletonList(vid), s1, java.util.Collections.emptyList(), ctx);

      ClientAbrState s2 = ClientAbrState.newBuilder()
          .setPlayerTimeMs(15_000L).setStickyResolution(1080).build();
      byte[] wire2 = tpl.encode(cfg, java.util.Collections.singletonList(vid),
          java.util.Collections.singletonList(aud), java.util.Collections.emptyList(),
          java.util.Collections.singletonList(vid), s2, java.util.Collections.emptyList(), ctx);

      VideoPlaybackAbrRequest p1 = VideoPlaybackAbrRequest.parseFrom(wire1);
      VideoPlaybackAbrRequest p2 = VideoPlaybackAbrRequest.parseFrom(wire2);
      return ring.getSabrTemplateHits() == before + 1
          && p1.getClientAbrState().getPlayerTimeMs() == 10_000L
          && p2.getClientAbrState().getPlayerTimeMs() == 15_000L
          && p2.getSelectedFormatIds(0).getItag() == 303
          && cfg.equals(p2.getVideoPlaybackUstreamerConfig());
    } catch (Throwable t) {
      return false;
    }
  }
}
