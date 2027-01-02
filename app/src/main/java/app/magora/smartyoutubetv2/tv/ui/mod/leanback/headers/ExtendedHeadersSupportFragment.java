package app.magora.smartyoutubetv2.tv.ui.mod.leanback.headers;

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.View.OnLayoutChangeListener;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.leanback.app.HeadersSupportFragment;
import androidx.leanback.widget.BaseGridView;
import androidx.leanback.widget.ItemBridgeAdapter;
import androidx.leanback.widget.Row;
import androidx.leanback.widget.RowHeaderPresenter;
import androidx.leanback.widget.VerticalGridView;
import app.magora.sharedutils.helpers.Helpers;
import app.magora.sharedutils.helpers.KeyHelpers;

public class ExtendedHeadersSupportFragment extends HeadersSupportFragment {
    public interface OnHeaderLongPressedListener {
        /**
         * Called when a header item has been long pressed.
         *
         * @param viewHolder Row ViewHolder object corresponding to the selected Header.
         * @param row Row object corresponding to the selected Header.
         */
        void onHeaderLongPressed(RowHeaderPresenter.ViewHolder viewHolder, Row row);
    }

    private OnHeaderLongPressedListener mOnHeaderLongPressedListener;
    private int mHeaderTopPaddingPx = -1;

    public ExtendedHeadersSupportFragment() {
        Helpers.setField(this, "mAdapterListener", mCustomAdapterListener);
    }

    public void setOnHeaderLongPressedListener(OnHeaderLongPressedListener listener) {
        mOnHeaderLongPressedListener = listener;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        applyStationaryRailLayout(mHeaderTopPaddingPx);
    }

    @Override
    public void setAlignment(int windowAlignOffsetTop) {
        mHeaderTopPaddingPx = windowAlignOffsetTop;
        applyStationaryRailLayout(windowAlignOffsetTop);
    }

    /**
     * Places the left rail VerticalGridView physically below the top action orbs via topMargin
     * (with paddingTop = 0) so FOCUS_SCROLL_ITEM keeps items stationary when they fit, scrolls
     * smoothly down on overflow, and always scrolls back up to reveal Start/Entdecken cleanly.
     */
    @SuppressLint("RestrictedApi")
    private void applyStationaryRailLayout(int windowAlignOffsetTop) {
        VerticalGridView gridView = getVerticalGridView();
        if (gridView == null) {
            return;
        }
        float d = gridView.getResources().getDisplayMetrics().density;
        int defaultTop = Math.round(108f * d);
        int topMargin = windowAlignOffsetTop > 0 ? Math.min(windowAlignOffsetTop, defaultTop) : defaultTop;
        int bottomPad = Math.round(18f * d);

        View root = getView();
        if (root != null && root.getContext() != null) {
            int railBg = app.magora.smartyoutubetv2.common.prefs.CardStyleData
                    .instance(root.getContext()).getTokens().surface1;
            root.setBackgroundColor(railBg);
        }

        android.view.ViewGroup.LayoutParams lp = gridView.getLayoutParams();
        if (lp instanceof android.view.ViewGroup.MarginLayoutParams) {
            android.view.ViewGroup.MarginLayoutParams mlp = (android.view.ViewGroup.MarginLayoutParams) lp;
            if (mlp.topMargin != topMargin) {
                mlp.topMargin = topMargin;
                gridView.setLayoutParams(mlp);
            }
        }
        gridView.setPadding(
                gridView.getPaddingLeft(),
                0,
                gridView.getPaddingRight(),
                bottomPad);
        gridView.setClipToPadding(false);
        gridView.setFocusScrollStrategy(BaseGridView.FOCUS_SCROLL_ITEM);
        gridView.setWindowAlignment(BaseGridView.WINDOW_ALIGN_BOTH_EDGE);
        gridView.setWindowAlignmentOffset(0);
        gridView.setWindowAlignmentOffsetPercent(BaseGridView.WINDOW_ALIGN_OFFSET_PERCENT_DISABLED);
        gridView.setItemAlignmentOffset(0);
        gridView.setItemAlignmentOffsetPercent(BaseGridView.ITEM_ALIGN_OFFSET_PERCENT_DISABLED);
    }

    private final ItemBridgeAdapter.AdapterListener mCustomAdapterListener =
            new ItemBridgeAdapter.AdapterListener() {
                @Override
                public void onCreate(final ItemBridgeAdapter.ViewHolder viewHolder) {
                    ItemBridgeAdapter.Wrapper wrapper = (ItemBridgeAdapter.Wrapper) Helpers.getField(ExtendedHeadersSupportFragment.this, "mWrapper");
                    OnLayoutChangeListener layoutChangeListener = (OnLayoutChangeListener) Helpers.getField(ExtendedHeadersSupportFragment.this, "sLayoutChangeListener");

                    View headerView = viewHolder.getViewHolder().view;
                    headerView.setOnClickListener(v -> {
                        OnHeaderClickedListener onHeaderClickedListener =
                                (OnHeaderClickedListener) Helpers.getField(ExtendedHeadersSupportFragment.this, "mOnHeaderClickedListener");
                        if (onHeaderClickedListener != null) {
                            onHeaderClickedListener.onHeaderClicked(
                                    (RowHeaderPresenter.ViewHolder) viewHolder.getViewHolder(),
                                    (Row) viewHolder.getItem());
                        }
                    });

                    // NEW CODE
                    headerView.setOnLongClickListener(v -> {
                        if (mOnHeaderLongPressedListener != null) {
                            mOnHeaderLongPressedListener.onHeaderLongPressed(
                                    (RowHeaderPresenter.ViewHolder) viewHolder.getViewHolder(),
                                    (Row) viewHolder.getItem());
                            return true; // don't provoke single click event
                        }

                        return false; // work as usual
                    });

                    // NEW CODE
                    headerView.setOnKeyListener((v, keyCode, event) -> {
                        if (mOnHeaderLongPressedListener != null) {
                            if (KeyHelpers.isMenuKey(keyCode)) {
                                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                                    mOnHeaderLongPressedListener.onHeaderLongPressed(
                                            (RowHeaderPresenter.ViewHolder) viewHolder.getViewHolder(),
                                            (Row) viewHolder.getItem());
                                }
                            }
                        }

                        return false; // enable navigation events
                    });

                    if (wrapper != null) {
                        viewHolder.itemView.addOnLayoutChangeListener(layoutChangeListener);
                    } else {
                        headerView.addOnLayoutChangeListener(layoutChangeListener);
                    }
                }

            };
}
