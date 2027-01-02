package app.magora.smartyoutubetv2.tv.presenter.vineyard;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.ViewGroup;

import app.magora.smartyoutubetv2.common.app.models.search.vineyard.Tag;
import app.magora.smartyoutubetv2.common.app.models.search.vineyard.User;
import app.magora.smartyoutubetv2.common.prefs.CardStyleData;
import app.magora.smartyoutubetv2.common.prefs.ThemeTokens;
import app.magora.smartyoutubetv2.tv.R;
import app.magora.smartyoutubetv2.tv.presenter.base.LongClickPresenter;
import app.magora.smartyoutubetv2.tv.ui.widgets.vineyard.TagCardView;

/**
 * Search history and autocomplete suggestion chip presenter matching the matte-graphite design system.
 * Uses pre-allocated resting/focused drawables directly on focus change (zero allocations per D-pad move).
 */
public class TagPresenter extends LongClickPresenter {
    private boolean mHistoryMode = true;

    public void setHistoryMode(boolean historyMode) {
        mHistoryMode = historyMode;
    }

    private static final class ChipHolder extends ViewHolder {
        final GradientDrawable restingBg;
        final GradientDrawable focusedBg;

        ChipHolder(TagCardView view, GradientDrawable restingBg, GradientDrawable focusedBg) {
            super(view);
            this.restingBg = restingBg;
            this.focusedBg = focusedBg;
        }
    }

    @Override
    public ViewHolder onCreateViewHolder(ViewGroup parent) {
        Context ctx = parent.getContext();
        float d = ctx.getResources().getDisplayMetrics().density;
        ThemeTokens tokens = CardStyleData.instance(ctx).getTokens();

        GradientDrawable resting = new GradientDrawable();
        resting.setShape(GradientDrawable.RECTANGLE);
        resting.setCornerRadius(20f * d);
        resting.setColor(tokens.surface1);
        resting.setStroke(Math.max(1, Math.round(1f * d)), tokens.hairline);

        GradientDrawable focused = new GradientDrawable();
        focused.setShape(GradientDrawable.RECTANGLE);
        focused.setCornerRadius(20f * d);
        focused.setColor(tokens.surface2);
        focused.setStroke(Math.max(2, Math.round(2f * d)), tokens.accent);

        TagCardView cardView = new TagCardView(ctx) {
            @Override
            public void setSelected(boolean selected) {
                super.setSelected(selected);
                applyChipVisual(this, selected || hasFocus(), resting, focused);
            }
        };

        cardView.setFocusable(true);
        cardView.setFocusableInTouchMode(true);
        cardView.setOnFocusChangeListener((v, hasFocus) -> {
            applyChipVisual((TagCardView) v, hasFocus, resting, focused);
            float scale = hasFocus ? 1.03f : 1.0f;
            v.animate().scaleX(scale).scaleY(scale).setDuration(110).start();
        });
        applyChipVisual(cardView, false, resting, focused);
        return new ChipHolder(cardView, resting, focused);
    }

    private static void applyChipVisual(TagCardView view, boolean active,
                                        GradientDrawable resting, GradientDrawable focused) {
        ThemeTokens live = CardStyleData.instance(view.getContext()).getTokens();
        if (active) {
            focused.setColor(live.surface2);
            focused.setStroke(Math.max(2, Math.round(2f * view.getResources().getDisplayMetrics().density)), live.accent);
            view.setBackground(focused);
            view.setTextColor(live.inkPrimary);
            view.setIconTint(live.accent);
        } else {
            resting.setColor(live.surface1);
            resting.setStroke(Math.max(1, Math.round(1f * view.getResources().getDisplayMetrics().density)), live.hairline);
            view.setBackground(resting);
            view.setTextColor(live.inkResting);
            view.setIconTint(live.inkSecondary);
        }
    }

    @Override
    public void onBindViewHolder(ViewHolder viewHolder, Object item) {
        super.onBindViewHolder(viewHolder, item);

        TagCardView cardView = (TagCardView) viewHolder.view;
        if (item instanceof Tag) {
            Tag post = (Tag) item;
            if (post.tag != null) {
                cardView.setCardText(post.tag);
            }
            cardView.setCardIcon(mHistoryMode ? R.drawable.icon_history : R.drawable.settings_search);
        } else if (item instanceof User) {
            User post = (User) item;
            if (post.username != null) {
                cardView.setCardText(post.username);
                cardView.setCardIcon(R.drawable.ic_user);
            }
        }
        if (viewHolder instanceof ChipHolder) {
            ChipHolder ch = (ChipHolder) viewHolder;
            applyChipVisual(cardView, cardView.hasFocus() || cardView.isSelected(), ch.restingBg, ch.focusedBg);
        }
    }

    @Override
    public void onUnbindViewHolder(ViewHolder viewHolder) {
        viewHolder.view.animate().cancel();
        viewHolder.view.setScaleX(1.0f);
        viewHolder.view.setScaleY(1.0f);
    }
}
