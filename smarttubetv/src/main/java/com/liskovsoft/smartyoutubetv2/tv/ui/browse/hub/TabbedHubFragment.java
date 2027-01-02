package com.liskovsoft.smartyoutubetv2.tv.ui.browse.hub;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.leanback.app.BrowseSupportFragment;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.BrowseSection;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.VideoGroup;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter;
import com.liskovsoft.smartyoutubetv2.common.prefs.CardStyleData;
import com.liskovsoft.smartyoutubetv2.common.prefs.ThemeTokens;
import com.liskovsoft.smartyoutubetv2.tv.ui.browse.interfaces.VideoSection;
import com.liskovsoft.smartyoutubetv2.tv.ui.browse.video.MultiVideoGridFragment;
import com.liskovsoft.smartyoutubetv2.tv.ui.browse.video.ShortsGridFragment;
import com.liskovsoft.smartyoutubetv2.tv.ui.browse.video.VideoGridFragment;
import com.liskovsoft.smartyoutubetv2.tv.ui.browse.video.VideoRowsFragment;

import java.util.ArrayList;
import java.util.List;

/**
 * Lightweight tabbed hub container for grouped navigation sections (Discover & My Library).
 * Renders a horizontal pill-chip bar across the top and hosts the active sub-section's native
 * VideoGridFragment / VideoRowsFragment / ShortsGridFragment / MultiVideoGridFragment underneath.
 */
