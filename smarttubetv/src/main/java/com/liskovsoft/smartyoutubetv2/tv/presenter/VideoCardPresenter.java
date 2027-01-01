package com.liskovsoft.smartyoutubetv2.tv.presenter;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.os.Build.VERSION;
import android.util.Pair;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.leanback.widget.Presenter;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.Target;
import com.liskovsoft.sharedutils.helpers.DeviceHelpers;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.prefs.MainUIData;
import com.liskovsoft.smartyoutubetv2.common.utils.ClickbaitRemover;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.presenter.base.LongClickPresenter;
import com.liskovsoft.smartyoutubetv2.tv.ui.browse.video.GridFragmentHelper;
import com.liskovsoft.smartyoutubetv2.tv.ui.widgets.complexcardview.ComplexImageCardView;
import com.liskovsoft.smartyoutubetv2.tv.util.ViewUtil;

/*
 * A CardPresenter is used to generate Views and bind Objects to them on demand.
 * It contains an Image CardView
 */
public class VideoCardPresenter extends LongClickPresenter {
    private static final String TAG = VideoCardPresenter.class.getSimpleName();
    private int mDefaultBackgroundColor = -1;
    private int mDefaultTextColor = -1;
    private int mSelectedBackgroundColor = -1;
    private int mSelectedTextColor = -1;
    private int mBadgeRedColor = -1;
    private int mBadgeBlackColor = -1;
    private String mBadgeNewContentText;
    private String mBadgeLiveText;
    private String mBadgeShortsText;
    private int mCardPreviewType;
    private int mThumbQuality;
    private int mWidth;
    private int mHeight;

    @Override
    public ViewHolder onCreateViewHolder(ViewGroup parent) {
        Context context = parent.getContext();

        mDefaultBackgroundColor =
            ContextCompat.getColor(context, Helpers.getThemeAttr(context, R.attr.cardDefaultBackground));
        mDefaultTextColor =
                ContextCompat.getColor(context, R.color.card_default_text);
        mSelectedBackgroundColor =
                ContextCompat.getColor(context, Helpers.getThemeAttr(context, R.attr.cardSelectedBackground));
        mSelectedTextColor =
                ContextCompat.getColor(context, R.color.card_selected_text_grey);
        mBadgeRedColor = ContextCompat.getColor(context, R.color.dark_red);
        mBadgeBlackColor = ContextCompat.getColor(context, R.color.black);
        mBadgeNewContentText = context.getString(R.string.badge_new_content);
        mBadgeLiveText = context.getString(R.string.badge_live);
        mBadgeShortsText = context.getString(R.string.header_shorts).toUpperCase();

        mCardPreviewType = getCardPreviewType(context);
        mThumbQuality = getThumbQuality(context);

        boolean isCardMultilineTitleEnabled = isCardMultilineTitleEnabled(context);
        boolean isCardMultilineSubtitleEnabled = isCardMultilineSubtitleEnabled(context);
        boolean isCardTextAutoScrollEnabled = isCardTextAutoScrollEnabled(context);
        float cardTextScrollSpeed = getCardTextScrollSpeed(context);

        updateDimensions(context);

        ComplexImageCardView cardView = new ComplexImageCardView(context) {
            @Override
            public void setSelected(boolean selected) {
                updateCardBackgroundColor(this, selected);
                super.setSelected(selected);
            }
        };

        cardView.setTitleLinesNum(isCardMultilineTitleEnabled ? 2 : 1);
        cardView.setContentLinesNum(isCardMultilineSubtitleEnabled ? 2 : 1);
        cardView.enableTextAutoScroll(isCardTextAutoScrollEnabled);
        cardView.setTextScrollSpeed(cardTextScrollSpeed);
        cardView.setFocusable(true);
        cardView.setFocusableInTouchMode(true);
        cardView.enableBadge(isBadgeEnabled());
        cardView.enableTitle(isTitleEnabled());
        cardView.enableContent(isContentEnabled());
        cardView.setBackgroundColor(mDefaultBackgroundColor); // background is temporarily visible during animations
        //if (VERSION.SDK_INT >= 23 && MainUIData.instance(context).isUiTweakEnabled(MainUIData.UI_TWEAK_ROUNDED_CORNERS)) {
        //    cardView.setForeground(ContextCompat.getDrawable(context, R.drawable.lb_card_outline));
        //}
        updateCardBackgroundColor(cardView, false);
        return new ViewHolder(cardView);
    }

