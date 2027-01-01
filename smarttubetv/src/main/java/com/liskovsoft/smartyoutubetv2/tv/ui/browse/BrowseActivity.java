package com.liskovsoft.smartyoutubetv2.tv.ui.browse;

import android.app.ActivityManager;
import android.os.Build;
import android.os.Bundle;

import com.bumptech.glide.Glide;
import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.smartyoutubetv2.common.app.views.PlaybackView;
import com.liskovsoft.smartyoutubetv2.common.prefs.MainUIData;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.ui.common.LeanbackActivity;

public class BrowseActivity extends LeanbackActivity {
    private static final String TAG = BrowseActivity.class.getSimpleName();

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            setContentView(R.layout.fragment_main);
        } catch (NoClassDefFoundError e) {
            // Failed resolution of: Landroidx/lifecycle/ViewTreeLifecycleOwner;
            MessageHelpers.showMessage(this, e.getMessage());
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        Glide.with(this).resumeRequests();
    }

    @Override
    protected void onStop() {
        // First-frame priority gate: pause background thumbnail fetches while Browse is hidden.
        Glide.with(this).pauseAllRequests();
        super.onStop();

        // Low-RAM single-activity memory shedding: when fullscreen PlaybackActivity takes over on a
        // low-RAM TV, destroy hidden BrowseActivity so its ViewRootImpl, View tree, and HWUI/GL
        // surfaces are reclaimed during playback. Pressing Back recreates it via ViewManager.
        if (!isFinishing() && getViewManager().getTopView() == PlaybackView.class) {
            ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (am != null && Build.VERSION.SDK_INT >= 19 && am.isLowRamDevice()) {
                finishReally();
            }
        }
    }

    @Override
    protected void initTheme() {
        int browseThemeResId = MainUIData.instance(this).getColorScheme().browseThemeResId;
        if (browseThemeResId > 0) {
            setTheme(browseThemeResId);
        }
    }
}
