package com.liskovsoft.smartyoutubetv2.common.misc;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build.VERSION;

import androidx.annotation.RequiresApi;

import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.smartyoutubetv2.common.prefs.AppPrefs;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData;

/**
 * #375 / #4727 / #3024: Event-driven Automatic Per-Output-Device Audio Sync Profiles.
 * Registers Android's AudioDeviceCallback (API 23+, 0 polling!) and maintains independent lip-sync
 * offsets for Bluetooth A2DP, HDMI ARC/eARC, USB Headset, and TV Speakers.
 */
public final class AudioDeviceSyncManager {
    private static final String PREF_KEY = "audio_device_sync_profiles_v1";

    public static final int ROUTE_SPEAKER = 0;
    public static final int ROUTE_BLUETOOTH = 1;
    public static final int ROUTE_HDMI_ARC = 2;
    public static final int ROUTE_USB = 3;

    public interface OnDelayChanged {
        void onDelayChanged(int routeType, int delayMs);
    }

    @SuppressLint("StaticFieldLeak")
    private static AudioDeviceSyncManager sInstance;
    private final Context mContext;
    private final AppPrefs mPrefs;
    private final int[] mOffsetsMs = new int[4];
    private boolean mEnabled;
    private int mActiveRoute = ROUTE_SPEAKER;
    private boolean mRegistered;
    private Object mCallbackObj; // AudioDeviceCallback on API 23+
    private OnDelayChanged mListener;

    private AudioDeviceSyncManager(Context context) {
        mContext = context != null ? context.getApplicationContext() : null;
        mPrefs = mContext != null ? AppPrefs.instance(mContext) : null;
        restore();
    }

    // Package-private for unit tests
    AudioDeviceSyncManager() {
        mContext = null;
        mPrefs = null;
    }

    public static synchronized AudioDeviceSyncManager instance(Context context) {
        if (sInstance == null) {
            sInstance = new AudioDeviceSyncManager(context);
        }
        return sInstance;
    }

    public boolean isEnabled() {
        return mEnabled;
    }

    public void setEnabled(boolean enabled) {
        mEnabled = enabled;
        persist();
    }

    public int getOffsetForRoute(int route) {
        return (route >= 0 && route < mOffsetsMs.length) ? mOffsetsMs[route] : 0;
    }

    public void setOffsetForRoute(int route, int delayMs) {
        if (route >= 0 && route < mOffsetsMs.length) {
            mOffsetsMs[route] = delayMs;
            persist();
        }
    }

    public int getActiveRoute() {
        return mActiveRoute;
    }

    public void saveCurrentDelayForActiveRoute(int delayMs) {
        if (mEnabled) {
            setOffsetForRoute(mActiveRoute, delayMs);
        }
    }

    public static String routeLabel(int route) {
        switch (route) {
            case ROUTE_BLUETOOTH: return "Bluetooth";
            case ROUTE_HDMI_ARC: return "HDMI ARC/eARC";
            case ROUTE_USB: return "USB Audio";
            default: return "TV Speakers";
        }
    }

    public void start(OnDelayChanged listener) {
        mListener = listener;
        if (!mEnabled || mContext == null || VERSION.SDK_INT < 23 || mRegistered) {
            return;
        }
        registerV23();
    }

    public void stop() {
        mListener = null;
        if (mContext != null && VERSION.SDK_INT >= 23 && mRegistered) {
            unregisterV23();
        }
    }

    @RequiresApi(23)
    private void registerV23() {
        AudioManager am = (AudioManager) mContext.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) {
            return;
        }
        AudioDeviceCallback cb = new AudioDeviceCallback() {
            @Override
            public void onAudioDevicesAdded(AudioDeviceInfo[] addedDevices) {
                refreshActiveRouteV23(am);
            }

            @Override
            public void onAudioDevicesRemoved(AudioDeviceInfo[] removedDevices) {
                refreshActiveRouteV23(am);
            }
        };
        mCallbackObj = cb;
        am.registerAudioDeviceCallback(cb, null);
        mRegistered = true;
        refreshActiveRouteV23(am);
    }

    @RequiresApi(23)
    private void unregisterV23() {
        AudioManager am = (AudioManager) mContext.getSystemService(Context.AUDIO_SERVICE);
        if (am != null && mCallbackObj instanceof AudioDeviceCallback) {
            am.unregisterAudioDeviceCallback((AudioDeviceCallback) mCallbackObj);
        }
        mCallbackObj = null;
        mRegistered = false;
    }

    @RequiresApi(23)
    private void refreshActiveRouteV23(AudioManager am) {
        AudioDeviceInfo[] outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
        int detected = ROUTE_SPEAKER;
        if (outputs != null) {
            for (AudioDeviceInfo dev : outputs) {
                int t = dev.getType();
                if (t == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || t == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
                    detected = ROUTE_BLUETOOTH;
                    break;
                }
                if (t == AudioDeviceInfo.TYPE_HDMI_ARC || (VERSION.SDK_INT >= 31 && t == AudioDeviceInfo.TYPE_HDMI_EARC)) {
                    detected = ROUTE_HDMI_ARC;
                } else if ((t == AudioDeviceInfo.TYPE_USB_HEADSET || t == AudioDeviceInfo.TYPE_USB_DEVICE)
                        && detected == ROUTE_SPEAKER) {
                    detected = ROUTE_USB;
                }
            }
        }
        if (detected != mActiveRoute) {
            mActiveRoute = detected;
            int offset = getOffsetForRoute(detected);
            if (mContext != null) {
                PlayerData.instance(mContext).setAudioDelayMs(offset);
            }
            if (mListener != null) {
                mListener.onDelayChanged(detected, offset);
            }
        }
    }

    private void restore() {
        if (mPrefs == null) {
            return;
        }
        String[] split = Helpers.splitData(mPrefs.getData(PREF_KEY));
        mEnabled = Helpers.parseBoolean(split, 0, false);
        mOffsetsMs[ROUTE_SPEAKER] = Helpers.parseInt(split, 1, 0);
        mOffsetsMs[ROUTE_BLUETOOTH] = Helpers.parseInt(split, 2, 0);
        mOffsetsMs[ROUTE_HDMI_ARC] = Helpers.parseInt(split, 3, 0);
        mOffsetsMs[ROUTE_USB] = Helpers.parseInt(split, 4, 0);
    }

    private void persist() {
        if (mPrefs != null) {
            mPrefs.setData(PREF_KEY, Helpers.mergeData(
                    mEnabled,
                    mOffsetsMs[ROUTE_SPEAKER],
                    mOffsetsMs[ROUTE_BLUETOOTH],
                    mOffsetsMs[ROUTE_HDMI_ARC],
                    mOffsetsMs[ROUTE_USB]
            ));
        }
    }
}
