package app.magora.smartyoutubetv2.common.prefs;

import android.annotation.SuppressLint;
import android.content.Context;

import app.magora.sharedutils.helpers.Helpers;
import app.magora.smartyoutubetv2.common.prefs.common.DataChangeBase;

/**
 * Zero-cost Card Skin & ThemeTokens configuration (all 3 skins render inside the same 1-View
 * FlatVideoCardView with 0 extra Views and 0 extra XML layouts).
 */
public final class CardStyleData extends DataChangeBase {
    private static final String PREF_KEY = "card_style_data_v1";

    /** Cardless modern living-room look: zero box overdraw, Gestalt proximity, quiet canvas / loud focus. */
    public static final int SKIN_MODERN_CARDLESS = 0;
    /** Classic boxed tile surface using calibrated ThemeTokens. */
    public static final int SKIN_CLASSIC_BOXED = 1;
    /** Compact high-density single-line power grid. */
    public static final int SKIN_COMPACT_DENSE = 2;

    /** Option A (default): crisp off-white focus ring + dark inner gap around thumbnail (watched bar stays visible). */
    public static final int FOCUS_STYLE_WHITE_RING = 0;
    /** Option B: elevated surface + crisp white border wrapping the entire card (thumbnail + title + metadata). */
    public static final int FOCUS_STYLE_WHOLE_CARD = 1;

    private static volatile int sLiveFocusStyle = FOCUS_STYLE_WHITE_RING;

    public static int getLiveFocusStyle() {
        return sLiveFocusStyle;
    }

    @SuppressLint("StaticFieldLeak")
    private static CardStyleData sInstance;
    private final AppPrefs mPrefs;
    private final app.magora.sharedutils.prefs.BinaryPrefsStore mBinaryStore;

    private int mSkin = SKIN_MODERN_CARDLESS;
    private int mAccentIndex = 0; // Cobalt Blue default
    private boolean mOledBlackCanvas = false;
    private boolean mFixedHorizonFocus = true;
    private boolean mFocusDwellPrewarm = true;
    private int mFocusStyle = FOCUS_STYLE_WHITE_RING;
    private boolean mCompactNavigation = true;
    private int mLastDiscoverTabId = app.magora.mediaserviceinterfaces.data.MediaGroup.TYPE_SHORTS;
    private int mLastLibraryTabId = app.magora.mediaserviceinterfaces.data.MediaGroup.TYPE_SUBSCRIPTIONS;
    private boolean mCompactPlayerHud = true;

    private CardStyleData(Context context) {
        mPrefs = context != null ? AppPrefs.instance(context) : null;
        mBinaryStore = context != null
                ? new app.magora.sharedutils.prefs.BinaryPrefsStore(
                        new java.io.File(context.getFilesDir(), "card_style_v1.bin"))
                : null;
        restoreData();
    }

    // Package-private for unit tests
    CardStyleData() {
        mPrefs = null;
        mBinaryStore = null;
    }

    public static synchronized CardStyleData instance(Context context) {
        if (sInstance == null) {
            sInstance = new CardStyleData(context.getApplicationContext());
        }
        return sInstance;
    }

    public int getSkin() {
        return mSkin;
    }

    public void setSkin(int skin) {
        if (skin < SKIN_MODERN_CARDLESS || skin > SKIN_COMPACT_DENSE) {
            skin = SKIN_MODERN_CARDLESS;
        }
        mSkin = skin;
        persistData();
    }

    public int getAccentIndex() {
        return mAccentIndex;
    }

    public void setAccentIndex(int idx) {
        if (idx < 0 || idx >= ThemeTokens.ACCENT_COLORS.length) {
            idx = 0;
        }
        mAccentIndex = idx;
        persistData();
    }

    public boolean isOledBlackCanvas() {
        return mOledBlackCanvas;
    }

    public void setOledBlackCanvas(boolean oledBlack) {
        mOledBlackCanvas = oledBlack;
        persistData();
    }

    public boolean isFixedHorizonFocusEnabled() {
        return mFixedHorizonFocus;
    }

    public void setFixedHorizonFocusEnabled(boolean enabled) {
        mFixedHorizonFocus = enabled;
        persistData();
    }

    public boolean isFocusDwellPrewarmEnabled() {
        return mFocusDwellPrewarm;
    }

    public void setFocusDwellPrewarmEnabled(boolean enabled) {
        mFocusDwellPrewarm = enabled;
        persistData();
    }

    public int getFocusStyle() {
        return mFocusStyle;
    }

    public void setFocusStyle(int focusStyle) {
        if (focusStyle != FOCUS_STYLE_WHITE_RING && focusStyle != FOCUS_STYLE_WHOLE_CARD) {
            focusStyle = FOCUS_STYLE_WHITE_RING;
        }
        mFocusStyle = focusStyle;
        sLiveFocusStyle = focusStyle;
        persistData();
    }

