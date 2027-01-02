package app.magora.smartyoutubetv2.tv.presenter;

import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.leanback.widget.HeaderItem;
import androidx.leanback.widget.ListRow;
import androidx.leanback.widget.PageRow;
import androidx.leanback.widget.Presenter;
import androidx.leanback.widget.RowHeaderPresenter;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.Target;
import app.magora.sharedutils.mylogger.Log;
import app.magora.smartyoutubetv2.common.app.models.data.BrowseSection;
import app.magora.smartyoutubetv2.common.app.presenters.BrowsePresenter;
import app.magora.smartyoutubetv2.common.prefs.CardStyleData;
import app.magora.smartyoutubetv2.common.prefs.PinnedChannelBadgeData;
import app.magora.smartyoutubetv2.common.prefs.PlayerTweaksData;
import app.magora.smartyoutubetv2.common.prefs.ThemeTokens;
import app.magora.smartyoutubetv2.tv.R;
import app.magora.smartyoutubetv2.tv.ui.browse.SectionHeaderItem;
import app.magora.smartyoutubetv2.tv.util.ViewUtil;

/**
 * 10-foot Auto-Accordion Left Navbar Header Presenter.
 * Supports top-level sections, expandable group headers (with right disclosure chevron),
 * and indented child rows (with subtle left vertical guide bar).
 * Never overwrites Leanback's HeadersSupportFragment OnFocusChangeListener.
 */
public class IconHeaderItemPresenter extends RowHeaderPresenter {
    private static final String TAG = IconHeaderItemPresenter.class.getSimpleName();
    private float mUnselectedAlpha;
    private final int mResId;
    private final String mIconUrl;
    private Drawable mDefaultIcon;

    public IconHeaderItemPresenter(int resId, String iconUrl) {
        mResId = resId;
        mIconUrl = iconUrl;
    }

    @Override
    public ViewHolder onCreateViewHolder(ViewGroup viewGroup) {
        Context ctx = viewGroup.getContext();
        mUnselectedAlpha = viewGroup.getResources()
                .getFraction(R.fraction.lb_browse_header_unselect_alpha, 1, 1);
        LayoutInflater inflater = (LayoutInflater) ctx.getSystemService(Context.LAYOUT_INFLATER_SERVICE);
        mDefaultIcon = new ColorDrawable(ContextCompat.getColor(ctx, R.color.lb_grey));

        View view = inflater.inflate(R.layout.icon_header_item, null);
        view.setAlpha(mUnselectedAlpha);
        view.setBackground(createFocusPillDrawable(ctx));

        return new ViewHolder(view);
    }

    private static Drawable createFocusPillDrawable(Context ctx) {
        float d = ctx.getResources().getDisplayMetrics().density;
        Drawable pill = app.magora.smartyoutubetv2.tv.util.UiStyleHelper.createLeftAccentPillDrawable(ctx, true);
        return new android.graphics.drawable.InsetDrawable(pill, 0, Math.round(2f * d), Math.round(8f * d), Math.round(2f * d));
    }

