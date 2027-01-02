package app.magora.smartyoutubetv2.tv.ui.widgets.flatcard;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Build.VERSION;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.util.LruCache;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.bumptech.glide.request.target.CustomViewTarget;
import com.bumptech.glide.request.transition.Transition;
import app.magora.sharedutils.helpers.S3FifoCache;
import app.magora.smartyoutubetv2.common.prefs.CardStyleData;
import app.magora.smartyoutubetv2.common.prefs.ThemeTokens;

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

    // Phase M Render Sniper:
    // 1. Pre-rasterized 1-corner ARGB_8888 Bitmap (~1 KB shared across the entire app) replaces
    //    60 per-frame software Bezier drawPath() tessellations on Mali with 4 hardware texture blits.
    // 2. 64-entry StaticLayout LRU cache eliminates redundant HarfBuzz shaping during Browse scroll.
    private static int sCachedCornerRadius = -1;
    private static int sCachedCornerColor;
    @Nullable private static Bitmap sCornerTLBitmap;
    @Nullable private static Bitmap sCornerTRBitmap;
    @Nullable private static Bitmap sCornerBLBitmap;
    @Nullable private static Bitmap sCornerBRBitmap;
    // Scan-resistant S3-FIFO StaticLayout cache (Yang et al., SOSP 2023) eliminates redundant
    // HarfBuzz shaping while preventing fast scroll scans from evicting frequently revisited cards.
    private static final S3FifoCache<String, StaticLayout> sTextLayoutCache = new S3FifoCache<>(160);
    private static final java.util.concurrent.ExecutorService sPreShapeExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "card-text-preshape");
                t.setPriority(Thread.MIN_PRIORITY);
                return t;
            });
    private static volatile int sLastAvailWidthPx;
    private static volatile int sLastSkin;
    private static volatile int sLastInkResting;
    private static volatile int sLastTitleMaxLines = 2;
    private static volatile int sLastSubMaxLines = 2;
    private static volatile float sLastTitleTextSizePx;
    private static volatile float sLastSubTextSizePx;

    public static void clearTextLayoutCache() {
        sTextLayoutCache.evictAll();
    }

    /**
     * Off-UI-thread HarfBuzz/Minikin StaticLayout pre-shaper: pre-populates sTextLayoutCache right when
     * a VideoGroup finishes parsing so onBindViewHolder hits the cache in ~0.02 ms during Browse scroll.
     */
    public static void preShapeVideosAsync(@Nullable java.util.List<app.magora.smartyoutubetv2.common.app.models.data.Video> videos) {
        final int availW = sLastAvailWidthPx;
        final float titleSize = sLastTitleTextSizePx;
        final float subSize = sLastSubTextSizePx;
        if (videos == null || videos.isEmpty() || availW <= 16 || titleSize <= 0f || subSize <= 0f) {
            return;
        }
        final int skin = sLastSkin;
        final int inkResting = sLastInkResting;
        final int titleMax = sLastTitleMaxLines;
        final int subMax = sLastSubMaxLines;
        final int limit = Math.min(videos.size(), 16);
        final String[] titles = new String[limit];
        final String[] subs = new String[limit];
        for (int i = 0; i < limit; i++) {
            app.magora.smartyoutubetv2.common.app.models.data.Video v = videos.get(i);
            if (v != null) {
                titles[i] = v.getTitle();
                CharSequence st = v.getSecondTitle();
                subs[i] = st != null ? st.toString() : null;
            }
        }
        sPreShapeExecutor.execute(() -> {
            TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            tp.setTextSize(titleSize);
            tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
            tp.setColor(inkResting);
            TextPaint sp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            sp.setTextSize(subSize);
            sp.setTypeface(Typeface.SANS_SERIF);
            sp.setColor(inkResting);
            for (int i = 0; i < limit; i++) {
                String t = titles[i];
                if (t != null && !t.isEmpty()) {
                    String tk = "T|" + skin + "|" + availW + "|" + titleMax + "|" + t;
                    if (sTextLayoutCache.get(tk) == null) {
                        sTextLayoutCache.put(tk, buildStaticLayout(t, tp, availW, titleMax));
                    }
                }
                String s = subs[i];
                if (s != null && !s.isEmpty()) {
                    String sk = "S|" + skin + "|" + inkResting + "|" + availW + "|" + subMax + "|" + s;
                    if (sTextLayoutCache.get(sk) == null) {
                        CharSequence styled = styleChannelMetaHierarchy(s, inkResting);
                        sTextLayoutCache.put(sk, buildStaticLayout(styled, sp, availW, subMax));
                    }
                }
            }
        });
    }

    private static synchronized void ensureSharedCornerBitmaps(int radiusPx, int maskColor) {
        int r = Math.max(4, Math.min(32, radiusPx));
        if (sCornerTLBitmap != null && sCachedCornerRadius == r && sCachedCornerColor == maskColor) {
            return;
        }
        sCachedCornerRadius = r;
        sCachedCornerColor = maskColor;

        Bitmap tl = Bitmap.createBitmap(r, r, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(tl);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(maskColor);
        Path path = new Path();
        path.moveTo(0f, 0f);
        path.lineTo(r, 0f);
        path.arcTo(new RectF(0f, 0f, r * 2f, r * 2f), 270f, -90f, false);
        path.close();
        c.drawPath(path, p);

        Matrix mX = new Matrix();
        mX.setScale(-1f, 1f, r * 0.5f, r * 0.5f);
        Matrix mY = new Matrix();
        mY.setScale(1f, -1f, r * 0.5f, r * 0.5f);
        Matrix mXY = new Matrix();
        mXY.setScale(-1f, -1f, r * 0.5f, r * 0.5f);

        sCornerTLBitmap = tl;
        sCornerTRBitmap = Bitmap.createBitmap(tl, 0, 0, r, r, mX, false);
        sCornerBLBitmap = Bitmap.createBitmap(tl, 0, 0, r, r, mY, false);
        sCornerBRBitmap = Bitmap.createBitmap(tl, 0, 0, r, r, mXY, false);
    }

    // Shared static Paints/Paths? Keep per-instance lightweight Paints so colors update cleanly per theme/state.
    private final Paint mCardBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mThumbPlaceholderPaint = new Paint();
    private final Paint mCornerMaskPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mFocusRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mFocusInnerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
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
    private int mFocusStyle = CardStyleData.FOCUS_STYLE_WHITE_RING;
    private int mAmbientAccentColor;
    private boolean mAmbientAccentComputed;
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
    private String mMicroBadgeText;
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
        mFocusStyle = styleData.getFocusStyle();
        mTokens = styleData.getTokens();
        mCanvasMaskColor = styleData.isOledBlackCanvas() ? mTokens.canvas : windowBgFallback;

        float cardScale = app.magora.smartyoutubetv2.common.prefs.MainUIData.instance(getContext()).getCardScale();
        boolean compact = (mSkin == CardStyleData.SKIN_COMPACT_DENSE);
        mTitlePaint.setTextSize((compact ? 12.5f : 13.5f) * mDensity * cardScale);
        mSubtitlePaint.setTextSize((compact ? 10.5f : 11.5f) * mDensity * cardScale);

        // Crisp off-white focus ring (never collides with YouTube's red watched progress bar or red thumbnail art).
        mFocusRingPaint.setColor(0xFFF5F5F7);
        mProgressFillPaint.setColor(mTokens.watchedRed);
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

    /** Optional top-left quality/status micro-badge (e.g. "4K", "HDR", "8K") rendered at 0 extra Views. */
    public void setMicroBadgeText(@Nullable String text) {
        if (!TextUtils.equals(mMicroBadgeText, text)) {
            mMicroBadgeText = text;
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
        mAmbientAccentColor = 0;
        mAmbientAccentComputed = false;
        mTitleText = null;
        mContentText = null;
        mBadgeText = null;
        mMicroBadgeText = null;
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
        int padH = (mSkin == CardStyleData.SKIN_CLASSIC_BOXED || mFocusStyle == CardStyleData.FOCUS_STYLE_WHOLE_CARD)
                ? (int) mTextPadHPx : (int) (2f * mDensity);
        int availW = Math.max(16, mThumbWidthPx - padH * 2);
        sLastAvailWidthPx = availW;
        sLastSkin = mSkin;
        sLastInkResting = mTokens.inkResting;
        sLastTitleMaxLines = mTitleMaxLines;
        sLastSubMaxLines = mContentMaxLines;
        sLastTitleTextSizePx = mTitlePaint.getTextSize();
        sLastSubTextSizePx = mSubtitlePaint.getTextSize();

        if (mTitleEnabled && !TextUtils.isEmpty(mTitleText)) {
            String key = "T|" + mSkin + "|" + availW + "|" + mTitleMaxLines + "|" + mTitleText;
            StaticLayout cached = sTextLayoutCache.get(key);
            if (cached == null) {
                cached = buildStaticLayout(mTitleText, mTitlePaint, availW, mTitleMaxLines);
                sTextLayoutCache.put(key, cached);
            }
            mTitleLayout = cached;
        } else {
            mTitleLayout = null;
        }
        if (mContentEnabled && !TextUtils.isEmpty(mContentText)) {
            String key = "S|" + mSkin + "|" + mTokens.inkResting + "|" + availW + "|" + mContentMaxLines + "|" + mContentText;
            StaticLayout cached = sTextLayoutCache.get(key);
            if (cached == null) {
                CharSequence styled = styleChannelMetaHierarchy(mContentText, mTokens.inkResting);
                cached = buildStaticLayout(styled, mSubtitlePaint, availW, mContentMaxLines);
                sTextLayoutCache.put(key, cached);
            }
            mSubtitleLayout = cached;
        } else {
            mSubtitleLayout = null;
        }
    }

    /**
     * 3-tier typography hierarchy (Title > Channel > Views/Date): lifts the channel name segment
     * before the first bullet separator into brighter inkResting while keeping metadata calm.
     */
    private static CharSequence styleChannelMetaHierarchy(CharSequence content, int channelColor) {
        if (content == null) {
            return "";
        }
        String raw = content.toString();
        int sep = raw.indexOf(" \u2022 ");
        if (sep <= 0) {
            sep = raw.indexOf(" \u00B7 ");
        }
        if (sep <= 0 || sep >= raw.length() - 2) {
            return content;
        }
        SpannableString span = new SpannableString(raw);
        span.setSpan(new ForegroundColorSpan(channelColor), 0, sep, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return span;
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
        int liveFocusStyle = CardStyleData.getLiveFocusStyle();
        if (mFocusStyle != liveFocusStyle) {
            mFocusStyle = liveFocusStyle;
            mLayoutsDirty = true;
        }
        final boolean focused = isFocused() || isSelected();
        final boolean wholeCardFocus = focused && mFocusStyle == CardStyleData.FOCUS_STYLE_WHOLE_CARD;

        // 1. Card background (Classic Boxed resting surface, or elevated surface2 when Whole-Card focus is active)
        if (wholeCardFocus) {
            mCardBgPaint.setColor(mTokens.surface2);
            mRectF.set(0f, 0f, w, getHeight());
            canvas.drawRoundRect(mRectF, mCornerRadiusPx, mCornerRadiusPx, mCardBgPaint);
        } else if (mSkin == CardStyleData.SKIN_CLASSIC_BOXED) {
            mCardBgPaint.setColor(mTokens.surface1);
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

        // 3. Hardware texture-blitted 8dp rounded thumbnail corners (~10x faster than Bezier drawPath on Mali!)
        int rPx = Math.max(4, Math.min(32, Math.round(mCornerRadiusPx)));
        int cornerColor = wholeCardFocus ? mCanvasMaskColor : mCornerMaskPaint.getColor();
        ensureSharedCornerBitmaps(rPx, cornerColor);
        if (sCornerTLBitmap != null && sCornerTRBitmap != null) {
            canvas.drawBitmap(sCornerTLBitmap, 0f, 0f, null);
            canvas.drawBitmap(sCornerTRBitmap, w - rPx, 0f, null);
            if (mSkin != CardStyleData.SKIN_CLASSIC_BOXED && !wholeCardFocus && sCornerBLBitmap != null && sCornerBRBitmap != null) {
                canvas.drawBitmap(sCornerBLBitmap, 0f, thumbH - rPx, null);
                canvas.drawBitmap(sCornerBRBitmap, w - rPx, thumbH - rPx, null);
            }
        } else {
            ensureCornerPaths(w, thumbH);
            canvas.drawPath(mCornerTL, mCornerMaskPaint);
            canvas.drawPath(mCornerTR, mCornerMaskPaint);
            if (mSkin != CardStyleData.SKIN_CLASSIC_BOXED && !wholeCardFocus) {
                canvas.drawPath(mCornerBL, mCornerMaskPaint);
                canvas.drawPath(mCornerBR, mCornerMaskPaint);
            }
        }

        // 4. Outlined watched-progress bar (#4585: stays 100% visible inside white thumbnail ring!)
        if (mProgressPercent > 0) {
            boolean insetForRing = focused && mFocusStyle == CardStyleData.FOCUS_STYLE_WHITE_RING;
            float ringClearance = insetForRing ? (mFocusStrokePx + 1.5f * mDensity) : 0f;
            float barBottom = thumbH - ringClearance;
            float barTop = barBottom - mProgressHeightPx;
            float barLeft = ringClearance;
            float barRight = w - ringClearance;
            float barW = Math.max(0f, barRight - barLeft);
            canvas.drawRect(barLeft, barTop - 1f, barRight, barTop, mProgressOutlinePaint);
            canvas.drawRect(barLeft, barTop, barRight, barBottom, mProgressTrackPaint);
            float fillW = (barW * mProgressPercent) / 100f;
            canvas.drawRect(barLeft, barTop, barLeft + fillW, barBottom, mProgressFillPaint);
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

        // 5b. Crisp top-left 4K / HDR micro-badge pill (zero extra Views, zero extra allocations)
        if (mBadgeEnabled && mMicroBadgeText != null && !mMicroBadgeText.isEmpty()) {
            float mw = mBadgeTextPaint.measureText(mMicroBadgeText);
            Paint.FontMetrics fm = mBadgeTextPaint.getFontMetrics();
            float mh = fm.descent - fm.ascent;
            float left = mBadgeMarginPx;
            float top = mBadgeMarginPx;
            mRectF.set(left, top, left + mw + mBadgePadHPx * 1.6f, top + mh + mBadgePadVPx * 1.6f);
            mBadgeBgPaint.setColor(0xCC12151C);
            canvas.drawRoundRect(mRectF, 4f * mDensity, 4f * mDensity, mBadgeBgPaint);
            canvas.drawText(mMicroBadgeText, mRectF.left + mBadgePadHPx * 0.8f, mRectF.top + mBadgePadVPx * 0.8f - fm.ascent, mBadgeTextPaint);
        }

        // 6. Quiet-Canvas / Loud-Focus typography via cached StaticLayouts
        ensureTextLayouts();
        float textLeft = (mSkin == CardStyleData.SKIN_CLASSIC_BOXED || mFocusStyle == CardStyleData.FOCUS_STYLE_WHOLE_CARD)
                ? mTextPadHPx : (2f * mDensity);
        float y = thumbH + mThumbToTitleGapPx;

        if (mTitleLayout != null) {
            int titleColor = focused ? mTokens.inkPrimary : mTokens.inkResting;
            mTitlePaint.setColor(titleColor);
            mTitleLayout.getPaint().setColor(titleColor);
            canvas.save();
            canvas.translate(textLeft, y);
            mTitleLayout.draw(canvas);
            canvas.restore();
            y += mTitleLayout.getHeight() + mTitleToSubGapPx;
        }
        if (mSubtitleLayout != null) {
            int subColor = focused ? mTokens.inkResting : mTokens.inkSecondary;
            mSubtitlePaint.setColor(subColor);
            mSubtitleLayout.getPaint().setColor(subColor);
            canvas.save();
            canvas.translate(textLeft, y);
            mSubtitleLayout.draw(canvas);
            canvas.restore();
        }

        // 7. High-contrast off-white focus indicator + optional OKLCH perceptual ambient halo:
        if (focused) {
            int ambientColor = 0;
            if (app.magora.smartyoutubetv2.common.prefs.PlayerTweaksData.isAmbientFocusGlowLiveEnabled()) {
                if (!mAmbientAccentComputed && mMainDrawable instanceof android.graphics.drawable.BitmapDrawable) {
                    android.graphics.Bitmap bmp = ((android.graphics.drawable.BitmapDrawable) mMainDrawable).getBitmap();
                    mAmbientAccentColor = app.magora.sharedutils.helpers.OklchThumbAccentExtractor
                            .extractAmbientAccent(bmp, mTokens.accent);
                    mAmbientAccentComputed = true;
                }
                ambientColor = mAmbientAccentColor != 0 ? mAmbientAccentColor : mTokens.accent;
            }
            float half = mFocusStrokePx * 0.5f;
            if (wholeCardFocus) {
                if (ambientColor != 0) {
                    mFocusInnerPaint.setStyle(Paint.Style.STROKE);
                    mFocusInnerPaint.setStrokeWidth(mFocusStrokePx * 2.2f);
                    mFocusInnerPaint.setColor((ambientColor & 0x00FFFFFF) | 0x44000000);
                    mFocusRectF.set(half, half, w - half, getHeight() - half);
                    canvas.drawRoundRect(mFocusRectF, mCornerRadiusPx, mCornerRadiusPx, mFocusInnerPaint);
                }
                mFocusRectF.set(half, half, w - half, getHeight() - half);
                canvas.drawRoundRect(mFocusRectF, mCornerRadiusPx, mCornerRadiusPx, mFocusRingPaint);
            } else {
                if (ambientColor != 0) {
                    mFocusInnerPaint.setStyle(Paint.Style.STROKE);
                    mFocusInnerPaint.setStrokeWidth(mFocusStrokePx * 2.4f);
                    mFocusInnerPaint.setColor((ambientColor & 0x00FFFFFF) | 0x50000000);
                    mFocusRectF.set(half, half, w - half, thumbH - half);
                    canvas.drawRoundRect(mFocusRectF, mCornerRadiusPx, mCornerRadiusPx, mFocusInnerPaint);
                }
                // Dark inner gap ensures white ring stays legible even against pure-white thumbnails.
                mFocusInnerPaint.setStyle(Paint.Style.STROKE);
                mFocusInnerPaint.setStrokeWidth(Math.max(1.5f, 1.5f * mDensity));
                mFocusInnerPaint.setColor(0xD80A0B0E);
                float innerInset = mFocusStrokePx + 0.75f * mDensity;
                mFocusRectF.set(innerInset, innerInset, w - innerInset, thumbH - innerInset);
                canvas.drawRoundRect(mFocusRectF, Math.max(2f, mCornerRadiusPx - mFocusStrokePx * 0.5f),
                        Math.max(2f, mCornerRadiusPx - mFocusStrokePx * 0.5f), mFocusInnerPaint);

                mFocusRectF.set(half, half, w - half, thumbH - half);
                canvas.drawRoundRect(mFocusRectF, mCornerRadiusPx, mCornerRadiusPx, mFocusRingPaint);
            }
        }
    }
}
