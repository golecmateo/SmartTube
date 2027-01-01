package com.liskovsoft.smartyoutubetv2.tv.presenter.vineyard;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.ViewGroup;

import com.liskovsoft.smartyoutubetv2.common.app.models.search.vineyard.Tag;
import com.liskovsoft.smartyoutubetv2.common.app.models.search.vineyard.User;
import com.liskovsoft.smartyoutubetv2.common.prefs.CardStyleData;
import com.liskovsoft.smartyoutubetv2.common.prefs.ThemeTokens;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.presenter.base.LongClickPresenter;
import com.liskovsoft.smartyoutubetv2.tv.ui.widgets.vineyard.TagCardView;

/**
 * Unified Search history and suggestion chip presenter matching the matte-graphite design system.
 */
public class TagPresenter extends LongClickPresenter {

    @Override
    public ViewHolder onCreateViewHolder(ViewGroup parent) {
        Context ctx = parent.getContext();
        float d = ctx.getResources().getDisplayMetrics().density;
        ThemeTokens tokens = CardStyleData.instance(ctx).getTokens();

        TagCardView cardView = new TagCardView(ctx) {
            @Override
            public void setSelected(boolean selected) {
                ThemeTokens live = CardStyleData.instance(getContext()).getTokens();
                setTextColor(selected || hasFocus() ? live.inkPrimary : live.inkResting);
                super.setSelected(selected);
            }
        };

        cardView.setFocusable(true);
        cardView.setFocusableInTouchMode(true);
        cardView.setBackground(createChipDrawable(d, tokens));
        cardView.setTextColor(tokens.inkResting);
        cardView.setOnFocusChangeListener((v, hasFocus) -> {
            ThemeTokens live = CardStyleData.instance(v.getContext()).getTokens();
            ((TagCardView) v).setTextColor(hasFocus ? live.inkPrimary : live.inkResting);
        });
        return new ViewHolder(cardView);
    }

    private static StateListDrawable createChipDrawable(float d, ThemeTokens tokens) {
        GradientDrawable resting = new GradientDrawable();
        resting.setShape(GradientDrawable.RECTANGLE);
        resting.setCornerRadius(20f * d);
        resting.setColor(tokens.surface1);
        resting.setStroke(Math.max(1, Math.round(1f * d)), tokens.hairline);

        GradientDrawable focused = new GradientDrawable();
        focused.setShape(GradientDrawable.RECTANGLE);
        focused.setCornerRadius(20f * d);
        focused.setColor(tokens.surface2);
        focused.setStroke(Math.max(2, Math.round(2f * d)), 0xFFF5F5F7);

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[] { android.R.attr.state_focused }, focused);
        states.addState(new int[] { android.R.attr.state_selected }, focused);
        states.addState(new int[] {}, resting);
        return states;
    }

    @Override
    public void onBindViewHolder(ViewHolder viewHolder, Object item) {
        super.onBindViewHolder(viewHolder, item);

        if (item instanceof Tag) {
            Tag post = (Tag) item;
            TagCardView cardView = (TagCardView) viewHolder.view;
            if (post.tag != null) {
                cardView.setCardText(post.tag);
            }
        } else if (item instanceof User) {
            User post = (User) item;
            TagCardView cardView = (TagCardView) viewHolder.view;
            if (post.username != null) {
                cardView.setCardText(post.username);
                cardView.setCardIcon(R.drawable.ic_user);
            }
        }
    }

    @Override
    public void onUnbindViewHolder(ViewHolder viewHolder) {
    }
}
