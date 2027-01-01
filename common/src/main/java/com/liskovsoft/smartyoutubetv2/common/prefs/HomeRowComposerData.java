package com.liskovsoft.smartyoutubetv2.common.prefs;

import android.annotation.SuppressLint;
import android.content.Context;

import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.smartyoutubetv2.common.prefs.common.DataChangeBase;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Custom Home Row Composer: lets users pin Subscriptions, History ("Continue Watching"),
 * Watch Later, and individual favorite channels directly onto the Home screen — and freely
 * reorder every Home row with Move Up / Move Down. Zero extra RAM when disabled.
 */
public final class HomeRowComposerData extends DataChangeBase {
    private static final String PREF_KEY = "home_row_composer_v1";
    private static final String ENTRY_SEP = "\u001E";
    private static final String FIELD_SEP = "\u001F";

    public static final String ROW_HISTORY = "history";
    public static final String ROW_SUBSCRIPTIONS = "subscriptions";
    public static final String ROW_WATCH_LATER = "watch_later";
    public static final String CHANNEL_PREFIX = "ch:";

    public static final class HomeRowSpec {
        public final String id;
        public final String channelId;
        public final String title;

        public HomeRowSpec(String id, String channelId, String title) {
            this.id = id;
            this.channelId = channelId;
            this.title = title;
        }

        public boolean isChannelRow() {
            return channelId != null && !channelId.isEmpty();
        }
    }

    @SuppressLint("StaticFieldLeak")
    private static HomeRowComposerData sInstance;
    private final AppPrefs mPrefs;

    private boolean mShowSubscriptionsRow;
    private boolean mShowHistoryRow;
    private boolean mShowWatchLaterRow;
    private final List<HomeRowSpec> mOrderedRows = new ArrayList<>();

    private HomeRowComposerData(Context context) {
        mPrefs = context != null ? AppPrefs.instance(context) : null;
        restoreData();
    }

    HomeRowComposerData() {
        mPrefs = null;
        ensureDefaultOrder();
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
        syncBuiltInRow(ROW_SUBSCRIPTIONS, show);
        persistData();
    }

    public boolean isShowHistoryRow() {
        return mShowHistoryRow;
    }

    public void setShowHistoryRow(boolean show) {
        mShowHistoryRow = show;
        syncBuiltInRow(ROW_HISTORY, show);
        persistData();
    }

    public boolean isShowWatchLaterRow() {
        return mShowWatchLaterRow;
    }

    public void setShowWatchLaterRow(boolean show) {
        mShowWatchLaterRow = show;
        syncBuiltInRow(ROW_WATCH_LATER, show);
        persistData();
    }

    public boolean pinChannelRow(String channelId, String channelTitle) {
        if (channelId == null || channelId.trim().isEmpty()) {
            return false;
        }
        String cleanId = channelId.trim();
        String id = CHANNEL_PREFIX + cleanId;
        for (int i = 0; i < mOrderedRows.size(); i++) {
            if (id.equals(mOrderedRows.get(i).id)) {
                return false;
            }
        }
        String safeTitle = (channelTitle != null && !channelTitle.trim().isEmpty())
                ? channelTitle.trim().replace(ENTRY_SEP, " ").replace(FIELD_SEP, " ")
                : cleanId;
        mOrderedRows.add(new HomeRowSpec(id, cleanId, safeTitle));
        persistData();
        return true;
    }

    public boolean unpinChannelRow(String channelId) {
        if (channelId == null || channelId.isEmpty()) {
            return false;
        }
        String id = CHANNEL_PREFIX + channelId.trim();
        for (int i = 0; i < mOrderedRows.size(); i++) {
            if (id.equals(mOrderedRows.get(i).id)) {
                mOrderedRows.remove(i);
                persistData();
                return true;
            }
        }
        return false;
    }

    public boolean isChannelPinned(String channelId) {
        if (channelId == null || channelId.isEmpty()) {
            return false;
        }
        String id = CHANNEL_PREFIX + channelId.trim();
        for (int i = 0; i < mOrderedRows.size(); i++) {
            if (id.equals(mOrderedRows.get(i).id)) {
                return true;
            }
        }
        return false;
    }

    public List<HomeRowSpec> getActiveOrderedRows() {
        List<HomeRowSpec> active = new ArrayList<>(mOrderedRows.size());
        for (int i = 0; i < mOrderedRows.size(); i++) {
            HomeRowSpec spec = mOrderedRows.get(i);
            if (isRowActive(spec)) {
                active.add(spec);
            }
        }
        return Collections.unmodifiableList(active);
    }

    public boolean moveRowUp(String rowId) {
        int idx = indexOfRow(rowId);
        if (idx <= 0) {
            return false;
        }
        // Swap with previous active row so UI Move Up always shifts visibly by 1 slot.
        int prev = idx - 1;
        while (prev >= 0 && !isRowActive(mOrderedRows.get(prev))) {
            prev--;
        }
        if (prev < 0) {
            return false;
        }
        HomeRowSpec tmp = mOrderedRows.get(prev);
        mOrderedRows.set(prev, mOrderedRows.get(idx));
        mOrderedRows.set(idx, tmp);
        persistData();
        return true;
    }

