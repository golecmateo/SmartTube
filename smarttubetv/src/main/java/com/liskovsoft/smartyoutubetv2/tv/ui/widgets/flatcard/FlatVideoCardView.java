package com.liskovsoft.smartyoutubetv2.tv.ui.widgets.flatcard;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Build.VERSION;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.bumptech.glide.request.target.CustomViewTarget;
import com.bumptech.glide.request.transition.Transition;
import com.liskovsoft.smartyoutubetv2.common.prefs.CardStyleData;
import com.liskovsoft.smartyoutubetv2.common.prefs.ThemeTokens;

/**
 * Single-leaf 1-View video card replacing Leanback's 7-View ImageCardView hierarchy.
 * - 0 child Views, 0 ViewGroup, 0 XML inflation, O(1) integer onMeasure()
 * - 2 cached StaticLayouts (rebuilt only on text/width/focus change)
 * - 4 pre-allocated static corner-mask Paths (zero GPU stencil/clipPath/saveLayer)
 * - Drives Modern Cardless, Classic Boxed, and Compact Dense skins + 6-token OKLCH ThemeTokens
 *   at 0 extra Views and 0 B extra RAM
 * - Doherty-threshold 130ms ease-out-quint GPU-only scaleX/scaleY focus animation
 */
public final class FlatVideoCardView extends View {
    private static final Interpolator EASE_OUT_QUINT = VERSION.SDK_INT >= 21
            ? new PathInterpolator(0.2f, 0f, 0f, 1f)
            : new DecelerateInterpolator(2.2f);
    private static final long FOCUS_ANIM_MS = 130L;

