package com.google.android.exoplayer2.source.sabr;

import com.google.android.exoplayer2.source.MediaPeriod;
import com.google.android.exoplayer2.source.sabr.manifest.SabrManifest;

/** Internal contract shared by multi-stream {@link SabrMediaPeriod} and single-socket {@link SabrMuxedMediaPeriod}. */
/* package */ interface SabrPeriod extends MediaPeriod {
    int getId();

    void updateManifest(SabrManifest manifest, int periodIndex);

    void release();
}