    public boolean moveRowDown(String rowId) {
        int idx = indexOfRow(rowId);
        if (idx < 0 || idx >= mOrderedRows.size() - 1) {
            return false;
        }
        int next = idx + 1;
        while (next < mOrderedRows.size() && !isRowActive(mOrderedRows.get(next))) {
            next++;
        }
        if (next >= mOrderedRows.size()) {
            return false;
        }
        HomeRowSpec tmp = mOrderedRows.get(next);
        mOrderedRows.set(next, mOrderedRows.get(idx));
        mOrderedRows.set(idx, tmp);
        persistData();
        return true;
    }

    public boolean hasAnyCustomHomeRow() {
        return !getActiveOrderedRows().isEmpty();
    }

    private boolean isRowActive(HomeRowSpec spec) {
        if (spec == null) return false;
        if (ROW_HISTORY.equals(spec.id)) return mShowHistoryRow;
        if (ROW_SUBSCRIPTIONS.equals(spec.id)) return mShowSubscriptionsRow;
        if (ROW_WATCH_LATER.equals(spec.id)) return mShowWatchLaterRow;
        return spec.isChannelRow();
    }

    private int indexOfRow(String rowId) {
        if (rowId == null) return -1;
        for (int i = 0; i < mOrderedRows.size(); i++) {
            if (rowId.equals(mOrderedRows.get(i).id)) {
                return i;
            }
        }
        return -1;
    }

    private void syncBuiltInRow(String rowId, boolean enabled) {
        if (enabled && indexOfRow(rowId) < 0) {
            mOrderedRows.add(new HomeRowSpec(rowId, null, rowId));
        }
    }

    private void ensureDefaultOrder() {
        if (indexOfRow(ROW_HISTORY) < 0) {
            mOrderedRows.add(new HomeRowSpec(ROW_HISTORY, null, ROW_HISTORY));
        }
        if (indexOfRow(ROW_SUBSCRIPTIONS) < 0) {
            mOrderedRows.add(new HomeRowSpec(ROW_SUBSCRIPTIONS, null, ROW_SUBSCRIPTIONS));
        }
        if (indexOfRow(ROW_WATCH_LATER) < 0) {
            mOrderedRows.add(new HomeRowSpec(ROW_WATCH_LATER, null, ROW_WATCH_LATER));
        }
    }

    private String encodeOrderedRows() {
        StringBuilder sb = new StringBuilder(128);
        for (int i = 0; i < mOrderedRows.size(); i++) {
            HomeRowSpec spec = mOrderedRows.get(i);
            if (i > 0) sb.append(ENTRY_SEP);
            sb.append(spec.id);
            if (spec.isChannelRow()) {
                sb.append(FIELD_SEP).append(spec.title != null ? spec.title : spec.channelId);
            }
        }
        return sb.toString();
    }

    private void decodeOrderedRows(String encoded) {
        mOrderedRows.clear();
        if (encoded != null && !encoded.isEmpty()) {
            String[] entries = encoded.split(ENTRY_SEP);
            for (String entry : entries) {
                if (entry == null || entry.isEmpty()) continue;
                int sep = entry.indexOf(FIELD_SEP);
                String id = sep >= 0 ? entry.substring(0, sep) : entry;
                String title = sep >= 0 ? entry.substring(sep + 1) : id;
                if (indexOfRow(id) >= 0) continue;
                if (id.startsWith(CHANNEL_PREFIX) && id.length() > CHANNEL_PREFIX.length()) {
                    String chId = id.substring(CHANNEL_PREFIX.length());
                    mOrderedRows.add(new HomeRowSpec(id, chId, title));
                } else if (ROW_HISTORY.equals(id) || ROW_SUBSCRIPTIONS.equals(id) || ROW_WATCH_LATER.equals(id)) {
                    mOrderedRows.add(new HomeRowSpec(id, null, id));
                }
            }
        }
        ensureDefaultOrder();
    }

    private void restoreData() {
        if (mPrefs == null) {
            ensureDefaultOrder();
            return;
        }
        String raw = mPrefs.getData(PREF_KEY);
        String[] split = Helpers.splitData(raw);
        mShowSubscriptionsRow = Helpers.parseBoolean(split, 0, false);
        mShowHistoryRow = Helpers.parseBoolean(split, 1, false);
        mShowWatchLaterRow = Helpers.parseBoolean(split, 2, false);
        decodeOrderedRows(Helpers.parseStr(split, 3, ""));
    }

    private void persistData() {
        if (mPrefs != null) {
            mPrefs.setData(PREF_KEY, Helpers.mergeData(
                    mShowSubscriptionsRow,
                    mShowHistoryRow,
                    mShowWatchLaterRow,
                    encodeOrderedRows()
            ));
        }
        onDataChange();
    }
}
