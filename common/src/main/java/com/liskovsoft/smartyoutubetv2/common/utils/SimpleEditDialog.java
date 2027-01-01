package com.liskovsoft.smartyoutubetv2.common.utils;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.liskovsoft.sharedutils.helpers.KeyHelpers;
import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.smartyoutubetv2.common.R;
import com.liskovsoft.smartyoutubetv2.common.prefs.CardStyleData;
import com.liskovsoft.smartyoutubetv2.common.prefs.ThemeTokens;

/**
 * Unified 10-foot dark modal input dialog replacing legacy stock Android AlertDialog pop-ups
 * for settings search, comments, renames, keyword filters, and passwords.
 */
public class SimpleEditDialog {
    public interface OnChange {
        boolean onChange(String newValue);
    }

    public static void show(Context context, String dialogTitle, String defaultValue, OnChange onChange) {
        show(context, dialogTitle, dialogTitle, defaultValue, onChange, null);
    }

    public static void show(Context context, String dialogTitle, String dialogHint, String defaultValue, OnChange onChange) {
        show(context, dialogTitle, dialogHint, defaultValue, onChange, null);
    }

    public static void show(Context context, String dialogTitle, String dialogHint, String defaultValue, OnChange onChange, Runnable onDismiss) {
        show(context, dialogTitle, dialogHint, defaultValue, onChange, onDismiss, false);
    }

    public static void showPassword(Context context, String dialogTitle, String defaultValue, OnChange onChange) {
        showPassword(context, dialogTitle, defaultValue, onChange, null);
    }

    public static void showPassword(Context context, String dialogTitle, String defaultValue, OnChange onChange, Runnable onDismiss) {
        show(context, dialogTitle, dialogTitle, defaultValue, onChange, onDismiss, true);
    }

    private static void show(Context context, String dialogTitle, String dialogHint, String defaultValue, OnChange onChange, Runnable onDismiss, boolean isPassword) {
        if (context == null) {
            return;
        }
        float d = context.getResources().getDisplayMetrics().density;
        ThemeTokens tokens = CardStyleData.instance(context).getTokens();

        Dialog dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        int padH = Math.round(24f * d);
        int padV = Math.round(20f * d);
        card.setPadding(padH, padV, padH, padV);

        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setShape(GradientDrawable.RECTANGLE);
        cardBg.setCornerRadius(16f * d);
        cardBg.setColor(tokens.surface1);
        cardBg.setStroke(Math.max(1, Math.round(1.2f * d)), 0x24FFFFFF);
        card.setBackground(cardBg);

        // Title
        TextView titleView = new TextView(context);
        titleView.setText(dialogTitle != null ? dialogTitle : "");
        titleView.setTextColor(tokens.inkPrimary);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
        titleView.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.bottomMargin = Math.round(14f * d);
        card.addView(titleView, titleLp);

        // Styled rounded input field
        EditText editField = new EditText(context);
        editField.setId(R.id.simple_edit_value);
        editField.setSingleLine(true);
        editField.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        if (isPassword) {
            editField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        } else {
            editField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        }
        editField.setTextColor(tokens.inkPrimary);
        editField.setHintTextColor(tokens.inkSecondary);
        editField.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        int inputPadH = Math.round(14f * d);
        int inputPadV = Math.round(11f * d);
        editField.setPadding(inputPadH, inputPadV, inputPadH, inputPadV);
        editField.setBackground(createInputBoxDrawable(d, tokens));
        editField.setText(defaultValue);
        editField.setHint(dialogHint);
        if (defaultValue != null) {
            editField.setSelection(defaultValue.length());
        }
        KeyHelpers.fixShowKeyboard(editField);

        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        inputLp.bottomMargin = Math.round(18f * d);
        card.addView(editField, inputLp);

        // Action pill row (Cancel + OK)
        LinearLayout buttonRow = new LinearLayout(context);
        buttonRow.setOrientation(LinearLayout.HORIZONTAL);
        buttonRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);

        Button cancelBtn = createPillButton(context, context.getString(android.R.string.cancel), false, d, tokens);
        Button okBtn = createPillButton(context, context.getString(android.R.string.ok), true, d, tokens);
        okBtn.setId(android.R.id.button1);

        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cancelLp.setMarginEnd(Math.round(10f * d));
        buttonRow.addView(cancelBtn, cancelLp);
        buttonRow.addView(okBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(buttonRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        editField.setNextFocusDownId(android.R.id.button1);
        dialog.setContentView(card);

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            WindowManager.LayoutParams lp = window.getAttributes();
            int screenW = context.getResources().getDisplayMetrics().widthPixels;
            lp.width = Math.min(Math.round(520f * d), Math.round(screenW * 0.62f));
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            // Anchor cleanly in upper third so the Android TV keyboard sits below without overlap.
            lp.gravity = Gravity.CENTER_HORIZONTAL | Gravity.TOP;
            lp.y = Math.round(44f * d);
            lp.dimAmount = 0.62f;
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setAttributes(lp);
        }

        if (onDismiss != null) {
            dialog.setOnDismissListener(d1 -> onDismiss.run());
        }

        Runnable submitAction = () -> {
            String newValue = editField.getText().toString();
            if (newValue.isEmpty()) {
                editField.setHint(R.string.enter_value);
                return;
            }
            if (onChange.onChange(newValue)) {
                dialog.dismiss();
            }
        };

        okBtn.setOnClickListener(v -> submitAction.run());
        cancelBtn.setOnClickListener(v -> dialog.dismiss());

        editField.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_NEXT) {
                okBtn.requestFocus();
                return true;
            } else if (actionId == EditorInfo.IME_ACTION_DONE) {
                submitAction.run();
                return true;
            }
            return false;
        });

        try {
            dialog.show();
            editField.requestFocus();
        } catch (RuntimeException e) {
            e.printStackTrace();
            MessageHelpers.showMessage(context, e.getMessage());
        }
    }

    private static StateListDrawable createInputBoxDrawable(float d, ThemeTokens tokens) {
        GradientDrawable focused = new GradientDrawable();
        focused.setShape(GradientDrawable.RECTANGLE);
        focused.setCornerRadius(10f * d);
        focused.setColor(tokens.canvas);
        focused.setStroke(Math.max(2, Math.round(2f * d)), tokens.accent);

        GradientDrawable resting = new GradientDrawable();
        resting.setShape(GradientDrawable.RECTANGLE);
        resting.setCornerRadius(10f * d);
        resting.setColor(tokens.canvas);
        resting.setStroke(Math.max(1, Math.round(1f * d)), tokens.hairline);

        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[] { android.R.attr.state_focused }, focused);
        sld.addState(new int[] {}, resting);
        return sld;
    }

    private static Button createPillButton(Context ctx, String label, boolean primary, float d, ThemeTokens tokens) {
        Button btn = new Button(ctx);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        btn.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        btn.setTextColor(primary ? 0xFF0A0C10 : tokens.inkPrimary);
        btn.setFocusable(true);
        btn.setFocusableInTouchMode(false);
        int padH = Math.round(20f * d);
        int padV = Math.round(8f * d);
        btn.setPadding(padH, padV, padH, padV);
        btn.setMinWidth(Math.round(88f * d));
        btn.setMinHeight(0);
        btn.setMinimumHeight(0);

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
        btn.setBackground(states);
        return btn;
    }
}
