package com.liskovsoft.smartyoutubetv2.common.prefs;

import android.annotation.SuppressLint;
import android.content.Context;

import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.smartyoutubetv2.common.prefs.common.DataChangeBase;

/**
 * Custom Home Row Composer: lets users pin Subscriptions, History ("Continue Watching"),
 * or Watch Later directly at the top of the Home screen with zero extra RAM when disabled.
 */
public final class HomeRowComposerData extends DataChangeBase {
    private static final String PREF_KEY = "home_row_composer_v1";

    @SuppressLint("StaticFieldLeak")
    private static HomeRowComposerData sInstance;
    private final AppPrefs mPrefs;

    private boolean mShowSubscriptionsRow;
    private boolean mShowHistoryRow;
    private boolean mShowWatchLaterRow;

    private HomeRowComposerData(Context context) {
        mPrefs = context != null ? AppPrefs.instance(context) : null;
        restoreData();
    }

    HomeRowComposerData() {
        mPrefs = null;
    }

    public static synchronized HomeRowComposerData instance(Context context) {
        if (sInstance == null) {
            sInstance = new HomeRowComposerData(context.getApplicationContext());
        }
        return sInstance;
    }

    public boolean isShowSubscriptionsRow() {
        return mShowSubscriptionsRow;
    }

    public void setShowSubscriptionsRow(boolean show) {
        mShowSubscriptionsRow = show;
        persistData();
    }

    public boolean isShowHistoryRow() {
        return mShowHistoryRow;
    }

    public void setShowHistoryRow(boolean show) {
        mShowHistoryRow = show;
        persistData();
    }

    public boolean isShowWatchLaterRow() {
        return mShowWatchLaterRow;
    }

    public void setShowWatchLaterRow(boolean show) {
        mShowWatchLaterRow = show;
        persistData();
    }

    public boolean hasAnyCustomHomeRow() {
        return mShowSubscriptionsRow || mShowHistoryRow || mShowWatchLaterRow;
    }

    private void restoreData() {
        if (mPrefs == null) {
            return;
        }
        String raw = mPrefs.getData(PREF_KEY);
        String[] split = Helpers.splitData(raw);
        mShowSubscriptionsRow = Helpers.parseBoolean(split, 0, false);
        mShowHistoryRow = Helpers.parseBoolean(split, 1, false);
        mShowWatchLaterRow = Helpers.parseBoolean(split, 2, false);
    }

    private void persistData() {
        if (mPrefs != null) {
            mPrefs.setData(PREF_KEY, Helpers.mergeData(
                    mShowSubscriptionsRow,
                    mShowHistoryRow,
                    mShowWatchLaterRow
            ));
        }
        onDataChange();
    }
}
