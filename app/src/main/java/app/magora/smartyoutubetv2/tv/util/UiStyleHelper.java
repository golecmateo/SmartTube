package app.magora.smartyoutubetv2.tv.util;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import app.magora.smartyoutubetv2.common.prefs.CardStyleData;
import app.magora.smartyoutubetv2.common.prefs.ThemeTokens;
import app.magora.smartyoutubetv2.tv.R;

/**
 * Shared visual styling engine across all app surfaces: left navigation rail, right-side drawers,
 * nested radio/checkbox pickers, comments/chat sheets, settings tiles, search bar, and player HUD.
 */
public final class UiStyleHelper {
    private UiStyleHelper() {}

    /**
     * Styles any side drawer sheet (settings, context menus, nested radio/multi lists, comments,
     * live chat, and video descriptions) with uniform rounded left corners, matte surface1 canvas,
     * a crisp bottom header hairline, high-contrast description links, and left-accent row focus pills.
     */
    public static void styleDialogSheet(View root, boolean isTransparent) {
        if (root == null) {
            return;
        }
        Context ctx = root.getContext();
        float d = ctx.getResources().getDisplayMetrics().density;
        ThemeTokens tokens = CardStyleData.instance(ctx).getTokens();

        if (!isTransparent) {
            View mainFrame = findFirst(root, androidx.leanback.preference.R.id.main_frame, R.id.main_frame);
            View targetSheet = mainFrame != null ? mainFrame : root;
            GradientDrawable sheetBg = new GradientDrawable();
            sheetBg.setShape(GradientDrawable.RECTANGLE);
            float r = 16f * d;
            sheetBg.setCornerRadii(new float[] { r, r, 0f, 0f, 0f, 0f, r, r });
            sheetBg.setColor(tokens.surface1);
            sheetBg.setStroke(Math.max(1, Math.round(1f * d)), tokens.hairline);
            targetSheet.setBackground(sheetBg);

            View titleContainer = findFirst(root, androidx.leanback.preference.R.id.decor_title_container, R.id.decor_title_container);
            if (titleContainer != null) {
                GradientDrawable headerBg = new GradientDrawable();
                headerBg.setShape(GradientDrawable.RECTANGLE);
                headerBg.setCornerRadii(new float[] { r, r, 0f, 0f, 0f, 0f, 0f, 0f });
                headerBg.setColor(tokens.surface1);

                GradientDrawable bottomLine = new GradientDrawable();
                bottomLine.setShape(GradientDrawable.RECTANGLE);
                bottomLine.setColor(tokens.hairline);
                bottomLine.setSize(-1, Math.max(1, Math.round(1f * d)));

                LayerDrawable layers = new LayerDrawable(new Drawable[] { headerBg, bottomLine });
                int hPad = Math.round(16f * d);
                layers.setLayerGravity(1, Gravity.BOTTOM | Gravity.FILL_HORIZONTAL);
                layers.setLayerInset(1, hPad, 0, hPad, 0);
                titleContainer.setBackground(layers);
                titleContainer.setElevation(0f);
            }

            View titleView = findFirst(root, androidx.leanback.preference.R.id.decor_title, R.id.decor_title);
            if (titleView instanceof TextView) {
                ((TextView) titleView).setTextColor(tokens.inkPrimary);
            }
        }

        View msgView = root.findViewById(android.R.id.message);
        if (msgView instanceof TextView) {
            TextView tv = (TextView) msgView;
            tv.setTextColor(tokens.inkResting);
            tv.setLinkTextColor(tokens.linkColor);
        }

        View listView = root.findViewById(android.R.id.list);
        if (!(listView instanceof RecyclerView)) {
            listView = root.findViewById(androidx.preference.R.id.recycler_view);
        }
        if (listView instanceof RecyclerView) {
            attachDialogRowPillStyler((RecyclerView) listView);
        }
    }

    private static View findFirst(View root, int id1, int id2) {
        View v = root.findViewById(id1);
        return v != null ? v : root.findViewById(id2);
    }

    public static void attachDialogRowPillStyler(RecyclerView rv) {
        if (rv == null) {
            return;
        }
        Context ctx = rv.getContext();
        int padH = Math.round(8f * ctx.getResources().getDisplayMetrics().density);
        rv.setPadding(padH, rv.getPaddingTop(), padH, rv.getPaddingBottom());
        rv.setClipToPadding(false);

        for (int i = 0; i < rv.getChildCount(); i++) {
            styleDialogRow(rv.getChildAt(i));
        }

        rv.addOnChildAttachStateChangeListener(new RecyclerView.OnChildAttachStateChangeListener() {
            @Override
            public void onChildViewAttachedToWindow(@NonNull View child) {
                styleDialogRow(child);
            }

            @Override
            public void onChildViewDetachedFromWindow(@NonNull View child) {
                // NOP
            }
        });
    }

