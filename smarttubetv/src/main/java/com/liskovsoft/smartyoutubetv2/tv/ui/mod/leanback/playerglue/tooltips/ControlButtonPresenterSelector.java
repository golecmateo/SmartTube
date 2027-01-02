/*
 * Copyright (C) 2014 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 */
package com.liskovsoft.smartyoutubetv2.tv.ui.mod.leanback.playerglue.tooltips;

import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.leanback.R;
import androidx.leanback.widget.Action;
import androidx.leanback.widget.PlaybackControlsRow;
import androidx.leanback.widget.Presenter;
import androidx.leanback.widget.PresenterSelector;
import com.liskovsoft.smartyoutubetv2.tv.ui.playback.actions.PaddingAction;

/**
 * Displays primary and secondary controls for a {@link PlaybackControlsRow}.
 *
 * Binds to items of type {@link Action}.
 */
public class ControlButtonPresenterSelector extends PresenterSelector {
    private final ControlButtonPresenter mPrimaryPresenter =
            new ControlButtonPresenter(R.layout.lb_control_button_primary);
    private final ControlButtonPresenter mSecondaryPresenter =
            new ControlButtonPresenter(R.layout.lb_control_button_secondary);
    private final Presenter[] mPresenters = new Presenter[]{mPrimaryPresenter};

    public ControlButtonPresenterSelector(boolean tooltipsEnabled) {
        mPrimaryPresenter.tooltipsEnabled = mSecondaryPresenter.tooltipsEnabled = tooltipsEnabled;
    }

    /**
     * Returns the presenter for primary controls.
     */
    public Presenter getPrimaryPresenter() {
        return mPrimaryPresenter;
    }

    /**
     * Returns the presenter for secondary controls.
     */
    public Presenter getSecondaryPresenter() {
        return mSecondaryPresenter;
    }

    /**
     * Always returns the presenter for primary controls.
     */
    @Override
    public Presenter getPresenter(Object item) {
        return mPrimaryPresenter;
    }

    @Override
    public Presenter[] getPresenters() {
        return mPresenters;
    }

    static class ActionViewHolder extends Presenter.ViewHolder {
        ImageView mIcon;
        TextView mLabel;
        View mFocusableView;
        boolean mIsPillMode;

        public ActionViewHolder(View view, ImageView icon, TextView label, View focusable) {
            super(view);
            mIcon = icon;
            mLabel = label;
            mFocusableView = focusable;
        }
    }

    public static class ControlButtonPresenter extends Presenter {
        private int mLayoutResourceId;
        private boolean tooltipsEnabled;

        ControlButtonPresenter(int layoutResourceId) {
            mLayoutResourceId = layoutResourceId;
        }

        @Override
        public ViewHolder onCreateViewHolder(ViewGroup parent) {
            android.content.Context ctx = parent.getContext();
            float d = ctx.getResources().getDisplayMetrics().density;
            int btnHeight = Math.round(42f * d);
            int iconSize = Math.round(24f * d);

            android.widget.LinearLayout pill = new android.widget.LinearLayout(ctx);
            pill.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            pill.setGravity(android.view.Gravity.CENTER);
            pill.setFocusable(true);
            pill.setFocusableInTouchMode(false);
            pill.setClickable(true);
            pill.setMinimumWidth(btnHeight);
            pill.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, btnHeight));
            pill.setBackground(com.liskovsoft.smartyoutubetv2.tv.util.UiStyleHelper.createPlayerButtonHaloDrawable(ctx));

            ImageView icon = new ImageView(ctx);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            android.widget.LinearLayout.LayoutParams iconLp =
                    new android.widget.LinearLayout.LayoutParams(iconSize, iconSize);
            pill.addView(icon, iconLp);