    private void updateCardBackgroundColor(ComplexImageCardView view, boolean selected) {
        int backgroundColor = selected ? mSelectedBackgroundColor : mDefaultBackgroundColor;
        int textColor = selected ? mSelectedTextColor : mDefaultTextColor;

        // Both background colors should be set because the view's
        // background is temporarily visible during animations.
        // NOTE: has visual bug with rounded corners
        //view.setBackgroundColor(backgroundColor);
        view.setInfoColors(backgroundColor, textColor);
    }

    @Override
    public void onBindViewHolder(Presenter.ViewHolder viewHolder, Object item) {
        super.onBindViewHolder(viewHolder, item);

        Video video = (Video) item;

        ComplexImageCardView cardView = (ComplexImageCardView) viewHolder.view;
        Context context = cardView.getContext();

        cardView.setTitleText(video.getTitle());
        cardView.setContentText(video.getSecondTitle());
        // Count progress that very close to zero. E.g. when user closed video immediately.
        cardView.setProgress(video.percentWatched > 0 && video.percentWatched < 1 ? 1 : Math.round(video.percentWatched));
        cardView.setBadgeText(
                video.hasNewContent ? mBadgeNewContentText :
                video.isLive ? mBadgeLiveText :
                video.isShorts ? mBadgeShortsText :
                video.badge
        );
        cardView.setBadgeColor(video.hasNewContent || video.isLive || video.isUpcoming ?
                mBadgeRedColor : mBadgeBlackColor);

        if (mCardPreviewType != MainUIData.CARD_PREVIEW_DISABLED) {
            cardView.setPreview(video);
            cardView.setMute(mCardPreviewType == MainUIData.CARD_PREVIEW_MUTED);
        }

        cardView.setMainImageDimensions(mWidth, mHeight);

        if (context instanceof Activity && ((Activity) context).isDestroyed()) {
            // Glide.with(context): IllegalArgumentException: You cannot start a load for a destroyed activity
            return;
        }

        String thumbUrl = canonicalizeCardThumbUrl(
                ClickbaitRemover.updateThumbnail(video, mThumbQuality), mWidth, VERSION.SDK_INT);

        Glide.with(context)
                //.asBitmap() // disable animation (webp, gif)
                .load(thumbUrl)
                //.placeholder(mDefaultCardImage)
                .apply(ViewUtil.glideOptions())
                // improve image compression on low end devices
                .override(mWidth, mHeight)
                // Cache raw compressed WebP/JPEG bytes (DiskCacheStrategy.DATA) — zero Bitmap.compress() CPU on eMMC.
                .diskCacheStrategy(VERSION.SDK_INT > 21 ? DiskCacheStrategy.DATA : DiskCacheStrategy.NONE)
                .listener(mErrorListener)
                .error(
                    // Updated thumbnail url not found
                    Glide.with(context)
                        .load(video.cardImageUrl) // always working
                        //.placeholder(mDefaultCardImage)
                        .apply(ViewUtil.glideOptions())
                        .override(mWidth, mHeight)
                        .diskCacheStrategy(VERSION.SDK_INT > 21 ? DiskCacheStrategy.DATA : DiskCacheStrategy.NONE)
                        .listener(mErrorListener)
                        .error(R.drawable.card_placeholder) // R.color.lb_grey
                )
                .into(cardView.getMainImageView());
    }

    @Override
    public void onUnbindViewHolder(Presenter.ViewHolder viewHolder) {
        super.onUnbindViewHolder(viewHolder);

        ComplexImageCardView cardView = (ComplexImageCardView) viewHolder.view;

        // Remove references to images so that the garbage collector can free up memory.
        cardView.setBadgeImage(null);
        cardView.setMainImage(null);

        // Cleanup Glide resources. https://chatgpt.com/share/682120c5-e428-8010-b848-371b2dec0cd5
        Glide.with(cardView.getContext().getApplicationContext()).clear(cardView.getMainImageView());
    }

    private void updateDimensions(Context context) {
        Pair<Integer, Integer> dimens = getCardDimensPx(context);

        mWidth = dimens.first;
        mHeight = dimens.second;
    }
    
    protected Pair<Integer, Integer> getCardDimensPx(Context context) {
        return GridFragmentHelper.getCardDimensPx(context, R.dimen.card_width, R.dimen.card_height, MainUIData.instance(context).getVideoGridScale());
    }

    protected boolean isCardTextAutoScrollEnabled(Context context) {
        return MainUIData.instance(context).isCardTextAutoScrollEnabled();
    }

    protected int getCardPreviewType(Context context) {
        if (isLowRamDevice(context)) {
            // Animated WebP/video card previews spike idle CPU (~65%) and Native Heap (+15 MB) on low-RAM TVs.
            return MainUIData.CARD_PREVIEW_DISABLED;
        }
        return MainUIData.instance(context).getCardPreviewType();
    }

