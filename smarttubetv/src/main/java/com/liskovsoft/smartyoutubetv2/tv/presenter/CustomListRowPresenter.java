package com.liskovsoft.smartyoutubetv2.tv.presenter;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;
import androidx.leanback.widget.ListRowPresenter;
import androidx.leanback.widget.RowPresenter;
import androidx.recyclerview.widget.RecyclerView;
import com.liskovsoft.smartyoutubetv2.tv.util.ViewUtil;

public class CustomListRowPresenter extends ListRowPresenter {
    private static final int LOW_RAM_CARD_POOL_SIZE = 8;
    private static final int HIGH_RAM_CARD_POOL_SIZE = 24;
    private final RecyclerView.RecycledViewPool mSharedPool = new RecyclerView.RecycledViewPool();
    private boolean mPoolSized;

    public CustomListRowPresenter() {
        super(ViewUtil.FOCUS_ZOOM_FACTOR, ViewUtil.FOCUS_DIMMER_ENABLED);
        setSelectEffectEnabled(ViewUtil.ROW_SELECT_EFFECT_ENABLED);
    }

    @Override
    protected void initializeRowViewHolder(RowPresenter.ViewHolder holder) {
        super.initializeRowViewHolder(holder);
        if (holder instanceof ListRowPresenter.ViewHolder) {
            if (!mPoolSized) {
                mPoolSized = true;
                Context ctx = holder.view.getContext();
                ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
                boolean lowRam = am != null && Build.VERSION.SDK_INT >= 19 && am.isLowRamDevice();
                mSharedPool.setMaxRecycledViews(0, lowRam ? LOW_RAM_CARD_POOL_SIZE : HIGH_RAM_CARD_POOL_SIZE);
            }
            // Share one RecycledViewPool across all horizontal Browse rows to eliminate ViewHolder
            // inflation stalls when scrolling vertically between rows.
            ((ListRowPresenter.ViewHolder) holder).getGridView().setRecycledViewPool(mSharedPool);
        }
    }
}