    public boolean isCompactNavigationEnabled() {
        return mCompactNavigation;
    }

    public void setCompactNavigationEnabled(boolean enabled) {
        mCompactNavigation = enabled;
        persistData();
    }

    public int getLastDiscoverTabId() {
        return mLastDiscoverTabId;
    }

    public void setLastDiscoverTabId(int sectionId) {
        mLastDiscoverTabId = sectionId;
        persistData();
    }

    public int getLastLibraryTabId() {
        return mLastLibraryTabId;
    }

    public void setLastLibraryTabId(int sectionId) {
        mLastLibraryTabId = sectionId;
        persistData();
    }

    public boolean isCompactPlayerHudEnabled() {
        return mCompactPlayerHud;
    }

    public void setCompactPlayerHudEnabled(boolean enabled) {
        mCompactPlayerHud = enabled;
        persistData();
    }

    public ThemeTokens getTokens() {
        return ThemeTokens.of(mAccentIndex, mOledBlackCanvas);
    }

    private void restoreData() {
        if (mBinaryStore != null && !mBinaryStore.isEmpty()) {
            mSkin = mBinaryStore.getInt("skin", SKIN_MODERN_CARDLESS);
            mAccentIndex = mBinaryStore.getInt("accent", 0);
            mOledBlackCanvas = mBinaryStore.getBoolean("oled", false);
            mFixedHorizonFocus = mBinaryStore.getBoolean("horizon", true);
            mFocusDwellPrewarm = mBinaryStore.getBoolean("dwell", true);
            mFocusStyle = mBinaryStore.getInt("focusStyle", FOCUS_STYLE_WHITE_RING);
            mCompactNavigation = mBinaryStore.getBoolean("compactNav", true);
            mLastDiscoverTabId = mBinaryStore.getInt("lastDiscover", app.magora.mediaserviceinterfaces.data.MediaGroup.TYPE_SHORTS);
            mLastLibraryTabId = mBinaryStore.getInt("lastLibrary", app.magora.mediaserviceinterfaces.data.MediaGroup.TYPE_SUBSCRIPTIONS);
            mCompactPlayerHud = mBinaryStore.getBoolean("compactHud", true);
            sLiveFocusStyle = mFocusStyle;
            return;
        }
        if (mPrefs == null) {
            return;
        }
        String raw = mPrefs.getData(PREF_KEY);
        String[] split = Helpers.splitData(raw);
        mSkin = Helpers.parseInt(split, 0, SKIN_MODERN_CARDLESS);
        mAccentIndex = Helpers.parseInt(split, 1, 0);
        mOledBlackCanvas = Helpers.parseBoolean(split, 2, false);
        mFixedHorizonFocus = Helpers.parseBoolean(split, 3, true);
        mFocusDwellPrewarm = Helpers.parseBoolean(split, 4, true);
        mFocusStyle = Helpers.parseInt(split, 5, FOCUS_STYLE_WHITE_RING);
        mCompactNavigation = Helpers.parseBoolean(split, 6, true);
        mLastDiscoverTabId = Helpers.parseInt(split, 7, app.magora.mediaserviceinterfaces.data.MediaGroup.TYPE_SHORTS);
        mLastLibraryTabId = Helpers.parseInt(split, 8, app.magora.mediaserviceinterfaces.data.MediaGroup.TYPE_SUBSCRIPTIONS);
        mCompactPlayerHud = Helpers.parseBoolean(split, 9, true);
        sLiveFocusStyle = mFocusStyle;
    }

    private void persistData() {
        if (mBinaryStore != null) {
            mBinaryStore.putInt("skin", mSkin);
            mBinaryStore.putInt("accent", mAccentIndex);
            mBinaryStore.putBoolean("oled", mOledBlackCanvas);
            mBinaryStore.putBoolean("horizon", mFixedHorizonFocus);
            mBinaryStore.putBoolean("dwell", mFocusDwellPrewarm);
            mBinaryStore.putInt("focusStyle", mFocusStyle);
            mBinaryStore.putBoolean("compactNav", mCompactNavigation);
            mBinaryStore.putInt("lastDiscover", mLastDiscoverTabId);
            mBinaryStore.putInt("lastLibrary", mLastLibraryTabId);
            mBinaryStore.putBoolean("compactHud", mCompactPlayerHud);
            mBinaryStore.commitAsync();
        }
        if (mPrefs != null) {
            mPrefs.setData(PREF_KEY, Helpers.mergeData(
                    mSkin,
                    mAccentIndex,
                    mOledBlackCanvas,
                    mFixedHorizonFocus,
                    mFocusDwellPrewarm,
                    mFocusStyle,
                    mCompactNavigation,
                    mLastDiscoverTabId,
                    mLastLibraryTabId,
                    mCompactPlayerHud
            ));
        }
        onDataChange();
    }
}
