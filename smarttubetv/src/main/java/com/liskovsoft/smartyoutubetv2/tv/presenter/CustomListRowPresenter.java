package com.liskovsoft.smartyoutubetv2.tv.presenter;

import androidx.leanback.widget.ListRowPresenter;
import androidx.leanback.widget.RowPresenter;
import androidx.recyclerview.widget.RecyclerView;
import com.liskovsoft.smartyoutubetv2.tv.util.ViewUtil;

public class CustomListRowPresenter extends ListRowPresenter {
    private static final int SHARED_CARD_POOL_SIZE = 24;
    private final RecyclerView.RecycledViewPool mSharedPool = new RecyclerView.RecycledViewPool();

    public CustomListRowPresenter() {
        super(ViewUtil.FOCUS_ZOOM_FACTOR, ViewUtil.FOCUS_DIMMER_ENABLED);
        setSelectEffectEnabled(ViewUtil.ROW_SELECT_EFFECT_ENABLED);
        mSharedPool.setMaxRecycledViews(0, SHARED_CARD_POOL_SIZE);
    }

    @Override
    protected void initializeRowViewHolder(RowPresenter.ViewHolder holder) {
        super.initializeRowViewHolder(holder);
        if (holder instanceof ListRowPresenter.ViewHolder) {
            // Share one RecycledViewPool across all horizontal Browse rows to eliminate ViewHolder
            // inflation stalls when scrolling vertically between rows.
            ((ListRowPresenter.ViewHolder) holder).getGridView().setRecycledViewPool(mSharedPool);
        }
    }
}
