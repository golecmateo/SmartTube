package app.magora.smartyoutubetv2.tv.ui.browse.hub;

import android.content.Context;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.FocusFinder;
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
import androidx.core.view.ViewCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.leanback.app.BrowseSupportFragment;
import androidx.leanback.app.RowsSupportFragment;
import androidx.leanback.widget.BaseGridView;
import androidx.leanback.widget.VerticalGridView;

import app.magora.smartyoutubetv2.common.app.models.data.BrowseSection;
import app.magora.smartyoutubetv2.common.app.models.data.Video;
import app.magora.smartyoutubetv2.common.app.models.data.VideoGroup;
import app.magora.smartyoutubetv2.common.app.presenters.BrowsePresenter;
import app.magora.smartyoutubetv2.common.prefs.CardStyleData;
import app.magora.smartyoutubetv2.common.prefs.ThemeTokens;
import app.magora.smartyoutubetv2.tv.ui.browse.interfaces.VideoSection;
import app.magora.smartyoutubetv2.tv.ui.browse.video.MultiVideoGridFragment;
import app.magora.smartyoutubetv2.tv.ui.browse.video.ShortsGridFragment;
import app.magora.smartyoutubetv2.tv.ui.browse.video.VideoGridFragment;
import app.magora.smartyoutubetv2.tv.ui.browse.video.VideoRowsFragment;

import java.util.ArrayList;
import java.util.List;