    private static boolean isLowRamDevice(Context context) {
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        if (am != null && VERSION.SDK_INT >= 19 && am.isLowRamDevice()) {
            return true;
        }
        long deviceRam = DeviceHelpers.getDeviceRam(context);
        return deviceRam > 0 && deviceRam <= 1_536L * 1024 * 1024;
    }

    /**
     * Zero-regex single-pass canonicalizer: rewrites oversized YouTube thumbnails (hq720/maxresdefault/
     * hqdefault/sddefault) to pixel-matched 320x180 mqdefault.webp (API 21+) or mqdefault.jpg (API < 21)
     * when rendered inside a card <= 360px wide, cutting JPEG/WebP decode RAM & bandwidth ~3-5x while
     * preserving ClickbaitRemover frame variants (hq1/hq2/hq3) and non-video URLs untouched.
     */
    @Nullable
    public static String canonicalizeCardThumbUrl(@Nullable String url, int cardWidthPx, int sdkInt) {
        if (url == null || cardWidthPx <= 0 || cardWidthPx > 360) {
            return url;
        }
        int prefixEnd;
        int idx = url.indexOf("://i.ytimg.com/vi/");
        if (idx >= 0) {
            prefixEnd = idx + "://i.ytimg.com/vi/".length();
        } else {
            idx = url.indexOf("://i.ytimg.com/vi_webp/");
            if (idx < 0) {
                return url;
            }
            prefixEnd = idx + "://i.ytimg.com/vi_webp/".length();
        }
        int slashAfterId = url.indexOf('/', prefixEnd);
        if (slashAfterId - prefixEnd != 11) {
            return url;
        }
        for (int i = prefixEnd; i < slashAfterId; i++) {
            char c = url.charAt(i);
            if (!((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                    || (c >= '0' && c <= '9') || c == '-' || c == '_')) {
                return url;
            }
        }
        int nameStart = slashAfterId + 1;
        int queryIdx = url.indexOf('?', nameStart);
        int nameEnd = queryIdx >= 0 ? queryIdx : url.length();
        if (url.indexOf('/', nameStart) >= 0 && (queryIdx < 0 || url.indexOf('/', nameStart) < queryIdx)) {
            return url;
        }
        String fileName = url.substring(nameStart, nameEnd);
        if (!"hq720.jpg".equals(fileName) && !"hq720.webp".equals(fileName)
                && !"maxresdefault.jpg".equals(fileName) && !"maxresdefault.webp".equals(fileName)
                && !"hqdefault.jpg".equals(fileName) && !"hqdefault.webp".equals(fileName)
                && !"sddefault.jpg".equals(fileName) && !"sddefault.webp".equals(fileName)) {
            return url;
        }
        String videoId = url.substring(prefixEnd, slashAfterId);
        return sdkInt >= 21
                ? "https://i.ytimg.com/vi_webp/" + videoId + "/mqdefault.webp"
                : "https://i.ytimg.com/vi/" + videoId + "/mqdefault.jpg";
    }

    protected boolean isCardMultilineTitleEnabled(Context context) {
        return MainUIData.instance(context).isCardMultilineTitleEnabled();
    }

    protected boolean isCardMultilineSubtitleEnabled(Context context) {
        return MainUIData.instance(context).isCardMultilineSubtitleEnabled();
    }

    protected float getCardTextScrollSpeed(Context context) {
        return MainUIData.instance(context).getCardTextScrollSpeed();
    }

    protected int getThumbQuality(Context context) {
        return MainUIData.instance(context).getThumbQuality();
    }

    protected boolean isContentEnabled() {
        return true;
    }

    protected boolean isTitleEnabled() {
        return true;
    }

    protected boolean isBadgeEnabled() {
        return true;
    }

    private final RequestListener<Drawable> mErrorListener = new RequestListener<Drawable>() {
        @Override
        public boolean onLoadFailed(@Nullable GlideException e, Object model, Target<Drawable> target, boolean isFirstResource) {
            Log.e(TAG, "Glide load failed: " + e);
            return false;
        }

        @Override
        public boolean onResourceReady(Drawable resource, Object model, Target<Drawable> target, DataSource dataSource, boolean isFirstResource) {
            return false;
        }
    };

    private final RequestListener<Bitmap> mErrorListener2 = new RequestListener<Bitmap>() {
        @Override
        public boolean onLoadFailed(@Nullable GlideException e, Object model, Target<Bitmap> target, boolean isFirstResource) {
            Log.e(TAG, "Glide load failed: " + e);
            return false;
        }

        @Override
        public boolean onResourceReady(Bitmap resource, Object model, Target<Bitmap> target, DataSource dataSource, boolean isFirstResource) {
            return false;
        }
    };
}
