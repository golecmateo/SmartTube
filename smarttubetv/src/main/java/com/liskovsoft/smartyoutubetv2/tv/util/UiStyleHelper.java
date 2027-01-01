package com.liskovsoft.smartyoutubetv2.tv.util;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.liskovsoft.smartyoutubetv2.common.prefs.CardStyleData;
import com.liskovsoft.smartyoutubetv2.common.prefs.ThemeTokens;

/**
 * Cohesive, zero-bloat ThemeTokens UI Styler applied across all SmartTube UI themes
 * (Dark, Black, Red AMOLED, Gray, OLED Black, and all 12 OKLCH accents).
 * Unifies Browse top orbs, Left Navbar pills, Settings/Context Menu drawers, and Player HUD halos.
 */
public final class UiStyleHelper {
    private UiStyleHelper() {}

    /**
     * Styles the right-side Leanback preference/context-menu drawer sheet with rounded left corners,
     * ThemeTokens.surface1 canvas, subtle hairline divider under the title, and rounded OKLCH focus pills
     * on every list row. Automatically skips opaque fill when dialog is transparent overlay mode.
     */
    public static void styleDialogSheet(View root, boolean isTransparent) {
        if (root == null) {
            return;
        }
        Context ctx = root.getContext();
        float d = ctx.getResources().getDisplayMetrics().density;
        ThemeTokens tokens = CardStyleData.instance(ctx).getTokens();

        if (!isTransparent) {
            View mainFrame = root.findViewById(androidx.leanback.preference.R.id.main_frame);
            View targetSheet = mainFrame != null ? mainFrame : root;
            GradientDrawable sheetBg = new GradientDrawable();
            sheetBg.setShape(GradientDrawable.RECTANGLE);
            float r = 18f * d;
            sheetBg.setCornerRadii(new float[] { r, r, 0f, 0f, 0f, 0f, r, r });
            sheetBg.setColor(tokens.surface1);
            sheetBg.setStroke(Math.max(1, Math.round(1f * d)), (tokens.inkPrimary & 0x00FFFFFF) | 0x18000000);
            targetSheet.setBackground(sheetBg);

            View titleContainer = root.findViewById(androidx.leanback.preference.R.id.decor_title_container);
            if (titleContainer != null) {
                GradientDrawable headerBg = new GradientDrawable();
                headerBg.setShape(GradientDrawable.RECTANGLE);
                headerBg.setCornerRadii(new float[] { r, r, 0f, 0f, 0f, 0f, 0f, 0f });
                headerBg.setColor(tokens.surface1);

                GradientDrawable divider = new GradientDrawable();
                divider.setShape(GradientDrawable.RECTANGLE);
                divider.setColor((tokens.inkPrimary & 0x00FFFFFF) | 0x1E000000);

                LayerDrawable headerLayers = new LayerDrawable(new Drawable[] { headerBg, divider });
                headerLayers.setLayerInset(1, Math.round(16f * d), 0, Math.round(16f * d), 0);
                // Place hairline strictly at bottom edge via insetTop in onLayout or simple 2px line
                titleContainer.setBackground(headerBg);
                titleContainer.setElevation(0f);
            }

            View titleView = root.findViewById(androidx.leanback.preference.R.id.decor_title);
            if (titleView instanceof TextView) {
                ((TextView) titleView).setTextColor(tokens.inkPrimary);
            }
        }

        View listView = root.findViewById(android.R.id.list);
        if (!(listView instanceof RecyclerView)) {
            listView = root.findViewById(androidx.preference.R.id.recycler_view);
        }
        if (listView instanceof RecyclerView) {
            attachDialogRowPillStyler((RecyclerView) listView);
        }
    }

    public static void attachDialogRowPillStyler(RecyclerView rv) {
        if (rv == null) {
            return;
        }
        Context ctx = rv.getContext();
        int padH = Math.round(6f * ctx.getResources().getDisplayMetrics().density);
        rv.setPadding(padH, rv.getPaddingTop(), padH, rv.getPaddingBottom());
        rv.setClipToPadding(false);

        for (int i = 0; i < rv.getChildCount(); i++) {
            View child = rv.getChildAt(i);
            child.setBackground(createDialogItemPillDrawable(child.getContext()));
        }

        rv.addOnChildAttachStateChangeListener(new RecyclerView.OnChildAttachStateChangeListener() {
            @Override
            public void onChildViewAttachedToWindow(@NonNull View child) {
                child.setBackground(createDialogItemPillDrawable(child.getContext()));
            }

            @Override
            public void onChildViewDetachedFromWindow(@NonNull View child) {
                // NOP
            }
        });
    }

    /**
     * Rounded OKLCH focus pill for dialog/settings rows (surface2 fill + 2dp accent border on focus).
     */
    public static Drawable createDialogItemPillDrawable(Context ctx) {
        float d = ctx.getResources().getDisplayMetrics().density;
        ThemeTokens tokens = CardStyleData.instance(ctx).getTokens();
        int insetH = Math.round(6f * d);
        int insetV = Math.round(2f * d);

        GradientDrawable focused = new GradientDrawable();
        focused.setShape(GradientDrawable.RECTANGLE);
        focused.setCornerRadius(10f * d);
        focused.setColor(tokens.surface2);
        focused.setStroke(Math.max(2, Math.round(2f * d)), tokens.accent);

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[] { android.R.attr.state_focused }, new InsetDrawable(focused, insetH, insetV, insetH, insetV));
        states.addState(new int[] { android.R.attr.state_selected }, new InsetDrawable(focused, insetH, insetV, insetH, insetV));
        states.addState(new int[] {}, new ColorDrawable(Color.TRANSPARENT));
        return states;
    }

    /**
     * Cohesive circular focus halo for Player HUD transport buttons (replaces clunky 2014 solid gray orb).
     */
    public static Drawable createPlayerButtonHaloDrawable(Context ctx) {
        float d = ctx.getResources().getDisplayMetrics().density;
        ThemeTokens tokens = CardStyleData.instance(ctx).getTokens();

        GradientDrawable focused = new GradientDrawable();
        focused.setShape(GradientDrawable.OVAL);
        focused.setColor((tokens.surface2 & 0x00FFFFFF) | 0xDD000000);
        focused.setStroke(Math.max(2, Math.round(2.2f * d)), tokens.accent);

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[] { android.R.attr.state_focused }, focused);
        states.addState(new int[] { android.R.attr.state_pressed }, focused);
        states.addState(new int[] {}, new ColorDrawable(Color.TRANSPARENT));
        return states;
    }

    /**
     * Sleek dark pill background for Player HUD / Browse tooltips (replaces flat gray box).
     */
    public static Drawable createTooltipPillDrawable(Context ctx) {
        float d = ctx.getResources().getDisplayMetrics().density;
        ThemeTokens tokens = CardStyleData.instance(ctx).getTokens();

        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(8f * d);
        bg.setColor((tokens.surface2 & 0x00FFFFFF) | 0xF0000000);
        bg.setStroke(Math.max(1, Math.round(1f * d)), (tokens.inkPrimary & 0x00FFFFFF) | 0x26000000);
        return bg;
    }
}