    private static void styleDialogRow(View child) {
        if (child == null) {
            return;
        }
        Context ctx = child.getContext();
        child.setBackground(createDialogItemPillDrawable(ctx));
        View iconView = child.findViewById(android.R.id.icon);
        if (iconView instanceof android.widget.ImageView && iconView.getVisibility() == View.VISIBLE) {
            android.widget.ImageView iv = (android.widget.ImageView) iconView;
            ThemeTokens tokens = CardStyleData.instance(ctx).getTokens();
            iv.setColorFilter(child.hasFocus() ? tokens.inkPrimary : tokens.inkResting);
            final View.OnFocusChangeListener prev = child.getOnFocusChangeListener();
            child.setOnFocusChangeListener((v, hasFocus) -> {
                ThemeTokens live = CardStyleData.instance(v.getContext()).getTokens();
                iv.setColorFilter(hasFocus ? live.inkPrimary : live.inkResting);
                if (prev != null) {
                    prev.onFocusChange(v, hasFocus);
                }
            });
        }
    }

    /**
     * Calm left-accent focus pill shared by the Left Navigation Rail and every Drawer/Settings row:
     * elevated surface2 rounded fill + crisp 3dp vertical accent indicator bar on the left edge
     * and subtle 1dp rim (no loud full-rectangle neon outlines).
     */
    public static Drawable createLeftAccentPillDrawable(Context ctx, boolean includeSelectedState) {
        float d = ctx.getResources().getDisplayMetrics().density;
        ThemeTokens tokens = CardStyleData.instance(ctx).getTokens();

        GradientDrawable focusedBase = new GradientDrawable();
        focusedBase.setShape(GradientDrawable.RECTANGLE);
        focusedBase.setCornerRadius(10f * d);
        focusedBase.setColor(tokens.surface2);
        focusedBase.setStroke(Math.max(1, Math.round(1f * d)), 0x26FFFFFF);

        GradientDrawable leftBar = new GradientDrawable();
        leftBar.setShape(GradientDrawable.RECTANGLE);
        leftBar.setCornerRadius(2f * d);
        leftBar.setColor(tokens.accent);
        int barW = Math.max(3, Math.round(3.5f * d));
        int barV = Math.round(7f * d);
        leftBar.setSize(barW, -1);

        LayerDrawable focusedLayer = new LayerDrawable(new Drawable[] { focusedBase, leftBar });
        focusedLayer.setLayerGravity(1, Gravity.START | Gravity.FILL_VERTICAL);
        focusedLayer.setLayerInset(1, Math.round(3f * d), barV, 0, barV);

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[] { android.R.attr.state_focused }, focusedLayer);
        states.addState(new int[] { android.R.attr.state_pressed }, focusedLayer);
        if (includeSelectedState) {
            GradientDrawable selectedBase = new GradientDrawable();
            selectedBase.setShape(GradientDrawable.RECTANGLE);
            selectedBase.setCornerRadius(10f * d);
            selectedBase.setColor((tokens.accent & 0x00FFFFFF) | 0x20000000);
            LayerDrawable selectedLayer = new LayerDrawable(new Drawable[] { selectedBase, leftBar });
            selectedLayer.setLayerGravity(1, Gravity.START | Gravity.FILL_VERTICAL);
            selectedLayer.setLayerInset(1, Math.round(3f * d), barV, 0, barV);
            states.addState(new int[] { android.R.attr.state_selected }, selectedLayer);
        }
        states.addState(new int[] {}, new ColorDrawable(Color.TRANSPARENT));
        return states;
    }

    /** Rounded left-accent focus pill inset cleanly for side-drawer and settings list rows. */
    public static Drawable createDialogItemPillDrawable(Context ctx) {
        float d = ctx.getResources().getDisplayMetrics().density;
        int insetH = Math.round(4f * d);
        int insetV = Math.round(2f * d);
        return new InsetDrawable(createLeftAccentPillDrawable(ctx, false), insetH, insetV, insetH, insetV);
    }

    /** Clean elevated circular focus pill for Player HUD transport controls (surface2 + crisp off-white rim). */
    public static Drawable createPlayerButtonHaloDrawable(Context ctx) {
        float d = ctx.getResources().getDisplayMetrics().density;
        ThemeTokens tokens = CardStyleData.instance(ctx).getTokens();

        GradientDrawable focused = new GradientDrawable();
        focused.setShape(GradientDrawable.OVAL);
        focused.setColor((tokens.surface2 & 0x00FFFFFF) | 0xE6000000);
        focused.setStroke(Math.max(2, Math.round(2f * d)), 0xFFF5F5F7);

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[] { android.R.attr.state_focused }, focused);
        states.addState(new int[] { android.R.attr.state_pressed }, focused);
        states.addState(new int[] {}, new ColorDrawable(Color.TRANSPARENT));
        return states;
    }

    /** Consistent circular Search/Action orb drawable (resting surface2 + hairline, focused 2dp accent ring). */
    public static Drawable createCircularOrbDrawable(Context ctx) {
        float d = ctx.getResources().getDisplayMetrics().density;
        ThemeTokens tokens = CardStyleData.instance(ctx).getTokens();

        GradientDrawable resting = new GradientDrawable();
        resting.setShape(GradientDrawable.OVAL);
        resting.setColor(tokens.surface2);
        resting.setStroke(Math.max(1, Math.round(1f * d)), tokens.hairline);

        GradientDrawable focused = new GradientDrawable();
        focused.setShape(GradientDrawable.OVAL);
        focused.setColor(tokens.surface2);
        focused.setStroke(Math.max(2, Math.round(2f * d)), tokens.accent);

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[] { android.R.attr.state_focused }, focused);
        states.addState(new int[] { android.R.attr.state_selected }, focused);
        states.addState(new int[] { android.R.attr.state_pressed }, focused);
        states.addState(new int[] {}, resting);
        return states;
    }

    /** Translucent capsule pill for Player HUD controls displaying an inline count (e.g. Likes, Dislikes, Comments). */
    public static Drawable createPlayerPillDrawable(Context ctx) {
        float d = ctx.getResources().getDisplayMetrics().density;
        ThemeTokens tokens = CardStyleData.instance(ctx).getTokens();

        GradientDrawable resting = new GradientDrawable();
        resting.setShape(GradientDrawable.RECTANGLE);
        resting.setCornerRadius(21f * d);
        resting.setColor((tokens.surface1 & 0x00FFFFFF) | 0xB8000000);
        resting.setStroke(Math.max(1, Math.round(1f * d)), 0x22FFFFFF);

        GradientDrawable focused = new GradientDrawable();
        focused.setShape(GradientDrawable.RECTANGLE);
        focused.setCornerRadius(21f * d);
        focused.setColor((tokens.surface2 & 0x00FFFFFF) | 0xEB000000);
        focused.setStroke(Math.max(2, Math.round(2f * d)), 0xFFF5F5F7);

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[] { android.R.attr.state_focused }, focused);
        states.addState(new int[] { android.R.attr.state_pressed }, focused);
        states.addState(new int[] {}, resting);
        return states;
    }

    /** Sleek matte pill background for Player HUD tooltips and readouts. */
    public static Drawable createTooltipPillDrawable(Context ctx) {
        float d = ctx.getResources().getDisplayMetrics().density;
        ThemeTokens tokens = CardStyleData.instance(ctx).getTokens();

        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(8f * d);
        bg.setColor((tokens.surface2 & 0x00FFFFFF) | 0xF2000000);
        bg.setStroke(Math.max(1, Math.round(1f * d)), tokens.hairline);
        return bg;
    }

    /** Crisp pill drawable for primary (accent) or secondary (surface2) dialog action buttons. */
    public static Drawable createActionPillDrawable(Context ctx, boolean primary) {
        float d = ctx.getResources().getDisplayMetrics().density;
        ThemeTokens tokens = CardStyleData.instance(ctx).getTokens();

        GradientDrawable resting = new GradientDrawable();
        resting.setShape(GradientDrawable.RECTANGLE);
        resting.setCornerRadius(10f * d);
        resting.setColor(primary ? tokens.accent : tokens.surface2);
        if (!primary) {
            resting.setStroke(Math.max(1, Math.round(1f * d)), tokens.hairline);
        }

        GradientDrawable focused = new GradientDrawable();
        focused.setShape(GradientDrawable.RECTANGLE);
        focused.setCornerRadius(10f * d);
        focused.setColor(primary ? tokens.accent : tokens.surface2);
        focused.setStroke(Math.max(2, Math.round(2.2f * d)), 0xFFF5F5F7);

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[] { android.R.attr.state_focused }, focused);
        states.addState(new int[] { android.R.attr.state_pressed }, focused);
        states.addState(new int[] {}, resting);
        return states;
    }
}
