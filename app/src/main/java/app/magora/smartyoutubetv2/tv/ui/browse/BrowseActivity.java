package app.magora.smartyoutubetv2.tv.ui.browse;

import android.app.ActivityManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;

import com.bumptech.glide.Glide;
import com.google.android.exoplayer2.mediacodec.MediaCodecUtil;
import com.google.android.exoplayer2.util.MimeTypes;
import app.magora.sharedutils.helpers.MessageHelpers;
import app.magora.smartyoutubetv2.common.app.presenters.BrowsePresenter;
import app.magora.smartyoutubetv2.common.app.views.PlaybackView;
import app.magora.smartyoutubetv2.common.prefs.MainUIData;
import app.magora.smartyoutubetv2.tv.R;
import app.magora.smartyoutubetv2.tv.ui.common.LeanbackActivity;
import app.magora.smartyoutubetv2.tv.ui.widgets.flatcard.FlatVideoCardView;

public class BrowseActivity extends LeanbackActivity {
    private static final String TAG = BrowseActivity.class.getSimpleName();
    private static final long BALLISTIC_SCROLL_RESUME_DELAY_MS = 140L;
    private static volatile boolean sCodecCacheWarmed;
    private final Handler mScrollGlideHandler = new Handler(Looper.getMainLooper());
    private boolean mGlidePausedForBallisticScroll;
    private final Runnable mResumeGlideRunnable = () -> {
        if (mGlidePausedForBallisticScroll && !isFinishing() && !isDestroyed()) {
            mGlidePausedForBallisticScroll = false;
            Glide.with(this).resumeRequests();
        }
    };

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            setContentView(R.layout.fragment_main);
        } catch (NoClassDefFoundError e) {
            // Failed resolution of: Landroidx/lifecycle/ViewTreeLifecycleOwner;
            MessageHelpers.showMessage(this, e.getMessage());
        }
        warmMediaCodecCacheOnce();
    }

    private static void warmMediaCodecCacheOnce() {
        if (sCodecCacheWarmed) {
            return;
        }
        sCodecCacheWarmed = true;
        // Run post-Frame-1 off the UI thread so first video click skips the 50-150ms MediaCodecList Binder storm.
        Looper.myQueue().addIdleHandler(() -> {
            Thread t = new Thread(() -> {
                String[] mimes = new String[] {
                        MimeTypes.VIDEO_H264,
                        MimeTypes.VIDEO_VP9,
                        MimeTypes.VIDEO_AV1,
                        MimeTypes.AUDIO_OPUS,
                        MimeTypes.AUDIO_AAC
                };
                for (String mime : mimes) {
                    try {
                        MediaCodecUtil.getDecoderInfos(mime, false, false);
                    } catch (Throwable ignored) {
                    }
                }
            }, "codec-warmup");
            t.setPriority(Thread.MIN_PRIORITY);
            t.start();
            return false;
        });
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int keyCode = event.getKeyCode();
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP
                || keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                || keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            int action = event.getAction();
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() >= 2) {
                mScrollGlideHandler.removeCallbacks(mResumeGlideRunnable);
                if (!mGlidePausedForBallisticScroll) {
                    mGlidePausedForBallisticScroll = true;
                    Glide.with(this).pauseRequests();
                }
            } else if (action == KeyEvent.ACTION_UP && mGlidePausedForBallisticScroll) {
                mScrollGlideHandler.removeCallbacks(mResumeGlideRunnable);
                mScrollGlideHandler.postDelayed(mResumeGlideRunnable, BALLISTIC_SCROLL_RESUME_DELAY_MS);
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void onStart() {
        super.onStart();
        mScrollGlideHandler.removeCallbacks(mResumeGlideRunnable);
        mGlidePausedForBallisticScroll = false;
        Glide.with(this).resumeRequests();
    }

    @Override
    protected void onStop() {
        mScrollGlideHandler.removeCallbacks(mResumeGlideRunnable);
        mGlidePausedForBallisticScroll = false;
        // First-frame priority gate: pause background thumbnail fetches while Browse is hidden.
        Glide.with(this).pauseAllRequests();
        super.onStop();

        // Low-RAM Activities == 1 shedding with 0-reload Back: snapshot BrowsePresenter's stripped
        // VideoGroup list + focused item (~150 KB) before destroying the hidden View tree (-20 MB PSS).
        if (!isFinishing() && getViewManager().getTopView() == PlaybackView.class) {
            ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (am != null && Build.VERSION.SDK_INT >= 19 && am.isLowRamDevice()) {
                FlatVideoCardView.clearTextLayoutCache();
                app.magora.smartyoutubetv2.tv.ui.widgets.flatcard.ThumbBitmapRing.clear();
                BrowsePresenter.instance(this).captureBackSnapshot();
                finishReally();
            }
        }
    }

    @Override
    public void onBackPressed() {
        androidx.fragment.app.Fragment f = getSupportFragmentManager().findFragmentById(R.id.main_frame);
        if (f instanceof BrowseFragment && !((BrowseFragment) f).isShowingHeaders()) {
            if (BrowsePresenter.instance(this).returnFromSettingsIfActive()) {
                return;
            }
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        mScrollGlideHandler.removeCallbacks(mResumeGlideRunnable);
        super.onDestroy();
    }

    @Override
    protected void initTheme() {
        int browseThemeResId = MainUIData.instance(this).getColorScheme().browseThemeResId;
        if (browseThemeResId > 0) {
            setTheme(browseThemeResId);
        }
    }
}