            TextView label = new TextView(ctx);
            label.setTextColor(0xFFF2F4F8);
            label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12.5f);
            label.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
            label.setShadowLayer(2f, 0f, 1f, 0xAA000000);
            label.setSingleLine(true);
            label.setVisibility(View.GONE);
            android.widget.LinearLayout.LayoutParams labelLp = new android.widget.LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            labelLp.setMarginStart(Math.round(6f * d));
            pill.addView(label, labelLp);

            return new ActionViewHolder(pill, icon, label, pill);
        }

        // Used inside: com.liskovsoft.smartyoutubetv2.tv.ui.mod.leanback.playerglue.tweaks.ControlBarPresenter.ViewHolder.bindControlToAction()
        // Restore focus: com.liskovsoft.smartyoutubetv2.tv.ui.mod.leanback.playerglue.tweaks.ControlBar.onRequestFocusInDescendants()
        @Override
        public void onBindViewHolder(ViewHolder viewHolder, Object item) {
            Action action = (Action) item;
            ActionViewHolder vh = (ActionViewHolder) viewHolder;
            android.content.Context ctx = vh.view.getContext();
            float d = ctx.getResources().getDisplayMetrics().density;

            vh.mIcon.setImageDrawable(action.getIcon());
            int pad = (action instanceof PaddingAction) ? ((PaddingAction) action).getPadding() : 0;
            vh.mIcon.setPadding(pad, pad, pad, pad);

            CharSequence badge = action.getLabel2();
            boolean hasInlineBadge = !TextUtils.isEmpty(badge)
                    && !TextUtils.equals(badge, action.getLabel1())
                    && badge.length() <= 16;

            if (action.getIcon() == null) {
                vh.mIcon.setVisibility(View.GONE);
                vh.mLabel.setVisibility(View.VISIBLE);
                vh.mLabel.setText(action.getLabel1());
            } else {
                vh.mIcon.setVisibility(View.VISIBLE);
                if (hasInlineBadge) {
                    vh.mLabel.setVisibility(View.VISIBLE);
                    vh.mLabel.setText(badge);
                } else {
                    vh.mLabel.setVisibility(View.GONE);
                    vh.mLabel.setText(null);
                }
            }

            if (hasInlineBadge != vh.mIsPillMode) {
                vh.mIsPillMode = hasInlineBadge;
                if (hasInlineBadge) {
                    int hPad = Math.round(12f * d);
                    vh.mFocusableView.setPadding(hPad, 0, hPad, 0);
                    vh.mFocusableView.setBackground(
                            com.liskovsoft.smartyoutubetv2.tv.util.UiStyleHelper.createPlayerPillDrawable(ctx));
                } else {
                    vh.mFocusableView.setPadding(0, 0, 0, 0);
                    vh.mFocusableView.setBackground(
                            com.liskovsoft.smartyoutubetv2.tv.util.UiStyleHelper.createPlayerButtonHaloDrawable(ctx));
                }
            }

            CharSequence contentDescription = !TextUtils.isEmpty(action.getLabel1())
                    ? action.getLabel1() : action.getLabel2();
            if (!TextUtils.equals(vh.mFocusableView.getContentDescription(), contentDescription)) {
                vh.mFocusableView.setContentDescription(contentDescription);
                vh.mFocusableView.sendAccessibilityEvent(
                        AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED);

                // MOD: enable control tooltips
                if (tooltipsEnabled) {
                    TooltipCompatHandler.setTooltipText(vh.mFocusableView, action.getLabel1());
                }
            }
        }

        @Override
        public void onUnbindViewHolder(ViewHolder viewHolder) {
            ActionViewHolder vh = (ActionViewHolder) viewHolder;
            vh.mIcon.setImageDrawable(null);
            if (vh.mLabel != null) {
                vh.mLabel.setText(null);
            }
            vh.mFocusableView.setContentDescription(null);
        }

        @Override
        public void setOnClickListener(ViewHolder viewHolder,
                                       View.OnClickListener listener) {
            ((ActionViewHolder) viewHolder).mFocusableView.setOnClickListener(listener);
        }

        public void setOnLongClickListener(ViewHolder viewHolder,
                                       View.OnLongClickListener listener) {
            ((ActionViewHolder) viewHolder).mFocusableView.setOnLongClickListener(listener);
        }
    }
}
