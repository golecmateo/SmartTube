package com.liskovsoft.smartyoutubetv2.common.exoplayer.other;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import androidx.annotation.Nullable;
import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.DefaultLoadControl;
import com.google.android.exoplayer2.DefaultRenderersFactory;
import com.google.android.exoplayer2.ExoPlayerFactory;
import com.google.android.exoplayer2.SeekParameters;
import com.google.android.exoplayer2.SimpleExoPlayer;
import com.google.android.exoplayer2.audio.AudioAttributes;
import com.google.android.exoplayer2.drm.DefaultDrmSessionManager;
import com.google.android.exoplayer2.drm.DrmSessionManager;
import com.google.android.exoplayer2.drm.ExoMediaDrm.KeyRequest;
import com.google.android.exoplayer2.drm.ExoMediaDrm.ProvisionRequest;
import com.google.android.exoplayer2.drm.FrameworkMediaCrypto;
import com.google.android.exoplayer2.drm.MediaDrmCallback;
import com.google.android.exoplayer2.drm.UnsupportedDrmException;
import com.google.android.exoplayer2.trackselection.DefaultTrackSelector;
import com.google.android.exoplayer2.upstream.BandwidthMeter;
import com.google.android.exoplayer2.upstream.DefaultAllocator;
import com.google.android.exoplayer2.upstream.TransferListener;
import com.liskovsoft.sharedutils.helpers.DeviceHelpers;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerTweaksData;

import java.util.UUID;

public class ExoPlayerInitializer {
    private static final long LOW_RAM_THRESHOLD_BYTES = 1_536L * 1024 * 1024; // 1.5 GB
    private static final int LOW_RAM_MAX_BUFFER_BYTES = 6 * 1024 * 1024; // 6 MB hard cap (~8-10s @ 1080p60, trims .LOS)
    private static final int LOW_RAM_MEDIUM_TARGET_BYTES = 4 * 1024 * 1024; // 4 MB (~8-10s @ 3-4Mbps 1080p)
    // Exact 4x4 KiB (16,384 B) ART .LOS page alignment accounting for the 12-16 B byte[] header.
    private static final int LOW_RAM_ALLOCATION_SEGMENT_BYTES = 16 * 1024 - 16;
    private final int mMaxBufferBytes;
    private final boolean mIsLowRam;
    private final PlayerData mPlayerData;
    private final PlayerTweaksData mPlayerTweaksData;
    private VolumeBooster mVolumeBooster;
    private float mVolumeBoost;
    private SimpleExoPlayer mPlayer;
    private static AudioAttributes sAudioAttributes;

    public ExoPlayerInitializer(Context context) {
        mPlayerData = PlayerData.instance(context);
        mPlayerTweaksData = PlayerTweaksData.instance(context);

        long deviceRam = DeviceHelpers.getDeviceRam(context);
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        mIsLowRam = (am != null && Build.VERSION.SDK_INT >= 19 && am.isLowRamDevice())
                || (deviceRam > 0 && deviceRam <= LOW_RAM_THRESHOLD_BYTES);

        // If ram is too big, bigger then max int value DeviceRam will return a negative number...
        // use 196MB as that can only happens if device has more than 17GB of RAM, so 196 is enough and safe
        // https://github.com/yuliskov/SmartYouTubeTV/issues/532
        int ramShareBytes = deviceRam <= 0 ? 196_000_000 : (int) (deviceRam / 18);
        mMaxBufferBytes = mIsLowRam ? Math.min(ramShareBytes, LOW_RAM_MAX_BUFFER_BYTES) : ramShareBytes;
    }

