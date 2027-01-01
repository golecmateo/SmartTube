package com.liskovsoft.smartyoutubetv2.tv.ui.widgets.complexcardview;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.util.AttributeSet;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ImageView.ScaleType;

import com.bumptech.glide.Glide;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.ui.widgets.embedplayer.EmbedPlayerView;
import com.liskovsoft.smartyoutubetv2.tv.util.ViewUtil;

import java.lang.ref.WeakReference;

/**
 * Single-pass FrameLayout video card media view.
 * Draws the watched progress bar and duration/LIVE/SHORTS badge directly on Canvas in
 * {@link #dispatchDraw(Canvas)} with zero per-frame allocations, eliminating 4 child Views
 * per card (LinearLayout, TextView, CardProgressBar, and unused preview FrameLayout).
 */
public class ComplexImageView extends FrameLayout {
    private static final long PLAYER_START_DELAY_MS = 2_000;
    private static final int PROGRESS_TRACK_COLOR = 0xB81E1E1E;
    private static final int PROGRESS_OUTLINE_COLOR = 0xCC000000;
    private static final int PROGRESS_FILL_COLOR = 0xFFE53935;
    private static final int BADGE_TEXT_COLOR = 0xFFF5F5F7;
    private static final int FOCUS_RING_COLOR = 0xFFF5F5F7;

    private static Paint sRectPaint;
    private static Paint sCornerMaskPaint;
    private static Paint sFocusRingPaint;
    private static TextPaint sBadgeTextPaint;
    private static Path sCornerPathTL;
    private static Path sCornerPathTR;
    private static Path sCornerPathBL;
    private static Path sCornerPathBR;
    private static float sCornerRadiusPx;
    private static float sFocusRingHalfStrokePx;
    private static float sBadgeMarginPx;
    private static float sBadgePadHPx;
    private static float sBadgePadVPx;
    private static float sProgressHeightPx;
    private static float sBadgeTextHeightPx;
    private static float sBadgeTextBaselineOffsetPx;

    private final RectF mScratchRect = new RectF();
    private ImageView mMainImage;
    private ImageView mPreviewImage;
    private EmbedPlayerView mPreviewPlayer;
    private FrameLayout mPreviewContainer;
    private int mPreviewWidth;
    private int mPreviewHeight;
    private Runnable mCreateAndStartPlayer;
    private WeakReference<Video> mVideo;
    private boolean mIsPreviewUrlEnabled;
    private boolean mMute;

    private String mBadgeText;
    private float mBadgeTextWidth;
    private int mBadgeColor = Color.BLACK;
    private int mProgress;
    private int mCornerMaskColor = 0xFF121212;
    private boolean mCardFocused;

    public ComplexImageView(Context context) {
        super(context);
        init();
    }

