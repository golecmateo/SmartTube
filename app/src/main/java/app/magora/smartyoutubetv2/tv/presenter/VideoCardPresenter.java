package app.magora.smartyoutubetv2.tv.presenter;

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
import app.magora.sharedutils.helpers.DeviceHelpers;
import app.magora.sharedutils.helpers.Helpers;
import app.magora.sharedutils.mylogger.Log;
import app.magora.smartyoutubetv2.common.app.models.data.Video;
import app.magora.smartyoutubetv2.common.prefs.CardStyleData;
import app.magora.smartyoutubetv2.common.prefs.MainUIData;
import app.magora.smartyoutubetv2.common.utils.ClickbaitRemover;
import app.magora.smartyoutubetv2.tv.R;
import app.magora.smartyoutubetv2.tv.presenter.base.LongClickPresenter;
import app.magora.smartyoutubetv2.tv.ui.browse.video.GridFragmentHelper;
import app.magora.smartyoutubetv2.tv.ui.widgets.flatcard.FlatVideoCardView;
import app.magora.smartyoutubetv2.tv.util.ViewUtil;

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

        updateDimensions(context);

        // Phase L: 1-View FlatVideoCardView (0 child Views, 0 XML inflation, 6x fewer Browse Views).
        FlatVideoCardView cardView = new FlatVideoCardView(context);
        int bgAttr = Helpers.getThemeAttr(context, android.R.attr.colorBackground);
        int windowBg = bgAttr > 0 ? ContextCompat.getColor(context, bgAttr) : CardStyleData.instance(context).getTokens().canvas;
        cardView.applyStyle(CardStyleData.instance(context), windowBg);
        cardView.setMainImageDimensions(mWidth, mHeight);
        cardView.setTitleLinesNum(isCardMultilineTitleEnabled ? 2 : 1);
        cardView.setContentLinesNum(isCardMultilineSubtitleEnabled ? 2 : 1);
        cardView.enableBadge(isBadgeEnabled());
        cardView.enableTitle(isTitleEnabled());
        cardView.enableContent(isContentEnabled());
        return new ViewHolder(cardView);
    }

    @Override
    public void onBindViewHolder(Presenter.ViewHolder viewHolder, Object item) {
        super.onBindViewHolder(viewHolder, item);

        Video video = (Video) item;

        FlatVideoCardView cardView = (FlatVideoCardView) viewHolder.view;
        Context context = cardView.getContext();

        int bgAttr = Helpers.getThemeAttr(context, android.R.attr.colorBackground);
        int windowBg = bgAttr > 0 ? ContextCompat.getColor(context, bgAttr) : CardStyleData.instance(context).getTokens().canvas;
        cardView.applyStyle(CardStyleData.instance(context), windowBg);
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
        cardView.setMicroBadgeText(detectMicroBadge(video));

        cardView.setMainImageDimensions(mWidth, mHeight);

        if (context instanceof Activity && ((Activity) context).isDestroyed()) {
            // Glide.with(context): IllegalArgumentException: You cannot start a load for a destroyed activity
            return;
        }

        String rawThumbUrl = ClickbaitRemover.updateThumbnail(video, mThumbQuality);
        // Shorts often use vertical oardefault/frame0 assets where /vi_webp/.../mqdefault.webp 404s.
        String thumbUrl = video.isShorts
                ? rawThumbUrl
                : canonicalizeCardThumbUrl(rawThumbUrl, mWidth, VERSION.SDK_INT);

        int fovealTier = app.magora.smartyoutubetv2.common.misc.FovealPriorityTracker.priorityTierFor(
                video.getGroup() != null ? video.getGroup().getPosition() : 0,
                video.getGroup() != null && video.getGroup().getVideos() != null ? video.getGroup().getVideos().indexOf(video) : 0);
        com.bumptech.glide.Priority glidePriority =
                fovealTier >= app.magora.smartyoutubetv2.common.misc.FovealPriorityTracker.TIER_IMMEDIATE
                        ? com.bumptech.glide.Priority.IMMEDIATE
                        : fovealTier == app.magora.smartyoutubetv2.common.misc.FovealPriorityTracker.TIER_HIGH
                        ? com.bumptech.glide.Priority.HIGH
                        : fovealTier == app.magora.smartyoutubetv2.common.misc.FovealPriorityTracker.TIER_NORMAL
                        ? com.bumptech.glide.Priority.NORMAL
                        : com.bumptech.glide.Priority.LOW;

        Glide.with(context)
                .load(thumbUrl)
                .priority(glidePriority)
                .apply(ViewUtil.glideOptions())
                .override(mWidth, mHeight)
                // Cache raw compressed WebP/JPEG bytes (DiskCacheStrategy.DATA) — zero Bitmap.compress() CPU on eMMC.
                .diskCacheStrategy(VERSION.SDK_INT > 21 ? DiskCacheStrategy.DATA : DiskCacheStrategy.NONE)
                .listener(mErrorListener)
                .error(
                    Glide.with(context)
                        .load(video.cardImageUrl)
                        .apply(ViewUtil.glideOptions())
                        .override(mWidth, mHeight)
                        .diskCacheStrategy(VERSION.SDK_INT > 21 ? DiskCacheStrategy.DATA : DiskCacheStrategy.NONE)
                        .listener(mErrorListener)
                        .error(R.drawable.card_placeholder)
                )
                .into(cardView.getGlideTarget());
    }

    @Override
    public void onUnbindViewHolder(Presenter.ViewHolder viewHolder) {
        super.onUnbindViewHolder(viewHolder);

        FlatVideoCardView cardView = (FlatVideoCardView) viewHolder.view;
        Glide.with(cardView.getContext().getApplicationContext()).clear(cardView.getGlideTarget());
        cardView.clearForRecycle();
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
    /** Zero-allocation micro-badge detector for 4K / 8K / HDR cards (shown top-left on FlatVideoCardView). */
    @Nullable
    public static String detectMicroBadge(@Nullable Video video) {
        if (video == null || video.isLive || video.isShorts) {
            return null;
        }
        String t = video.getTitle();
        if (t == null || t.isEmpty()) {
            return null;
        }
        boolean hasHdr = t.contains("HDR");
        boolean has8k = t.contains("8K") || t.contains("8k");
        boolean has4k = t.contains("4K") || t.contains("4k") || t.contains("2160p");
        if (has8k) return hasHdr ? "8K HDR" : "8K";
        if (has4k) return hasHdr ? "4K HDR" : "4K";
        if (hasHdr) return "HDR";
        return null;
    }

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
