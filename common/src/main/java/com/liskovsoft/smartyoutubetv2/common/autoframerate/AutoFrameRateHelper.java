package com.liskovsoft.smartyoutubetv2.common.autoframerate;

import android.app.Activity;
import android.content.Context;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.autoframerate.internal.DisplayHolder.Mode;
import com.liskovsoft.smartyoutubetv2.common.autoframerate.internal.DisplaySyncHelper;
import com.liskovsoft.smartyoutubetv2.common.autoframerate.internal.DisplaySyncHelper.AutoFrameRateListener;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.FormatItem;

public class AutoFrameRateHelper {
    private static final String TAG = AutoFrameRateHelper.class.getSimpleName();
    private static AutoFrameRateHelper sInstance;
    private static final long THROTTLE_INTERVAL_MS = 5_000;
    private final DisplaySyncHelper mSyncHelper;
    private long mPrevCall;
    private boolean mIsFpsCorrectionEnabled;
    private AutoFrameRateListener mListener;

    private AutoFrameRateHelper(Context context) {
        mSyncHelper = new DisplaySyncHelper(context);
    }

    public static AutoFrameRateHelper instance(Context context) {
        if (sInstance == null) {
            sInstance = new AutoFrameRateHelper(context);
        }

        if (context != null) {
            sInstance.setContext(context);
        }

        return sInstance;
    }

    public void apply(Activity activity, FormatItem format) {
        apply(activity, format, false);
    }

    public boolean isSupported() {
        resetStats();
        return mSyncHelper.supportsDisplayModeChangeComplex();
    }

    public boolean isResolutionSwitchEnabled() {
        return mSyncHelper.isResolutionSwitchEnabled();
    }

    public void setResolutionSwitchEnabled(boolean enabled, boolean force) {
        if (force) {
            Mode originalMode = mSyncHelper.getOriginalMode();
            Mode newMode = mSyncHelper.getNewMode();

            if (originalMode != null && newMode != null) {
                if (enabled) {
                    mSyncHelper.setResolutionSwitchEnabled(true);
                    //syncMode(mCurrentFormat.first, mCurrentFormat.second);
                } else {
                    //syncMode(originalMode.getPhysicalWidth(), newMode.getRefreshRate());
                    mSyncHelper.setResolutionSwitchEnabled(false);
                }
            }
        } else {
            mSyncHelper.setResolutionSwitchEnabled(enabled);
        }
    }

    public void saveOriginalState(Activity activity) {
        setContext(activity);

        if (activity == null) {
            Log.e(TAG, "Activity in null. exiting...");
            return;
        }

        if (!isSupported()) {
            return;
        }

        mSyncHelper.saveOriginalState();
    }

    public void apply(Activity activity, FormatItem format, boolean force) {
        setContext(activity);

        if (activity == null) {
            Log.e(TAG, "Activity in null. exiting...");
            if (mListener != null) {
                mListener.onModeCancel();
            }
            return;
        }

        if (format == null) {
            Log.e(TAG, "Can't apply mode change: format is null");
            if (mListener != null) {
                mListener.onModeCancel();
            }
            return;
        }

        if (!isSupported()) {
            Log.e(TAG, "Autoframerate not supported. Exiting...");
            if (mListener != null) {
                mListener.onModeCancel();
            }
            return;
        }

        if (System.currentTimeMillis() - mPrevCall < THROTTLE_INTERVAL_MS) {
            Log.e(TAG, "Throttling afr calls...");
            if (mListener != null) {
                mListener.onModeCancel();
            }
            return;
        } else {
            mPrevCall = System.currentTimeMillis();
        }

        int width = format.getWidth();
        int height = format.getHeight();
        // #6567: Aspect-independent dominant 16:9 display width so both letterboxed (1920x800)
        // and pillarboxed (1440x1080) 24fps videos match the right display refresh mode.
        int dominantWidth = height > 0 ? Math.max(width, (height * 16) / 9) : width;
        float frameRate = correctFrameRate(format.getFrameRate());

        Log.d(TAG, "Applying mode change... Video fps: %s, width: %s, height: %s, dominantWidth: %s",
                frameRate, width, height, dominantWidth);

        syncMode(activity, dominantWidth, frameRate, force);
    }

    //private void syncMode(int width, float frameRate) {
    //    syncMode(width, frameRate, false);
    //}

    private void syncMode(Activity activity, int width, float frameRate, boolean force) {
        if (activity == null) {
            Log.e(TAG, "Activity in null. exiting...");
            return;
        }

        if (!isSupported()) {
            Log.e(TAG, "Autoframerate not supported. Exiting...");
            return;
        }

        mSyncHelper.syncDisplayMode(activity.getWindow(), width, frameRate, force);
    }

    public void restoreOriginalState(Activity activity) {
        restoreOriginalState(activity, false);
    }

    private void restoreOriginalState(Activity activity, boolean force) {
        if (activity == null) {
            Log.e(TAG, "activity == null");
            return;
        }

        if (!isSupported()) {
            Log.d(TAG, "restoreOriginalState: autoframerate not enabled... exiting...");
            return;
        }

        Log.d(TAG, "Restoring original mode...");

        boolean result = mSyncHelper.restoreOriginalState(activity.getWindow(), force);

        Log.d(TAG, "Restore mode result: " + result);
    }

    public void setListener(AutoFrameRateListener listener) {
        mListener = listener;
        mSyncHelper.setListener(listener);
    }

    public boolean isFpsCorrectionEnabled() {
        return mIsFpsCorrectionEnabled;
    }

    public void setFpsCorrectionEnabled(boolean enabled) {
        mIsFpsCorrectionEnabled = enabled;
    }

    public void setDoubleRefreshRateEnabled(boolean enabled) {
        mSyncHelper.setDoubleRefreshRateEnabled(enabled);
    }

    public void setSkip24RateEnabled(boolean enabled) {
        mSyncHelper.setSkip24RateEnabled(enabled);
    }

    private void resetStats() {
        mSyncHelper.resetStats();
    }

    private float correctFrameRate(float frameRate) {
        if (mIsFpsCorrectionEnabled) {
            if (frameRate == 24f) {
                return 23.97f;
            } else if (frameRate == 30f) {
                return 29.97f;
            } else if (frameRate == 60f) {
                return 59.94f;
            }
        }

        return frameRate;
    }

    ///**
    // * UGOOS mode change fix. DEPRECATED!
    // */
    //private void applyModeChangeFix() {
    //    if (!isSupported()) {
    //        return;
    //    }
    //
    //    mSyncHelper.applyModeChangeFix(mActivity.getWindow());
    //}

    //private void resetState() {
    //    mSyncHelper.resetMode(mActivity.getWindow());
    //}

    private void setContext(Context activity) {
        mSyncHelper.setContext(activity);
    }
}