public class TabbedHubFragment extends Fragment
        implements VideoSection, BrowseSupportFragment.MainFragmentAdapterProvider {
    private static final String ARG_HUB_ID = "arg_hub_id";
    private static final int CONTENT_CONTAINER_ID = View.generateViewId();

    private final BrowseSupportFragment.MainFragmentAdapter<TabbedHubFragment> mMainFragmentAdapter =
            new BrowseSupportFragment.MainFragmentAdapter<>(this);

    private int mHubId;
    private List<BrowseSection> mTabs = new ArrayList<>();
    private int mActiveSubId = -1;
    private int mActiveChildType = -1;
    private Fragment mChildFragment;
    private LinearLayout mTabStrip;
    private final List<TextView> mTabViews = new ArrayList<>();
    private final List<VideoGroup> mPendingGroups = new ArrayList<>();
    private Video mPendingSelectVideo;
    private int mPendingPosition = -1;

    public static TabbedHubFragment newInstance(int hubId) {
        TabbedHubFragment f = new TabbedHubFragment();
        Bundle args = new Bundle(1);
        args.putInt(ARG_HUB_ID, hubId);
        f.setArguments(args);
        return f;
    }

    @Override
    public BrowseSupportFragment.MainFragmentAdapter<TabbedHubFragment> getMainFragmentAdapter() {
        return mMainFragmentAdapter;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mHubId = getArguments() != null ? getArguments().getInt(ARG_HUB_ID, BrowseSection.ID_LIBRARY) : BrowseSection.ID_LIBRARY;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        Context ctx = requireContext();
        float d = ctx.getResources().getDisplayMetrics().density;
        ThemeTokens tokens = CardStyleData.instance(ctx).getTokens();

        BrowsePresenter presenter = BrowsePresenter.instance(ctx);
        mTabs = presenter.getHubSubSections(mHubId);
        mActiveSubId = presenter.getActiveHubSubSectionId(mHubId);

        FrameLayout root = new FrameLayout(ctx);
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Child video fragment container positioned below the tab chip strip.
        FrameLayout contentContainer = new FrameLayout(ctx);
        contentContainer.setId(CONTENT_CONTAINER_ID);
        FrameLayout.LayoutParams contentLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        contentContainer.setLayoutParams(contentLp);
        contentContainer.setPadding(0, Math.round(56f * d), 0, 0);
        contentContainer.setClipToPadding(false);
        root.addView(contentContainer);

        // Horizontal pill tab strip tucked cleanly right underneath the top title bar.
        HorizontalScrollView scroll = new HorizontalScrollView(ctx);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.setClipChildren(false);
        scroll.setFocusable(false);
        FrameLayout.LayoutParams scrollLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scrollLp.topMargin = Math.round(86f * d);
        scrollLp.setMarginStart(Math.round(48f * d));
        scrollLp.setMarginEnd(Math.round(32f * d));
        scroll.setLayoutParams(scrollLp);

        mTabStrip = new LinearLayout(ctx);
        mTabStrip.setOrientation(LinearLayout.HORIZONTAL);
        mTabStrip.setGravity(Gravity.CENTER_VERTICAL);
        mTabStrip.setClipToPadding(false);
        mTabStrip.setClipChildren(false);
        mTabStrip.setPadding(Math.round(2f * d), Math.round(4f * d), Math.round(12f * d), Math.round(4f * d));
        scroll.addView(mTabStrip, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll);

        buildTabChips(ctx, d, tokens);
        mountChildForSubSection(findSubSection(mActiveSubId));

        if (mMainFragmentAdapter.getFragmentHost() != null) {
            mMainFragmentAdapter.getFragmentHost().notifyDataReady(mMainFragmentAdapter);
        }

        return root;
    }

    private void buildTabChips(Context ctx, float d, ThemeTokens tokens) {
        mTabStrip.removeAllViews();
        mTabViews.clear();

        int hPad = Math.round(16f * d);
        int vPad = Math.round(7f * d);
        int gap = Math.round(10f * d);

        for (int i = 0; i < mTabs.size(); i++) {
            final BrowseSection sub = mTabs.get(i);
            TextView chip = new TextView(ctx);
            chip.setId(View.generateViewId());
            chip.setText(sub.getTitle());
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            chip.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
            chip.setSingleLine(true);
            chip.setFocusable(true);
            chip.setFocusableInTouchMode(true);
            chip.setPadding(hPad, vPad, hPad, vPad);
            chip.setGravity(Gravity.CENTER);
            chip.setTag(sub.getId());

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) {
                lp.setMarginStart(gap);
            }
            chip.setLayoutParams(lp);

            chip.setOnClickListener(v -> activateSubSection(sub.getId(), true));
            chip.setOnFocusChangeListener((v, hasFocus) -> {
                refreshChipVisuals();
                v.animate()
                        .scaleX(hasFocus ? 1.04f : 1.0f)
                        .scaleY(hasFocus ? 1.04f : 1.0f)
                        .setDuration(100L)
                        .start();
            });

            mTabStrip.addView(chip);
            mTabViews.add(chip);
        }

        // Wire horizontal DPAD chain across tab chips; leave tab 0's left edge open for the sidebar.
        for (int i = 0; i < mTabViews.size(); i++) {
            TextView chip = mTabViews.get(i);
            if (i > 0) {
                chip.setNextFocusLeftId(mTabViews.get(i - 1).getId());
            }
            if (i + 1 < mTabViews.size()) {
                chip.setNextFocusRightId(mTabViews.get(i + 1).getId());
            }
            chip.setNextFocusDownId(CONTENT_CONTAINER_ID);
        }

        refreshChipVisuals();
    }

    private void refreshChipVisuals() {
        if (getContext() == null) {
            return;
        }
        float d = getContext().getResources().getDisplayMetrics().density;
        ThemeTokens tokens = CardStyleData.instance(getContext()).getTokens();

        for (TextView chip : mTabViews) {
            int subId = (Integer) chip.getTag();
            boolean isActive = (subId == mActiveSubId);
            boolean isFocused = chip.hasFocus();
            chip.setBackground(createChipDrawable(d, tokens, isActive));
            chip.setTextColor(isActive || isFocused ? tokens.inkPrimary : tokens.inkResting);
        }
    }

    private static StateListDrawable createChipDrawable(float d, ThemeTokens tokens, boolean active) {
        float r = 18f * d;

        GradientDrawable resting = new GradientDrawable();
        resting.setShape(GradientDrawable.RECTANGLE);
        resting.setCornerRadius(r);
        if (active) {
            resting.setColor((tokens.accent & 0x00FFFFFF) | 0x38000000);
            resting.setStroke(Math.max(1, Math.round(1.5f * d)), tokens.accent);
        } else {
            resting.setColor(tokens.surface1);
            resting.setStroke(Math.max(1, Math.round(1f * d)), tokens.hairline);
        }

        GradientDrawable focused = new GradientDrawable();
        focused.setShape(GradientDrawable.RECTANGLE);
        focused.setCornerRadius(r);
        focused.setColor(active ? tokens.accent : tokens.surface2);
        focused.setStroke(Math.max(2, Math.round(2f * d)), 0xFFF5F5F7);

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[] { android.R.attr.state_focused }, focused);
        states.addState(new int[] { android.R.attr.state_pressed }, focused);
        states.addState(new int[] {}, resting);
        return states;
    }

    public void activateSubSection(int subSectionId, boolean notifyPresenter) {
        BrowseSection sub = findSubSection(subSectionId);
        if (sub == null) {
            return;
        }

        boolean changed = (mActiveSubId != sub.getId());
        mActiveSubId = sub.getId();
        refreshChipVisuals();

        if (changed || mChildFragment == null || mActiveChildType != sub.getType()) {
            mPendingGroups.clear();
            mountChildForSubSection(sub);
        } else if (mChildFragment instanceof VideoSection) {
            ((VideoSection) mChildFragment).clear();
        }

        if (notifyPresenter && getContext() != null) {
            BrowsePresenter.instance(getContext()).onHubSubSectionSelected(mHubId, sub.getId());
        }
    }

    private void mountChildForSubSection(@Nullable BrowseSection sub) {
        if (sub == null || !isAdded()) {
            return;
        }

        Fragment next;
        switch (sub.getType()) {
            case BrowseSection.TYPE_ROW:
                next = new VideoRowsFragment();
                break;
            case BrowseSection.TYPE_SHORTS_GRID:
                next = new ShortsGridFragment();
                break;
            case BrowseSection.TYPE_MULTI_GRID:
                next = new MultiVideoGridFragment();
                break;
            case BrowseSection.TYPE_GRID:
            default:
                next = new VideoGridFragment();
                break;
        }

        mActiveChildType = sub.getType();
        mChildFragment = next;

        getChildFragmentManager()
                .beginTransaction()
                .replace(CONTENT_CONTAINER_ID, next)
                .commitNowAllowingStateLoss();

        if (next instanceof VideoSection) {
            VideoSection vs = (VideoSection) next;
            if (!mPendingGroups.isEmpty()) {
                for (VideoGroup g : mPendingGroups) {
                    vs.update(g);
                }
                mPendingGroups.clear();
            }
            if (mPendingSelectVideo != null) {
                vs.selectItem(mPendingSelectVideo);
                mPendingSelectVideo = null;
            }
            if (mPendingPosition >= 0) {
                vs.setPosition(mPendingPosition);
                mPendingPosition = -1;
            }
        }
    }

    @Nullable
    private BrowseSection findSubSection(int subId) {
        for (BrowseSection s : mTabs) {
            if (s.getId() == subId) {
                return s;
            }
        }
        return mTabs.isEmpty() ? null : mTabs.get(0);
    }

    @Override
    public void update(VideoGroup group) {
        if (group != null && group.getSection() != null) {
            int targetSubId = group.getSection().getId();
            if (targetSubId != mActiveSubId && findSubSection(targetSubId) != null) {
                activateSubSection(targetSubId, false);
            }
        }

        if (mChildFragment instanceof VideoSection) {
            ((VideoSection) mChildFragment).update(group);
        } else if (group != null) {
            mPendingGroups.add(group);
        }
    }

    @Override
    public void clear() {
        mPendingGroups.clear();
        if (mChildFragment instanceof VideoSection) {
            ((VideoSection) mChildFragment).clear();
        }
    }

    @Override
    public boolean isEmpty() {
        if (mChildFragment instanceof VideoSection) {
            return ((VideoSection) mChildFragment).isEmpty();
        }
        return mPendingGroups.isEmpty();
    }

    @Override
    public int getPosition() {
        if (mChildFragment instanceof VideoSection) {
            return ((VideoSection) mChildFragment).getPosition();
        }
        return -1;
    }

    @Override
    public void setPosition(int index) {
        if (mChildFragment instanceof VideoSection) {
            ((VideoSection) mChildFragment).setPosition(index);
        } else {
            mPendingPosition = index;
        }
    }

    @Override
    public void selectItem(Video item) {
        if (mChildFragment instanceof VideoSection) {
            ((VideoSection) mChildFragment).selectItem(item);
        } else {
            mPendingSelectVideo = item;
        }
    }
}