    public ComplexImageView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public ComplexImageView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        ensureSharedPaints(getContext());
        inflate(getContext(), R.layout.text_badge_image_view, this);
        mMainImage = findViewById(R.id.main_image);
    }

    private static void ensureSharedPaints(Context context) {
        if (sRectPaint != null) {
            return;
        }
        Resources res = context.getResources();
        float density = res.getDisplayMetrics().density;

        sRectPaint = new Paint();
        sRectPaint.setStyle(Paint.Style.FILL);

        // Zero-GPU-cost rounded corner masks (4 pre-allocated static corner Paths, 0 clipPath / 0 GPU FBOs, #5461).
        sCornerRadiusPx = 8f * density;
        sCornerMaskPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        sCornerMaskPaint.setStyle(Paint.Style.FILL);
        sCornerPathTL = buildCornerMaskPath(sCornerRadiusPx, true, true);
        sCornerPathTR = buildCornerMaskPath(sCornerRadiusPx, false, true);
        sCornerPathBL = buildCornerMaskPath(sCornerRadiusPx, true, false);
        sCornerPathBR = buildCornerMaskPath(sCornerRadiusPx, false, false);

        // Multi-cue WCAG 2.2 focus ring paint (#4585).
        float ringStrokePx = 2.5f * density;
        sFocusRingHalfStrokePx = ringStrokePx * 0.5f;
        sFocusRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        sFocusRingPaint.setStyle(Paint.Style.STROKE);
        sFocusRingPaint.setStrokeWidth(ringStrokePx);
        sFocusRingPaint.setColor(FOCUS_RING_COLOR);

        sBadgeTextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        sBadgeTextPaint.setColor(BADGE_TEXT_COLOR);
        sBadgeTextPaint.setTypeface(Typeface.DEFAULT);
        sBadgeTextPaint.setTextSize(res.getDimension(R.dimen.card_badge_text_size));

        Paint.FontMetrics fm = sBadgeTextPaint.getFontMetrics();
        sBadgeTextHeightPx = fm.descent - fm.ascent;
        sBadgeTextBaselineOffsetPx = -fm.ascent;

        sBadgeMarginPx = res.getDimension(R.dimen.lb_basic_card_info_badge_margin);
        sBadgePadHPx = res.getDimension(R.dimen.lb_details_description_title_padding_adjust_bottom);
        sBadgePadVPx = Math.max(1f, density);
        sProgressHeightPx = Math.max(3f * density, sBadgeMarginPx * 0.5f);
    }

    /**
     * Builds a single [0..r]x[0..r] corner mask Path representing the outer corner wedge outside a
     * quarter-circle of radius r, allowing rounded corners without clipPath or saveLayer.
     */
    private static Path buildCornerMaskPath(float r, boolean left, boolean top) {
        Path p = new Path();
        if (left && top) {
            p.moveTo(0f, 0f);
            p.lineTo(r, 0f);
            p.arcTo(new RectF(0f, 0f, 2f * r, 2f * r), 270f, -90f, false);
            p.close();
        } else if (!left && top) {
            p.moveTo(r, 0f);
            p.lineTo(r, r);
            p.arcTo(new RectF(-r, 0f, r, 2f * r), 0f, -90f, false);
            p.close();
        } else if (left) {
            p.moveTo(0f, r);
            p.lineTo(0f, 0f);
            p.arcTo(new RectF(0f, -r, 2f * r, r), 180f, -90f, false);
            p.close();
        } else {
            p.moveTo(r, r);
            p.lineTo(0f, r);
            p.arcTo(new RectF(-r, -r, r, r), 90f, -90f, false);
            p.close();
        }
        return p;
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);

        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) {
            return;
        }

        float bottomY = height;

        // 1. Outlined watched progress bar at the bottom edge of the thumbnail (#4585)
        if (mProgress > 0) {
            float barTop = bottomY - sProgressHeightPx;
            sRectPaint.setColor(PROGRESS_OUTLINE_COLOR);
            canvas.drawRect(0f, barTop - 1f, width, barTop, sRectPaint);
            sRectPaint.setColor(PROGRESS_TRACK_COLOR);
            canvas.drawRect(0f, barTop, width, bottomY, sRectPaint);

            float clamped = Math.min(100, mProgress) / 100f;
            sRectPaint.setColor(PROGRESS_FILL_COLOR);
            canvas.drawRect(0f, barTop, width * clamped, bottomY, sRectPaint);
            bottomY = barTop;
        }

        // 2. Duration / LIVE / SHORTS / NEW badge pill at bottom-right
        if (mBadgeText != null && !mBadgeText.isEmpty()) {
            float boxWidth = mBadgeTextWidth + sBadgePadHPx * 2f;
            float boxHeight = sBadgeTextHeightPx + sBadgePadVPx * 2f;
            float right = width - sBadgeMarginPx;
            float left = Math.max(sBadgeMarginPx, right - boxWidth);
            float bottom = bottomY - (mProgress > 0 ? sBadgeMarginPx * 0.5f : sBadgeMarginPx);
            float top = bottom - boxHeight;

            sRectPaint.setColor(mBadgeColor);
            mScratchRect.set(left, top, right, bottom);
            canvas.drawRoundRect(mScratchRect, 3f, 3f, sRectPaint);

            canvas.drawText(
                    mBadgeText,
                    left + sBadgePadHPx,
                    top + sBadgePadVPx + sBadgeTextBaselineOffsetPx,
                    sBadgeTextPaint
            );
        }

        // 3. Zero-GPU-cost 8dp rounded top corners (#5461) using pre-allocated corner wedges
        if (mCornerMaskColor != Color.TRANSPARENT && width > sCornerRadiusPx * 2f && height > sCornerRadiusPx * 2f) {
            sCornerMaskPaint.setColor(mCornerMaskColor);
            canvas.drawPath(sCornerPathTL, sCornerMaskPaint);
            int save = canvas.save();
            canvas.translate(width - sCornerRadiusPx, 0f);
            canvas.drawPath(sCornerPathTR, sCornerMaskPaint);
            canvas.restoreToCount(save);
        }

        // 4. Multi-cue WCAG 2.2 focus ring around focused card thumbnail
        if (mCardFocused) {
            float inset = sFocusRingHalfStrokePx;
            mScratchRect.set(inset, inset, width - inset, height - inset);
            canvas.drawRoundRect(mScratchRect, sCornerRadiusPx, sCornerRadiusPx, sFocusRingPaint);
        }
    }

    public void setCornerMaskColor(int color) {
        if (mCornerMaskColor != color) {
            mCornerMaskColor = color;
            invalidate();
        }
    }

    public void setCardFocused(boolean focused) {
        if (mCardFocused != focused) {
            mCardFocused = focused;
            invalidate();
        }
    }

    /**
     * Main trick is to apply visibility to child image views<br/>
     * See: androidx.leanback.widget.BaseCardView#findChildrenViews()
     */
    @Override
    public void setVisibility(int visibility) {
        super.setVisibility(visibility);
        if (mMainImage != null) {
            mMainImage.setVisibility(visibility);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);

        if (!hasWindowFocus) {
            stopPlayback();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();

        stopPlayback();
    }

    /**
     * Sets the badge text.
     */
    public void setBadgeText(String text) {
        if (text == null ? mBadgeText == null : text.equals(mBadgeText)) {
            return;
        }
        mBadgeText = text;
        mBadgeTextWidth = (text != null && !text.isEmpty()) ? sBadgeTextPaint.measureText(text) : 0f;
        invalidate();
    }

    public void setBadgeColor(int color) {
        if (mBadgeColor == color) {
            return;
        }
        mBadgeColor = color;
        if (mBadgeText != null) {
            invalidate();
        }
    }

    /**
     * Sets the progress.
     */
    public void setProgress(int percent) {
        int clamped = Math.max(0, Math.min(100, percent));
        if (mProgress == clamped) {
            return;
        }
        mProgress = clamped;
        invalidate();
    }

    public void setPreviewUrlEnabled(boolean enabled) {
        mIsPreviewUrlEnabled = enabled;
    }

    public void setPreview(Video video) {
        if (video != null) {
            mVideo = new WeakReference<>(video);
        }
    }

    public void setMute(boolean mute) {
        mMute = mute;
    }

    private FrameLayout ensurePreviewContainer() {
        if (mPreviewContainer == null) {
            mPreviewContainer = new FrameLayout(getContext());
            mPreviewContainer.setVisibility(View.GONE);
            addView(mPreviewContainer, new FrameLayout.LayoutParams(
                    LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        }
        return mPreviewContainer;
    }

    public void startPlayback() {
        if (getVideo() == null) {
            return;
        }

        if (mIsPreviewUrlEnabled) {
            if (getVideo().previewUrl == null)
                return;

            FrameLayout container = ensurePreviewContainer();
            if (mPreviewImage == null) {
                mPreviewImage = new ImageView(getContext());
                mPreviewImage.setScaleType(ScaleType.CENTER_CROP);
                mPreviewImage.setAdjustViewBounds(true);
                container.addView(mPreviewImage, new FrameLayout.LayoutParams(mPreviewWidth, mPreviewHeight));
                container.setVisibility(View.VISIBLE);
            }

            Glide.with(getContext().getApplicationContext()) // FIX: "You cannot start a load for a destroyed activity"
                    .load(getVideo().previewUrl)
                    .apply(ViewUtil.glideOptions())
                    .into(mPreviewImage);
        } else if (getVideo().videoId != null) {
            if (mCreateAndStartPlayer == null) {
                mCreateAndStartPlayer = this::createAndStartPlayer;
            }

            Utils.postDelayed(mCreateAndStartPlayer, PLAYER_START_DELAY_MS);
        }
    }

    private void createAndStartPlayer() {
        if (getVideo() == null) {
            return;
        }

        FrameLayout container = ensurePreviewContainer();
        if (mPreviewPlayer == null) {
            mPreviewPlayer = new EmbedPlayerView(getContext());
            mPreviewPlayer.setQuality(Math.min(mPreviewWidth, mPreviewHeight) < 300 ? EmbedPlayerView.QUALITY_LOW : EmbedPlayerView.QUALITY_NORMAL);
            mPreviewPlayer.setUseController(false);
            mPreviewPlayer.setMute(mMute);
            mPreviewPlayer.setBackgroundColor(Color.BLACK);
            container.addView(mPreviewPlayer, new FrameLayout.LayoutParams(mPreviewWidth, mPreviewHeight));
            container.setVisibility(View.VISIBLE);
        }

        mPreviewPlayer.openVideo(getVideo());
    }

    public void stopPlayback() {
        stopPlayback(false);
    }

    public void stopPlayback(boolean stopImmediately) {
        if (getVideo() == null) {
            return;
        }

        if (mIsPreviewUrlEnabled) {
            if (getVideo().previewUrl == null)
                return;

            if (mPreviewImage != null && mPreviewContainer != null) {
                mPreviewContainer.removeView(mPreviewImage);
                mPreviewContainer.setVisibility(View.GONE);
                mPreviewImage.setImageDrawable(null);
                Glide.with(getContext().getApplicationContext()).clear(mPreviewImage);
                mPreviewImage = null;
            }
        } else if (getVideo().videoId != null) {
            Utils.removeCallbacks(mCreateAndStartPlayer);

            if (mPreviewPlayer != null && mPreviewContainer != null) {
                mPreviewContainer.setVisibility(View.GONE);
                if (stopImmediately) {
                    mPreviewPlayer.finish();
                    mPreviewContainer.removeView(mPreviewPlayer);
                } else {
                    EmbedPlayerView epv = mPreviewPlayer;
                    FrameLayout container = mPreviewContainer;
                    epv.setMute(true);
                    Utils.postDelayed(() -> {
                        epv.finish();
                        container.removeView(epv);
                    }, 500);
                }
                mPreviewPlayer = null;
            }
        }
    }

    public void setMainImageAdjustViewBounds(boolean adjustViewBounds) {
        if (mPreviewImage != null) {
            mPreviewImage.setAdjustViewBounds(adjustViewBounds);
        }
    }

    public void setMainImageScaleType(ScaleType scaleType) {
        if (mPreviewImage != null) {
            mPreviewImage.setScaleType(scaleType);
        }
    }

    public void setMainImageDimensions(int width, int height) {
        mPreviewWidth = width;
        mPreviewHeight = height;
    }

    private Video getVideo() {
        return mVideo != null ? mVideo.get() : null;
    }
}