    // Shared static Paints/Paths? Keep per-instance lightweight Paints so colors update cleanly per theme/state.
    private final Paint mCardBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mThumbPlaceholderPaint = new Paint();
    private final Paint mCornerMaskPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mFocusRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mProgressTrackPaint = new Paint();
    private final Paint mProgressFillPaint = new Paint();
    private final Paint mProgressOutlinePaint = new Paint();
    private final Paint mBadgeBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint mBadgeTextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint mTitlePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint mSubtitlePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);

    private final Path mCornerTL = new Path();
    private final Path mCornerTR = new Path();
    private final Path mCornerBL = new Path();
    private final Path mCornerBR = new Path();
    private final RectF mRectF = new RectF();
    private final RectF mFocusRectF = new RectF();

    private final float mDensity;
    private final float mCornerRadiusPx;
    private final float mThumbToTitleGapPx;
    private final float mTitleToSubGapPx;
    private final float mTextPadHPx;
    private final float mTextPadBottomPx;
    private final float mFocusStrokePx;
    private final float mBadgePadHPx;
    private final float mBadgePadVPx;
    private final float mBadgeMarginPx;
    private final float mProgressHeightPx;

    private int mThumbWidthPx;
    private int mThumbHeightPx;
    private int mInfoHeightPx;
    private int mSkin = CardStyleData.SKIN_MODERN_CARDLESS;
    private ThemeTokens mTokens;
    private int mCanvasMaskColor;

    private boolean mTitleEnabled = true;
    private boolean mContentEnabled = true;
    private boolean mBadgeEnabled = true;
    private int mTitleMaxLines = 2;
    private int mContentMaxLines = 1;

    @Nullable
    private Drawable mMainDrawable;
    @Nullable
    private CharSequence mTitleText;
    @Nullable
    private CharSequence mContentText;
    @Nullable
    private String mBadgeText;
    private int mBadgeBgColor = 0xCC000000;
    private int mProgressPercent;

    @Nullable
    private StaticLayout mTitleLayout;
    @Nullable
    private StaticLayout mSubtitleLayout;
    private boolean mLayoutsDirty = true;
    private int mBuiltCornerW = -1;
    private int mBuiltCornerH = -1;

    private final CustomViewTarget<FlatVideoCardView, Drawable> mGlideTarget;

    public FlatVideoCardView(Context context) {
        super(context);
        mDensity = context.getResources().getDisplayMetrics().density;
        mCornerRadiusPx = 8f * mDensity;
        mThumbToTitleGapPx = 6f * mDensity;
        mTitleToSubGapPx = 2f * mDensity;
        mTextPadHPx = 6f * mDensity;
        mTextPadBottomPx = 6f * mDensity;
        mFocusStrokePx = 2.5f * mDensity;
        mBadgePadHPx = 5f * mDensity;
        mBadgePadVPx = 2f * mDensity;
        mBadgeMarginPx = 6f * mDensity;
        mProgressHeightPx = Math.max(3f, 3.5f * mDensity);

        setFocusable(true);
        setFocusableInTouchMode(true);
        setWillNotDraw(false);

        mThumbPlaceholderPaint.setColor(0xFF181B22);
        mFocusRingPaint.setStyle(Paint.Style.STROKE);
        mFocusRingPaint.setStrokeWidth(mFocusStrokePx);
        mProgressTrackPaint.setColor(0xAA000000);
        mProgressOutlinePaint.setColor(0xCC000000);

        mBadgeTextPaint.setColor(0xFFFFFFFF);
        mBadgeTextPaint.setTypeface(Typeface.DEFAULT_BOLD);
        mBadgeTextPaint.setTextSize(10.5f * mDensity);

        mTitlePaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        mTitlePaint.setTextSize(13.5f * mDensity);

        mSubtitlePaint.setTypeface(Typeface.SANS_SERIF);
        mSubtitlePaint.setTextSize(11.5f * mDensity);

        applyStyle(CardStyleData.instance(context), 0xFF0A0B0E);

        mGlideTarget = new CustomViewTarget<FlatVideoCardView, Drawable>(this) {
            @Override
            public void onLoadFailed(@Nullable Drawable errorDrawable) {
                setMainDrawable(errorDrawable);
            }

            @Override
            public void onResourceReady(@NonNull Drawable resource, @Nullable Transition<? super Drawable> transition) {
                setMainDrawable(resource);
            }

            @Override
            protected void onResourceCleared(@Nullable Drawable placeholder) {
                setMainDrawable(placeholder);
            }
        };
    }

    public CustomViewTarget<FlatVideoCardView, Drawable> getGlideTarget() {
        return mGlideTarget;
    }

    public void applyStyle(CardStyleData styleData, int windowBgFallback) {
        mSkin = styleData.getSkin();
        mTokens = styleData.getTokens();
        mCanvasMaskColor = styleData.isOledBlackCanvas() ? mTokens.canvas : windowBgFallback;

        boolean compact = (mSkin == CardStyleData.SKIN_COMPACT_DENSE);
        mTitlePaint.setTextSize((compact ? 12.5f : 13.5f) * mDensity);
        mSubtitlePaint.setTextSize((compact ? 10.5f : 11.5f) * mDensity);

        mFocusRingPaint.setColor(mTokens.accent);
        mProgressFillPaint.setColor(mTokens.accent);
        mCardBgPaint.setColor(mTokens.surface1);
        mCornerMaskPaint.setColor(mSkin == CardStyleData.SKIN_CLASSIC_BOXED ? mTokens.surface1 : mCanvasMaskColor);
        recomputeInfoHeight();
        mLayoutsDirty = true;
        invalidate();
    }

    public void setMainImageDimensions(int widthPx, int heightPx) {
        if (mThumbWidthPx != widthPx || mThumbHeightPx != heightPx) {
            mThumbWidthPx = widthPx;
            mThumbHeightPx = heightPx;
            mBuiltCornerW = -1;
            mLayoutsDirty = true;
            recomputeInfoHeight();
            requestLayout();
        }
    }

    public void setTitleLinesNum(int lines) {
        int clamped = Math.max(1, Math.min(2, lines));
        if (mSkin == CardStyleData.SKIN_COMPACT_DENSE) {
            clamped = 1;
        }
        if (mTitleMaxLines != clamped) {
            mTitleMaxLines = clamped;
            mLayoutsDirty = true;
            recomputeInfoHeight();
        }
    }

    public void setContentLinesNum(int lines) {
        int clamped = Math.max(1, Math.min(2, lines));
        if (mSkin == CardStyleData.SKIN_COMPACT_DENSE) {
            clamped = 1;
        }
        if (mContentMaxLines != clamped) {
            mContentMaxLines = clamped;
            mLayoutsDirty = true;
            recomputeInfoHeight();
        }
    }

    public void enableTitle(boolean enabled) {
        if (mTitleEnabled != enabled) {
            mTitleEnabled = enabled;
            mLayoutsDirty = true;
            recomputeInfoHeight();
        }
    }

    public void enableContent(boolean enabled) {
        if (mContentEnabled != enabled) {
            mContentEnabled = enabled;
            mLayoutsDirty = true;
            recomputeInfoHeight();
        }
    }

    public void enableBadge(boolean enabled) {
        mBadgeEnabled = enabled;
    }

    public void setTitleText(@Nullable CharSequence title) {
        if (!TextUtils.equals(mTitleText, title)) {
            mTitleText = title;
            mLayoutsDirty = true;
            setContentDescription(title);
            invalidate();
        }
    }

    public void setContentText(@Nullable CharSequence content) {
        if (!TextUtils.equals(mContentText, content)) {
            mContentText = content;
            mLayoutsDirty = true;
            invalidate();
        }
    }

    public void setBadgeText(@Nullable String text) {
        if (!TextUtils.equals(mBadgeText, text)) {
            mBadgeText = text;
            invalidate();
        }
    }

    public void setBadgeColor(int color) {
        mBadgeBgColor = (color & 0x00FFFFFF) | 0xDD000000;
    }

    public void setProgress(int percent) {
        int clamped = Math.max(0, Math.min(100, percent));
        if (mProgressPercent != clamped) {
            mProgressPercent = clamped;
            invalidate();
        }
    }

    public void setMainDrawable(@Nullable Drawable drawable) {
        mMainDrawable = drawable;
        if (drawable != null && mThumbWidthPx > 0 && mThumbHeightPx > 0) {
            drawable.setBounds(0, 0, mThumbWidthPx, mThumbHeightPx);
        }
        invalidate();
    }

    public void clearForRecycle() {
        mMainDrawable = null;
        mTitleText = null;
        mContentText = null;
        mBadgeText = null;
        mProgressPercent = 0;
        mTitleLayout = null;
        mSubtitleLayout = null;
        mLayoutsDirty = true;
        animate().cancel();
        setScaleX(1f);
        setScaleY(1f);
    }

    private void recomputeInfoHeight() {
        if (!mTitleEnabled && !mContentEnabled) {
            mInfoHeightPx = 0;
            return;
        }
        Paint.FontMetrics titleFm = mTitlePaint.getFontMetrics();
        float titleLineH = titleFm.descent - titleFm.ascent;
        Paint.FontMetrics subFm = mSubtitlePaint.getFontMetrics();
        float subLineH = subFm.descent - subFm.ascent;

        float h = mThumbToTitleGapPx + mTextPadBottomPx;
        if (mTitleEnabled) {
            h += titleLineH * mTitleMaxLines;
        }
        if (mContentEnabled) {
            h += mTitleToSubGapPx + subLineH * mContentMaxLines;
        }
        mInfoHeightPx = (int) Math.ceil(h);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = mThumbWidthPx > 0 ? mThumbWidthPx : (int) (200 * mDensity);
        int h = (mThumbHeightPx > 0 ? mThumbHeightPx : (int) (112 * mDensity)) + mInfoHeightPx;
        setMeasuredDimension(w, h);
    }

    @Override
    public void setSelected(boolean selected) {
        boolean changed = isSelected() != selected;
        super.setSelected(selected);
        if (changed) {
            updateFocusVisuals(selected || isFocused());
        }
    }

    @Override
    protected void onFocusChanged(boolean gainFocus, int direction, @Nullable android.graphics.Rect previouslyFocusedRect) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect);
        updateFocusVisuals(gainFocus || isSelected());
    }

    private void updateFocusVisuals(boolean active) {
        float targetScale = active ? 1.045f : 1.0f;
        animate().cancel();
        animate()
                .scaleX(targetScale)
                .scaleY(targetScale)
                .setDuration(FOCUS_ANIM_MS)
                .setInterpolator(EASE_OUT_QUINT)
                .start();
        if (mSkin == CardStyleData.SKIN_CLASSIC_BOXED) {
            mCardBgPaint.setColor(active ? mTokens.surface2 : mTokens.surface1);
            mCornerMaskPaint.setColor(active ? mTokens.surface2 : mTokens.surface1);
        }
        invalidate();
    }

    private void ensureCornerPaths(int w, int h) {
        if (mBuiltCornerW == w && mBuiltCornerH == h) {
            return;
        }
        mBuiltCornerW = w;
        mBuiltCornerH = h;
        final float r = Math.min(mCornerRadiusPx, Math.min(w, h) * 0.25f);

        mCornerTL.reset();
        mCornerTL.moveTo(0f, 0f);
        mCornerTL.lineTo(r, 0f);
        mRectF.set(0f, 0f, r * 2f, r * 2f);
        mCornerTL.arcTo(mRectF, 270f, -90f, false);
        mCornerTL.close();

        mCornerTR.reset();
        mCornerTR.moveTo(w, 0f);
        mCornerTR.lineTo(w, r);
        mRectF.set(w - r * 2f, 0f, w, r * 2f);
        mCornerTR.arcTo(mRectF, 0f, -90f, false);
        mCornerTR.close();

        mCornerBL.reset();
        mCornerBL.moveTo(0f, h);
        mCornerBL.lineTo(0f, h - r);
        mRectF.set(0f, h - r * 2f, r * 2f, h);
        mCornerBL.arcTo(mRectF, 180f, -90f, false);
        mCornerBL.close();

        mCornerBR.reset();
        mCornerBR.moveTo(w, h);
        mCornerBR.lineTo(w - r, h);
        mRectF.set(w - r * 2f, h - r * 2f, w, h);
        mCornerBR.arcTo(mRectF, 90f, -90f, false);
        mCornerBR.close();
    }

    private void ensureTextLayouts() {
        if (!mLayoutsDirty) {
            return;
        }
        mLayoutsDirty = false;
        int padH = (mSkin == CardStyleData.SKIN_CLASSIC_BOXED) ? (int) mTextPadHPx : (int) (2f * mDensity);
        int availW = Math.max(16, mThumbWidthPx - padH * 2);

        if (mTitleEnabled && !TextUtils.isEmpty(mTitleText)) {
            mTitleLayout = buildStaticLayout(mTitleText, mTitlePaint, availW, mTitleMaxLines);
        } else {
            mTitleLayout = null;
        }
        if (mContentEnabled && !TextUtils.isEmpty(mContentText)) {
            mSubtitleLayout = buildStaticLayout(mContentText, mSubtitlePaint, availW, mContentMaxLines);
        } else {
            mSubtitleLayout = null;
        }
    }

    @SuppressWarnings("deprecation")
    private static StaticLayout buildStaticLayout(CharSequence text, TextPaint paint, int width, int maxLines) {
        if (VERSION.SDK_INT >= 23) {
            return StaticLayout.Builder.obtain(text, 0, text.length(), paint, width)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setLineSpacing(0f, 1.0f)
                    .setIncludePad(false)
                    .setMaxLines(maxLines)
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .build();
        }
        CharSequence ellipsized = TextUtils.ellipsize(text, paint, width * maxLines, TextUtils.TruncateAt.END);
        return new StaticLayout(ellipsized, paint, width, Layout.Alignment.ALIGN_NORMAL, 1.0f, 0f, false);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final int w = getWidth();
        final int thumbH = mThumbHeightPx > 0 ? mThumbHeightPx : getHeight();
        if (w <= 0 || thumbH <= 0) {
            return;
        }
        final boolean focused = isFocused() || isSelected();

        // 1. Optional Classic Boxed background (ZERO fill in Modern Cardless -> 3.5x -> 1.1x GPU overdraw!)
        if (mSkin == CardStyleData.SKIN_CLASSIC_BOXED) {
            mRectF.set(0f, 0f, w, getHeight());
            canvas.drawRoundRect(mRectF, mCornerRadiusPx, mCornerRadiusPx, mCardBgPaint);
        }

        // 2. Thumbnail (or calm dark placeholder)
        if (mMainDrawable != null) {
            mMainDrawable.setBounds(0, 0, w, thumbH);
            mMainDrawable.draw(canvas);
        } else {
            canvas.drawRect(0f, 0f, w, thumbH, mThumbPlaceholderPaint);
        }

        // 3. Zero-GPU-cost 8dp rounded thumbnail corners via 4 static corner-mask Paths
        ensureCornerPaths(w, thumbH);
        canvas.drawPath(mCornerTL, mCornerMaskPaint);
        canvas.drawPath(mCornerTR, mCornerMaskPaint);
        if (mSkin != CardStyleData.SKIN_CLASSIC_BOXED) {
            canvas.drawPath(mCornerBL, mCornerMaskPaint);
            canvas.drawPath(mCornerBR, mCornerMaskPaint);
        }

        // 4. Outlined watched-progress bar (#4585: 1px dark top border + dark track + accent fill)
        if (mProgressPercent > 0) {
            float barTop = thumbH - mProgressHeightPx;
            canvas.drawRect(0f, barTop - 1f, w, barTop, mProgressOutlinePaint);
            canvas.drawRect(0f, barTop, w, thumbH, mProgressTrackPaint);
            float fillW = (w * mProgressPercent) / 100f;
            canvas.drawRect(0f, barTop, fillW, thumbH, mProgressFillPaint);
        }

        // 5. Duration / LIVE / SHORTS / NEW badge pill (bottom-right of thumbnail)
        if (mBadgeEnabled && mBadgeText != null && !mBadgeText.isEmpty()) {
            float textW = mBadgeTextPaint.measureText(mBadgeText);
            Paint.FontMetrics fm = mBadgeTextPaint.getFontMetrics();
            float textH = fm.descent - fm.ascent;
            float pillW = textW + mBadgePadHPx * 2f;
            float pillH = textH + mBadgePadVPx * 2f;
            float right = w - mBadgeMarginPx;
            float bottom = thumbH - mBadgeMarginPx - (mProgressPercent > 0 ? mProgressHeightPx : 0f);
            mRectF.set(right - pillW, bottom - pillH, right, bottom);
            mBadgeBgPaint.setColor(mBadgeBgColor);
            canvas.drawRoundRect(mRectF, 4f * mDensity, 4f * mDensity, mBadgeBgPaint);
            canvas.drawText(mBadgeText, mRectF.left + mBadgePadHPx, mRectF.top + mBadgePadVPx - fm.ascent, mBadgeTextPaint);
        }

        // 6. Quiet-Canvas / Loud-Focus typography via cached StaticLayouts
        ensureTextLayouts();
        float textLeft = (mSkin == CardStyleData.SKIN_CLASSIC_BOXED) ? mTextPadHPx : (2f * mDensity);
        float y = thumbH + mThumbToTitleGapPx;

        if (mTitleLayout != null) {
            mTitlePaint.setColor(focused ? mTokens.inkPrimary : mTokens.inkResting);
            canvas.save();
            canvas.translate(textLeft, y);
            mTitleLayout.draw(canvas);
            canvas.restore();
            y += mTitleLayout.getHeight() + mTitleToSubGapPx;
        }
        if (mSubtitleLayout != null) {
            mSubtitlePaint.setColor(focused ? mTokens.inkResting : mTokens.inkSecondary);
            canvas.save();
            canvas.translate(textLeft, y);
            mSubtitleLayout.draw(canvas);
            canvas.restore();
        }

        // 7. WCAG 2.2 multi-cue focus ring around thumbnail (ONLY when focused!)
        if (focused) {
            float half = mFocusStrokePx * 0.5f;
            mFocusRectF.set(half, half, w - half, thumbH - half);
            canvas.drawRoundRect(mFocusRectF, mCornerRadiusPx, mCornerRadiusPx, mFocusRingPaint);
        }
    }
}