/**
 * Lightweight tabbed hub container for grouped navigation sections (Discover & My Library).
 * Uses a stacked vertical layout so the tab chip header stays strictly separated above a clipped
 * content viewport, and intercepts internal DPAD focus traversal so tabs are directly reachable,
 * navigable horizontally, and clickable without BrowseSupportFragment skipping over them.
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
    private HorizontalScrollView mTabScroll;
    private LinearLayout mTabStrip;
    private FrameLayout mContentContainer;
    private final List<TextView> mTabViews = new ArrayList<>();
    private final List<VideoGroup> mPendingGroups = new ArrayList<>();
    private Video mPendingSelectVideo;
    private int mPendingPosition = -1;
    private FragmentManager.FragmentLifecycleCallbacks mChildLifecycleCallbacks;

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

        mChildLifecycleCallbacks = new FragmentManager.FragmentLifecycleCallbacks() {
            @Override
            public void onFragmentViewCreated(@NonNull FragmentManager fm, @NonNull Fragment f,
                                              @NonNull View v, @Nullable Bundle saved) {
                adjustChildGridPadding(f, v);
            }
        };
        getChildFragmentManager().registerFragmentLifecycleCallbacks(mChildLifecycleCallbacks, false);
    }

    @Override
    public void onDestroy() {
        if (mChildLifecycleCallbacks != null) {
            getChildFragmentManager().unregisterFragmentLifecycleCallbacks(mChildLifecycleCallbacks);
        }
        super.onDestroy();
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

        HubRootLayout root = new HubRootLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Opaque top header holding the horizontal pill tab strip right below Leanback's TitleView.
        // Keeping it in a dedicated vertical band above mContentContainer prevents scrolling
        // thumbnails from ever bleeding behind or overlapping the tab chips.
        LinearLayout tabHeader = new LinearLayout(ctx);
        tabHeader.setOrientation(LinearLayout.VERTICAL);
        tabHeader.setBackgroundColor(tokens.canvas);
        tabHeader.setPadding(0, Math.round(88f * d), 0, 0);
        tabHeader.setClipToPadding(false);
        tabHeader.setClipChildren(false);
        root.addView(tabHeader, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        mTabScroll = new HorizontalScrollView(ctx);
        mTabScroll.setHorizontalScrollBarEnabled(false);
        mTabScroll.setClipToPadding(false);
        mTabScroll.setClipChildren(false);
        mTabScroll.setFocusable(false);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scrollLp.setMarginStart(Math.round(48f * d));
        scrollLp.setMarginEnd(Math.round(32f * d));
        scrollLp.bottomMargin = Math.round(8f * d);
        tabHeader.addView(mTabScroll, scrollLp);

        mTabStrip = new LinearLayout(ctx);
        mTabStrip.setOrientation(LinearLayout.HORIZONTAL);
        mTabStrip.setGravity(Gravity.CENTER_VERTICAL);
        mTabStrip.setClipToPadding(false);
        mTabStrip.setClipChildren(false);
        mTabStrip.setPadding(Math.round(4f * d), Math.round(4f * d), Math.round(16f * d), Math.round(4f * d));
        mTabScroll.addView(mTabStrip, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Subtle 1 dp hairline separating the stationary tab strip from the scrolling video viewport.
        View divider = new View(ctx);
        divider.setBackgroundColor(tokens.hairline);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(1f * d)));
        divLp.setMarginStart(Math.round(48f * d));
        divLp.setMarginEnd(Math.round(32f * d));
        tabHeader.addView(divider, divLp);

        // Strictly clipped child video viewport occupying all remaining height below the tab bar.
        mContentContainer = new FrameLayout(ctx);
        mContentContainer.setId(CONTENT_CONTAINER_ID);
        mContentContainer.setClipChildren(true);
        mContentContainer.setClipToPadding(true);
        LinearLayout.LayoutParams contentLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(mContentContainer, contentLp);

        buildTabChips(ctx, d, tokens);
        mountChildForSubSection(findSubSection(mActiveSubId));

        if (mMainFragmentAdapter.getFragmentHost() != null) {
            mMainFragmentAdapter.getFragmentHost().notifyDataReady(mMainFragmentAdapter);
        }

        return root;
    }

    /**
     * Trims Leanback's default 168 dp top browse padding inside embedded child fragments so row 0
     * sits cleanly beneath the tab strip while still leaving room for 1.05x focus zoom.
     */
    private void adjustChildGridPadding(@NonNull Fragment child, @NonNull View rootView) {
        if (getContext() == null) {
            return;
        }
        float d = getContext().getResources().getDisplayMetrics().density;
        int topPad = Math.round(16f * d);

        if (child instanceof RowsSupportFragment) {
            ((RowsSupportFragment) child).setAlignment(topPad);
        }

        trimVerticalGridPadding(rootView, topPad);
    }

    private static void trimVerticalGridPadding(@NonNull View view, int topPad) {
        if (view instanceof VerticalGridView) {
            VerticalGridView vgv = (VerticalGridView) view;
            vgv.setPadding(vgv.getPaddingLeft(), topPad, vgv.getPaddingRight(), vgv.getPaddingBottom());
            vgv.setItemAlignmentOffset(0);
            vgv.setItemAlignmentOffsetPercent(0f);
            vgv.setWindowAlignment(BaseGridView.WINDOW_ALIGN_BOTH_EDGE);
            vgv.setWindowAlignmentOffset(topPad);
            vgv.setWindowAlignmentOffsetPercent(BaseGridView.WINDOW_ALIGN_OFFSET_PERCENT_DISABLED);
            return;
        }
        if (view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            for (int i = 0; i < vg.getChildCount(); i++) {
                trimVerticalGridPadding(vg.getChildAt(i), topPad);
            }
        }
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
            chip.setClickable(true);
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
                if (hasFocus && mTabScroll != null) {
                    Rect r = new Rect(0, 0, v.getWidth(), v.getHeight());
                    mTabScroll.requestChildRectangleOnScreen(v, r, false);
                }
            });

            mTabStrip.addView(chip);
            mTabViews.add(chip);
        }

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

    @Nullable
    private TextView getActiveTabChip() {
        for (TextView chip : mTabViews) {
            if (Integer.valueOf(mActiveSubId).equals(chip.getTag())) {
                return chip;
            }
        }
        return mTabViews.isEmpty() ? null : mTabViews.get(0);
    }

    private static boolean isDescendant(@Nullable ViewGroup parent, @Nullable View child) {
        if (parent == null || child == null) {
            return false;
        }
        View cur = child;
        while (cur != null) {
            if (cur == parent) {
                return true;
            }
            if (cur.getParent() instanceof View) {
                cur = (View) cur.getParent();
            } else {
                return false;
            }
        }
        return false;
    }

    @Nullable
    private static View findFirstFocusable(@Nullable View root) {
        if (root == null || root.getVisibility() != View.VISIBLE) {
            return null;
        }
        if (root instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) root;
            int desc = vg.getDescendantFocusability();
            if (desc == ViewGroup.FOCUS_BLOCK_DESCENDANTS) {
                return root.isFocusable() ? root : null;
            }
            for (int i = 0; i < vg.getChildCount(); i++) {
                View found = findFirstFocusable(vg.getChildAt(i));
                if (found != null) {
                    return found;
                }
            }
            return root.isFocusable() ? root : null;
        }
        return root.isFocusable() ? root : null;
    }

    /**
     * Root LinearLayout that intercepts internal DPAD focus routing between the tab chip bar and
     * the embedded content grid before BrowseSupportFragment's outer BrowseFrameLayout can bypass
     * the tab bar or bounce horizontal tab navigation back into the left sidebar.
     */
    private final class HubRootLayout extends LinearLayout {
        HubRootLayout(Context context) {
            super(context);
        }

        @Override
        public View focusSearch(View focused, int direction) {
            int tabIdx = mTabViews.indexOf(focused);
            if (tabIdx >= 0) {
                boolean isRtl = ViewCompat.getLayoutDirection(this) == ViewCompat.LAYOUT_DIRECTION_RTL;
                int towardStart = isRtl ? View.FOCUS_RIGHT : View.FOCUS_LEFT;
                int towardEnd = isRtl ? View.FOCUS_LEFT : View.FOCUS_RIGHT;

                if (direction == towardStart) {
                    if (tabIdx > 0) {
                        return mTabViews.get(tabIdx - 1);
                    }
                    // Tab 0 left edge opens the left sidebar via BrowseSupportFragment.
                    return super.focusSearch(focused, direction);
                }
                if (direction == towardEnd) {
                    if (tabIdx + 1 < mTabViews.size()) {
                        return mTabViews.get(tabIdx + 1);
                    }
                    return focused;
                }
                if (direction == View.FOCUS_DOWN) {
                    View target = FocusFinder.getInstance().findNextFocus(mContentContainer, focused, View.FOCUS_DOWN);
                    if (target == null) {
                        target = findFirstFocusable(mContentContainer);
                    }
                    return target != null ? target : focused;
                }
                // FOCUS_UP moves cleanly from the tab strip to BrowseSupportFragment's TitleView.
                return super.focusSearch(focused, direction);
            }

            // Moving UP from the top row of the embedded video grid lands on the active tab chip
            // instead of skipping straight to BrowseSupportFragment's top TitleView.
            if (direction == View.FOCUS_UP && isDescendant(mContentContainer, focused)) {
                TextView activeTab = getActiveTabChip();
                if (activeTab != null) {
                    return activeTab;
                }
            }

            return super.focusSearch(focused, direction);
        }

        @Override
        protected boolean onRequestFocusInDescendants(int direction, Rect previouslyFocusedRect) {
            if (direction == View.FOCUS_DOWN) {
                TextView activeTab = getActiveTabChip();
                if (activeTab != null && activeTab.requestFocus()) {
                    return true;
                }
            }
            if (mContentContainer != null && mContentContainer.requestFocus(direction, previouslyFocusedRect)) {
                return true;
            }
            TextView activeTab = getActiveTabChip();
            if (activeTab != null && activeTab.requestFocus()) {
                return true;
            }
            return super.onRequestFocusInDescendants(direction, previouslyFocusedRect);
        }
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
