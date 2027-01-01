package com.liskovsoft.smartyoutubetv2.tv.presenter;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.core.content.ContextCompat;
import androidx.leanback.widget.Presenter;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.SettingsItem;
import com.liskovsoft.smartyoutubetv2.common.prefs.CardStyleData;
import com.liskovsoft.smartyoutubetv2.common.prefs.MainUIData;
import com.liskovsoft.smartyoutubetv2.common.prefs.ThemeTokens;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.util.ViewUtil;

/**
 * Unified matte-graphite Settings grid tile presenter: rounded surface1 card elevating to surface2
 * with a crisp off-white focus rim, balanced icon proportions, and non-clipped two-line labels.
 */
public class SettingsCardPresenter extends Presenter {

    @Override
    public ViewHolder onCreateViewHolder(ViewGroup parent) {
        Context context = parent.getContext();
        float d = context.getResources().getDisplayMetrics().density;
        ThemeTokens tokens = CardStyleData.instance(context).getTokens();

        View container = LayoutInflater.from(context).inflate(R.layout.settings_card, parent, false);
        int cardW = context.getResources().getDimensionPixelSize(R.dimen.settings_card_width);
        int cardH = Math.round(112f * d);
        ViewGroup.LayoutParams lp = container.getLayoutParams();
        if (lp == null) {
            lp = new ViewGroup.LayoutParams(cardW, cardH);
        } else {
            lp.width = cardW;
            lp.height = cardH;
        }
        container.setLayoutParams(lp);
        container.setMinimumWidth(cardW);
        container.setMinimumHeight(cardH);
        container.setBackground(createTileBackground(d, tokens));

        ImageView imageView = container.findViewById(R.id.settings_image);
        TextView textView = container.findViewById(R.id.settings_title);
        textView.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        textView.setTextColor(tokens.inkResting);
        textView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        textView.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        textView.setSingleLine(false);
        textView.setMaxLines(2);

        ViewUtil.setTextScrollSpeed(textView, getCardTextScrollSpeed(context));

        container.setOnFocusChangeListener((v, hasFocus) -> {
            ThemeTokens live = CardStyleData.instance(v.getContext()).getTokens();
            textView.setTextColor(hasFocus ? live.inkPrimary : live.inkResting);
            if (imageView != null) {
                imageView.setColorFilter(hasFocus ? live.inkPrimary : live.inkResting);
            }
            v.animate()
                    .scaleX(hasFocus ? 1.04f : 1.0f)
                    .scaleY(hasFocus ? 1.04f : 1.0f)
                    .setDuration(120L)
                    .start();
        });

        return new ViewHolder(container);
    }

    private static StateListDrawable createTileBackground(float d, ThemeTokens tokens) {
        GradientDrawable resting = new GradientDrawable();
        resting.setShape(GradientDrawable.RECTANGLE);
        resting.setCornerRadius(12f * d);
        resting.setColor(tokens.surface1);
        resting.setStroke(Math.max(1, Math.round(1f * d)), tokens.hairline);

        GradientDrawable focused = new GradientDrawable();
        focused.setShape(GradientDrawable.RECTANGLE);
        focused.setCornerRadius(12f * d);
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
        SettingsItem settingsItem = (SettingsItem) item;
        Context context = viewHolder.view.getContext();
        ThemeTokens tokens = CardStyleData.instance(context).getTokens();

        TextView textView = viewHolder.view.findViewById(R.id.settings_title);
        textView.setText(settingsItem.title);
        textView.setTextColor(viewHolder.view.hasFocus() ? tokens.inkPrimary : tokens.inkResting);

        if (settingsItem.imageResId > 0) {
            ImageView imageView = viewHolder.view.findViewById(R.id.settings_image);
            imageView.setImageDrawable(ContextCompat.getDrawable(context, settingsItem.imageResId));
            imageView.setColorFilter(viewHolder.view.hasFocus() ? tokens.inkPrimary : tokens.inkResting);
            imageView.setVisibility(View.VISIBLE);
        }
    }

    @Override
    public void onUnbindViewHolder(ViewHolder viewHolder) {
        viewHolder.view.animate().cancel();
        viewHolder.view.setScaleX(1f);
        viewHolder.view.setScaleY(1f);
    }

    protected boolean isCardTextAutoScrollEnabled(Context context) {
        return MainUIData.instance(context).isCardTextAutoScrollEnabled();
    }

    protected float getCardTextScrollSpeed(Context context) {
        return MainUIData.instance(context).getCardTextScrollSpeed();
    }
}