    @Override
    public void onBindViewHolder(Presenter.ViewHolder viewHolder, Object item) {
        HeaderItem headerItem;

        if (item instanceof PageRow) {
            headerItem = ((PageRow) item).getHeaderItem();
        } else {
            headerItem = ((ListRow) item).getHeaderItem();
        }

        BrowseSection section = (headerItem instanceof SectionHeaderItem)
                ? ((SectionHeaderItem) headerItem).getSection() : null;
        int resId = (headerItem instanceof SectionHeaderItem)
                ? ((SectionHeaderItem) headerItem).getResId() : mResId;
        String iconUrl = (headerItem instanceof SectionHeaderItem)
                ? ((SectionHeaderItem) headerItem).getIconUrl() : mIconUrl;

        boolean isChild = section != null && section.getParentGroupId() != 0;
        boolean isGroup = section != null && section.isGroupHeader();
        boolean isExpanded = isGroup && section.isGroupExpanded();

        View rootView = viewHolder.view;
        Context ctx = rootView.getContext();
        ThemeTokens tokens = CardStyleData.instance(ctx).getTokens();
        rootView.setFocusable(true);
        rootView.setBackground(createFocusPillDrawable(ctx));
        boolean slimRail = PlayerTweaksData.instance(ctx).isSlimIconRailEnabled();
        float d = ctx.getResources().getDisplayMetrics().density;
        rootView.setMinimumWidth(slimRail ? 0 : Math.round(202f * d));

        int padStart = Math.round((isChild ? 20f : 12f) * d);
        int padVert = Math.round((isChild ? 5f : 6f) * d);
        rootView.setPaddingRelative(padStart, padVert, Math.round(12f * d), padVert);

        View guideView = rootView.findViewById(R.id.header_child_guide);
        if (guideView != null) {
            guideView.setVisibility(isChild && !slimRail ? View.VISIBLE : View.GONE);
            guideView.setBackgroundColor(rootView.isSelected() ? tokens.accent : tokens.hairline);
        }

        ImageView iconView = rootView.findViewById(R.id.header_icon);
        if (iconView != null) {
            int iconPx = Math.round((isChild ? 18f : 22f) * d);
            ViewGroup.LayoutParams lp = iconView.getLayoutParams();
            if (lp != null && (lp.width != iconPx || lp.height != iconPx)) {
                lp.width = iconPx;
                lp.height = iconPx;
                iconView.setLayoutParams(lp);
            }
            if (iconUrl != null) {
                Glide.with(ctx)
                        .load(iconUrl)
                        .apply(ViewUtil.glideOptions().error(mDefaultIcon))
                        .listener(mErrorListener)
                        .into(iconView);
            } else {
                Drawable icon = resId > 0 ? ContextCompat.getDrawable(ctx, resId) : mDefaultIcon;
                iconView.setImageDrawable(icon);
            }
        }

        TextView label = rootView.findViewById(R.id.header_label);
        if (label != null) {
            String headerName = headerItem.getName();
            if (headerName != null && PinnedChannelBadgeData.instance(ctx).hasNewUpload(headerName)) {
                label.setText("\u2022 " + headerName);
            } else {
                label.setText(headerName);
            }
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, isChild ? 13.5f : 15f);
            if (slimRail) {
                label.setVisibility(rootView.hasFocus() || rootView.isSelected() ? View.VISIBLE : View.GONE);
            } else {
                label.setVisibility(View.VISIBLE);
            }
        }

        TextView chevron = rootView.findViewById(R.id.header_chevron);
        if (chevron != null) {
            if (isGroup && !slimRail) {
                chevron.setVisibility(View.VISIBLE);
                chevron.setText(isExpanded ? "\u25BE" : "\u25B8");
                chevron.setTextColor(isExpanded || rootView.isSelected() ? tokens.accent : tokens.inkResting);
            } else {
                chevron.setVisibility(View.GONE);
            }
        }

        // Pressing DPAD_RIGHT on a collapsed group header expands it in place and focuses its active child.
        if (isGroup && !isExpanded) {
            final int groupId = section.getId();
            rootView.setOnKeyListener((v, keyCode, event) -> {
                if (event.getAction() == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    BrowsePresenter.instance(v.getContext()).toggleAccordionGroup(groupId);
                    return true;
                }
                return false;
            });
        } else {
            rootView.setOnKeyListener(null);
        }
    }

    @Override
    public void onUnbindViewHolder(Presenter.ViewHolder viewHolder) {
        viewHolder.view.setOnKeyListener(null);
    }

    @Override
    protected void onSelectLevelChanged(RowHeaderPresenter.ViewHolder holder) {
        float level = holder.getSelectLevel();
        View view = holder.view;
        view.setAlpha(mUnselectedAlpha + level * (1.0f - mUnselectedAlpha));
        boolean active = level > 0.5f || view.hasFocus();
        view.setSelected(level > 0.5f);
        ThemeTokens tokens = CardStyleData.instance(view.getContext()).getTokens();

        View guideView = view.findViewById(R.id.header_child_guide);
        if (guideView != null && guideView.getVisibility() == View.VISIBLE) {
            guideView.setBackgroundColor(active ? tokens.accent : tokens.hairline);
        }

        TextView label = view.findViewById(R.id.header_label);
        if (label != null) {
            label.setTextColor(active ? tokens.inkPrimary : tokens.inkResting);
            if (PlayerTweaksData.instance(view.getContext()).isSlimIconRailEnabled()) {
                label.setVisibility(level > 0.25f || view.hasFocus() ? View.VISIBLE : View.GONE);
            }
        }

        TextView chevron = view.findViewById(R.id.header_chevron);
        if (chevron != null && chevron.getVisibility() == View.VISIBLE) {
            boolean expanded = "\u25BE".contentEquals(chevron.getText());
            chevron.setTextColor(active || expanded ? tokens.accent : tokens.inkResting);
        }
    }

    private final RequestListener<Drawable> mErrorListener = new RequestListener<Drawable>() {
        @Override
        public boolean onLoadFailed(@Nullable GlideException e, Object model, Target<Drawable> target, boolean isFirstResource) {
            Log.e(TAG, "Glide load failed: " + e);
            return false;
        }

        @Override
        public boolean onResourceReady(Drawable resource, Object model, Target<Drawable> target, DataSource dataSource, boolean isFirstResource) {
            return false;
        }
    };
}