    public SimpleExoPlayer createPlayer(Context context, DefaultRenderersFactory renderersFactory, DefaultTrackSelector trackSelector) {
        DefaultLoadControl loadControl = createLoadControl();

        // HDR fix?
        //trackSelector.setParameters(trackSelector.buildUponParameters().setTunnelingAudioSessionId(C.generateAudioSessionIdV21(context)));

        // Old initializer
        TimedLoadControl timedLoadControl = new TimedLoadControl(loadControl, mMaxBufferBytes);
        SimpleExoPlayer player = ExoPlayerFactory.newSimpleInstance(context, renderersFactory, trackSelector, timedLoadControl);
        // Told when the player buffers with play asked: a hold is let through then (see TimedLoadControl#isStarvedLoad)
        player.addListener(timedLoadControl);

        // New initializer
        //SimpleExoPlayer player = ExoPlayerFactory.newSimpleInstance(
        //        context, renderersFactory, trackSelector, loadControl,
        //        null, new DummyBandwidthMeter(), new AnalyticsCollector.Factory(), Util.getLooper()
        //);

        //enableAudioFocus(player);

        // Lead to numbered errors
        //player.setRepeatMode(Player.REPEAT_MODE_ONE);

        // Fix still image while audio is playing (happens after format change or exit from sleep)
        //player.setPlayWhenReady(true);

        applyPlaybackFixes(player);

        setupAudioFocus(player);

        setupVolumeBoost(player);

        mPlayer = player;

        return player;
    }

    private static AudioAttributes getAudioAttributes() {
        if (sAudioAttributes == null) {
            sAudioAttributes = new AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.CONTENT_TYPE_MOVIE)
                    .build();
        }

