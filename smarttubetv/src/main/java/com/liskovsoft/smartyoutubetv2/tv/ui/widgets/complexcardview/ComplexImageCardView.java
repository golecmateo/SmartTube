package com.liskovsoft.smartyoutubetv2.tv.ui.widgets.complexcardview;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.View;
import android.widget.ImageView.ScaleType;
import android.widget.TextView;
import androidx.leanback.widget.ImageCardView;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.util.ViewUtil;

public class ComplexImageCardView extends ImageCardView {
    private static final Handler sHandler = new Handler(Looper.getMainLooper());
    private ComplexImageView mComplexImageView;
    private View mInfoField;
    private TextView mTitleView;
    private TextView mContentView;
    private Runnable mEnableTitleMarquee;
    private Runnable mEnableContentMarquee;
    private boolean mIsCardTextAutoScrollEnabled;
    private boolean mIsBadgeEnabled;
    private int mLastImageWidth = -1;
    private int mLastImageHeight = -1;

    public ComplexImageCardView(Context context) {
        super(context);

        init();
    }

    public ComplexImageCardView(Context context, AttributeSet attrs) {
        super(context, attrs);

        init();
    }

    public ComplexImageCardView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);

        init();
    }

    private void init() {
        mComplexImageView = findViewById(R.id.main_image_wrapper);
        mInfoField = findViewById(R.id.info_field);
        mTitleView = findViewById(R.id.title_text);
        mContentView = findViewById(R.id.content_text);
        if (mTitleView != null) {
            mTitleView.setLineSpacing(0f, 1.12f);
            mEnableTitleMarquee = () -> ViewUtil.enableMarquee(mTitleView);
        }
        if (mContentView != null) {
            // 10-foot typographic hierarchy (#5763): keep metadata visibly subordinate to title.
            mContentView.setAlpha(0.78f);
            mEnableContentMarquee = () -> ViewUtil.enableMarquee(mContentView);
        }
    }

    public void setInfoColors(int backgroundColor, int textColor) {
        if (mInfoField != null) {
            mInfoField.setBackgroundColor(backgroundColor);
        }
        if (mComplexImageView != null) {
            mComplexImageView.setCornerMaskColor(backgroundColor);
        }
        if (mTitleView != null) {
            mTitleView.setTextColor(textColor);
        }
        if (mContentView != null) {
            mContentView.setTextColor(textColor);
        }
    }

    private void enableTitleAnimation(boolean enable) {
        enableTextAnimation(mTitleView, mEnableTitleMarquee, enable);
    }

    private void enableContentAnimation(boolean enable) {
        enableTextAnimation(mContentView, mEnableContentMarquee, enable);
    }

    private static void enableTextAnimation(TextView view, Runnable enableMarquee, boolean enable) {
        if (view == null || enableMarquee == null) {
            return;
        }

        sHandler.removeCallbacks(enableMarquee);
        if (enable) {
            sHandler.postDelayed(enableMarquee, 1_000);
        } else {
            ViewUtil.disableMarquee(view);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        if (mEnableTitleMarquee != null) {
            sHandler.removeCallbacks(mEnableTitleMarquee);
        }
        if (mEnableContentMarquee != null) {
            sHandler.removeCallbacks(mEnableContentMarquee);
        }
        super.onDetachedFromWindow();
    }

    /**
     * Sets the badge text.
     */
    public void setBadgeText(String text) {
        if (mIsBadgeEnabled) {
            mComplexImageView.setBadgeText(text);
        }
    }

    public void setBadgeColor(int color) {
        mComplexImageView.setBadgeColor(color);
    }

    /**
     * Sets the progress.
     */
    public void setProgress(int percent) {
        mComplexImageView.setProgress(percent);
    }

    @Override
    public void setSelected(boolean selected) {
        super.setSelected(selected);

        if (mComplexImageView != null) {
            mComplexImageView.setCardFocused(selected);
        }

        if (mIsCardTextAutoScrollEnabled) {
            enableTitleAnimation(selected);
            enableContentAnimation(selected);
        }

        enableVideoPreview(selected);
    }

    @Override
    public boolean performClick() {
        mComplexImageView.stopPlayback(true);

        return super.performClick();
    }

    @Override
    public boolean performLongClick() {
        mComplexImageView.stopPlayback(true);

        return super.performLongClick();
    }

    private void enableVideoPreview(boolean selected) {
        if (selected) {
            mComplexImageView.startPlayback();
        } else {
            mComplexImageView.stopPlayback();
        }
    }

    public void setPreview(Video video) {
        mComplexImageView.setPreview(video);
    }

    public void setMute(boolean muted) {
        mComplexImageView.setMute(muted);
    }

    public void setTitleLinesNum(int lines) {
        if (mTitleView == null || lines <= 0) {
            return;
        }

        mTitleView.setMaxLines(lines);
        mTitleView.setLines(lines);
    }

    public void setContentLinesNum(int lines) {
        if (mContentView == null || lines <= 0) {
            return;
        }

        mContentView.setMaxLines(lines);
        mContentView.setLines(lines);
    }

    public void enableBadge(boolean enabled) {
        mIsBadgeEnabled = enabled;
    }

    public void enableTextAutoScroll(boolean enabled) {
        mIsCardTextAutoScrollEnabled = enabled;
    }

    public void setTextScrollSpeed(float speed) {
        ViewUtil.setTextScrollSpeed(mTitleView, speed);
        ViewUtil.setTextScrollSpeed(mContentView, speed);
    }

    public void enableTitle(boolean enabled) {
        ViewUtil.enableView(mTitleView, enabled);
    }

    public void enableContent(boolean enabled) {
        ViewUtil.enableView(mContentView, enabled);
    }

    /**
     * Enables or disables adjustment of view bounds on the main image.
     */
    @Override
    public void setMainImageAdjustViewBounds(boolean adjustViewBounds) {
        super.setMainImageAdjustViewBounds(adjustViewBounds);
        mComplexImageView.setMainImageAdjustViewBounds(adjustViewBounds);
    }

    /**
     * Sets the ScaleType of the main image.
     */
    @Override
    public void setMainImageScaleType(ScaleType scaleType) {
        super.setMainImageScaleType(scaleType);
        mComplexImageView.setMainImageScaleType(scaleType);
    }

    /**
     * Sets the layout dimensions of the ImageView.
     */
    @Override
    public void setMainImageDimensions(int width, int height) {
        if (mLastImageWidth == width && mLastImageHeight == height) {
            return;
        }
        mLastImageWidth = width;
        mLastImageHeight = height;
        super.setMainImageDimensions(width, height);
        mComplexImageView.setMainImageDimensions(width, height);
    }
}
