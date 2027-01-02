/*
 * Copyright (C) 2016 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.google.android.exoplayer2.mediacodec;

import android.media.MediaCodec;
import androidx.annotation.Nullable;
import com.google.android.exoplayer2.mediacodec.MediaCodecUtil.DecoderQueryException;
import com.google.android.exoplayer2.util.MimeTypes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Selector of {@link MediaCodec} instances.
 */
public interface MediaCodecSelector {

  /**
   * Default implementation of {@link MediaCodecSelector}, which returns the preferred decoder for
   * the given format.
   */
  MediaCodecSelector DEFAULT =
      new MediaCodecSelector() {
        @Override
        public List<MediaCodecInfo> getDecoderInfos(
            String mimeType, boolean requiresSecureDecoder, boolean requiresTunnelingDecoder)
            throws DecoderQueryException {
          List<MediaCodecInfo> decoders = MediaCodecUtil.getDecoderInfos(
              mimeType, requiresSecureDecoder, requiresTunnelingDecoder);
          return prioritizeInprocAudioDecoders(mimeType, decoders);
        }

        @Override
        public @Nullable MediaCodecInfo getPassthroughDecoderInfo() throws DecoderQueryException {
          return MediaCodecUtil.getPassthroughDecoderInfo();
        }
      };

  /**
   * Returns a list of decoders that can decode media in the specified MIME type, in priority order.
   *
   * @param mimeType The MIME type for which a decoder is required.
   * @param requiresSecureDecoder Whether a secure decoder is required.
   * @param requiresTunnelingDecoder Whether a tunneling decoder is required.
   * @return An unmodifiable list of {@link MediaCodecInfo}s corresponding to decoders. May be
   *     empty.
   * @throws DecoderQueryException Thrown if there was an error querying decoders.
   */
  List<MediaCodecInfo> getDecoderInfos(
      String mimeType, boolean requiresSecureDecoder, boolean requiresTunnelingDecoder)
      throws DecoderQueryException;

  /**
   * Selects a decoder to instantiate for audio passthrough.
   *
   * @return A {@link MediaCodecInfo} describing the decoder, or null if no suitable decoder exists.
   * @throws DecoderQueryException Thrown if there was an error querying decoders.
   */
  @Nullable
  MediaCodecInfo getPassthroughDecoderInfo() throws DecoderQueryException;

  /**
   * Promotes zero-IPC in-process Mainline/Android 17 audio decoders ({@code c2.android.inproc.*})
   * ahead of out-of-process {@code media.swcodec} decoders when present; zero-alloc no-op otherwise.
   */
  static List<MediaCodecInfo> prioritizeInprocAudioDecoders(
      String mimeType, List<MediaCodecInfo> decoders) {
    if (decoders == null || decoders.size() <= 1 || !MimeTypes.isAudio(mimeType)) {
      return decoders;
    }
    boolean hasInproc = false;
    for (int i = 0; i < decoders.size(); i++) {
      String name = decoders.get(i).name;
      if (name != null && name.startsWith("c2.android.inproc.")) {
        hasInproc = true;
        break;
      }
    }
    if (!hasInproc) {
      return decoders;
    }
    List<MediaCodecInfo> reordered = new ArrayList<>(decoders.size());
    for (int i = 0; i < decoders.size(); i++) {
      MediaCodecInfo info = decoders.get(i);
      if (info.name != null && info.name.startsWith("c2.android.inproc.")) {
        reordered.add(info);
      }
    }
    for (int i = 0; i < decoders.size(); i++) {
      MediaCodecInfo info = decoders.get(i);
      if (info.name == null || !info.name.startsWith("c2.android.inproc.")) {
        reordered.add(info);
      }
    }
    return Collections.unmodifiableList(reordered);
  }
}