        return sAudioAttributes;
    }

    /**
     * Increase player's min/max buffer size to 60 secs
     * @return load control
     */
    private DefaultLoadControl createLoadControl() {
        DefaultLoadControl.Builder baseBuilder = new DefaultLoadControl.Builder();

        // Default values
        //DefaultLoadControl.DEFAULT_MIN_BUFFER_MS // 15_000
        //DefaultLoadControl.DEFAULT_MAX_BUFFER_MS // 50_000
        //DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_MS // 2_500
        //DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS // 5_000

        // Default values: decouple fast 1-GOP cold start (500ms) from stall-safe rebuffer (5000ms).
        int minBufferMs = 30_000;
        int maxBufferMs = 30_000;
        int bufferForPlaybackMs = 500;
        int bufferForPlaybackAfterRebufferMs = 5_000;

        // The samples from the keyframe before the position are kept: a resume goes back to it inside the buffer, rather than loading
        // its segment again (see ExoPlayerController#setResumePositionMs). Up to a keyframe interval of video played.
        baseBuilder.setBackBuffer(0, true);

        switch (mPlayerData.getVideoBufferType()) {
            case PlayerData.BUFFER_HIGHEST:
                if (mIsLowRam) {
                    minBufferMs = 10_000;
                    maxBufferMs = 15_000;
                    baseBuilder
                            .setTargetBufferBytes(mMaxBufferBytes)
                            .setPrioritizeTimeOverSizeThresholds(false)
                            .setBackBuffer(5_000, true)
                            .setAllocator(new DefaultAllocator(true, LOW_RAM_ALLOCATION_SEGMENT_BYTES));
                } else {
                    minBufferMs = 50_000;
                    maxBufferMs = 100_000;
                    baseBuilder.setTargetBufferBytes(mMaxBufferBytes);
                    baseBuilder.setBackBuffer(minBufferMs, true);
                }
                break;
            case PlayerData.BUFFER_HIGH:
                if (mIsLowRam) {
                    minBufferMs = 8_000;
                    maxBufferMs = 12_000;
                    baseBuilder
                            .setTargetBufferBytes(mMaxBufferBytes)
                            .setPrioritizeTimeOverSizeThresholds(false)
                            .setBackBuffer(5_000, true)
                            .setAllocator(new DefaultAllocator(true, LOW_RAM_ALLOCATION_SEGMENT_BYTES));
                } else {
                    minBufferMs = 50_000;
                    maxBufferMs = 50_000;
                    baseBuilder.setBackBuffer(minBufferMs, true);
                }
                break;
            case PlayerData.BUFFER_MEDIUM:
                if (mIsLowRam) {
                    minBufferMs = 6_000;
                    maxBufferMs = 10_000;
                    baseBuilder
                            .setTargetBufferBytes(LOW_RAM_MEDIUM_TARGET_BYTES)
                            .setPrioritizeTimeOverSizeThresholds(false)
                            .setAllocator(new DefaultAllocator(true, LOW_RAM_ALLOCATION_SEGMENT_BYTES));
                }
                break;
            case PlayerData.BUFFER_LOW:
                minBufferMs = 5_000; // LIVE fix
                maxBufferMs = 5_000; // LIVE fix
                if (mIsLowRam) {
                    baseBuilder
                            .setTargetBufferBytes(LOW_RAM_MEDIUM_TARGET_BYTES / 2)
                            .setPrioritizeTimeOverSizeThresholds(false)
                            .setAllocator(new DefaultAllocator(true, LOW_RAM_ALLOCATION_SEGMENT_BYTES));
                }
                //bufferForPlaybackMs = 1_000;
                //bufferForPlaybackAfterRebufferMs = 1_000;
                break;
        }

        baseBuilder
                .setBufferDurationsMs(minBufferMs, maxBufferMs, bufferForPlaybackMs, bufferForPlaybackAfterRebufferMs);

        // A live stream's start at its head needs a segment more than these (see LiveStartBuffer)
        LiveStartBuffer.onLimits(bufferForPlaybackMs, bufferForPlaybackAfterRebufferMs);

        // Decrease buffer size?
        //baseBuilder.setAllocator(new DefaultAllocator(true, 16 * 1024));

        return baseBuilder.createDefaultLoadControl();
    }

    private void setupVolumeBoost(SimpleExoPlayer player) {
        // 5.1 audio cannot be boosted (format isn't supported error)
        // also, other 2.0 tracks in 5.1 group is already too loud. so cancel them too.
        float volume = mPlayerTweaksData.isPlayerAutoVolumeEnabled() ? mPlayerData.getPlayerVolume() * 2.0f : mPlayerData.getPlayerVolume();
        if (volume > 1f && Build.VERSION.SDK_INT >= 19) {
            mVolumeBooster = new VolumeBooster(true, volume, player);
            player.addAudioListener(mVolumeBooster);
        }
        mVolumeBoost = Math.max(volume, 1f);
    }

    /**
     * Manage audio focus. E.g. use Spotify when audio is disabled.
     */
    private void setupAudioFocus(SimpleExoPlayer player) {
        if (player != null && mPlayerTweaksData.isAudioFocusEnabled()) {
            try {
                player.setAudioAttributes(getAudioAttributes(), true);
            } catch (SecurityException e) { // uid 10390 not allowed to perform TAKE_AUDIO_FOCUS
                e.printStackTrace();
            }
        }
    }

    private void applyPlaybackFixes(SimpleExoPlayer player) {
        // Try to fix decoder error on Nvidia Shield 2019.
        // Init resources as early as possible.
        //player.setForegroundMode(true);
        // NOTE: Avoid using seekParameters. ContentBlock hangs because of constant skipping to the segment start.
        // ContentBlock hangs on the last segment: https://www.youtube.com/watch?v=pYymRbfjKv8

        // Fix seeking on TextureView (some devices only)
        if (mPlayerTweaksData.isTextureViewEnabled()) {
            // Also, live stream (dash) seeking fix
            player.setSeekParameters(SeekParameters.CLOSEST_SYNC);
        }
    }

    public float getVolumeBoost() {
        return mVolumeBoost;
    }

    public void release() {
        if (mVolumeBooster != null) {
            mVolumeBooster.release();
        }

        if (mPlayer != null && mVolumeBooster != null) {
            mPlayer.removeAudioListener(mVolumeBooster);
        }

        mVolumeBooster = null;
        mPlayer = null;
    }

    private DrmSessionManager<FrameworkMediaCrypto> createDrmManager() {
        try {
            return DefaultDrmSessionManager.newWidevineInstance(new MediaDrmCallback() {
                @Override
                public byte[] executeProvisionRequest(UUID uuid, ProvisionRequest request) {
                    return new byte[0];
                }

                @Override
                public byte[] executeKeyRequest(UUID uuid, KeyRequest request) {
                    return new byte[0];
                }
            }, null);
        } catch (UnsupportedDrmException e) {
            e.printStackTrace();
        }

        return null;
    }

    private static final class DummyBandwidthMeter implements BandwidthMeter {
        @Override
        public long getBitrateEstimate() {
            return 0;
        }

        @Nullable
        @Override
        public TransferListener getTransferListener() {
            return null;
        }

        @Override
        public void addEventListener(Handler eventHandler, EventListener eventListener) {
            // Do nothing.
        }

        @Override
        public void removeEventListener(EventListener eventListener) {
            // Do nothing.
        }
    }
}
