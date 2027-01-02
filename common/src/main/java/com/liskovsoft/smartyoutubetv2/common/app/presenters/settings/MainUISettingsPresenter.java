package com.liskovsoft.smartyoutubetv2.common.app.presenters.settings;

import android.content.Context;
import android.os.Build;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.smartyoutubetv2.common.R;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.OptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.UiOptionItem;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.AppDialogPresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.BrowsePresenter;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.base.BasePresenter;
import com.liskovsoft.smartyoutubetv2.common.prefs.CardStyleData;
import com.liskovsoft.smartyoutubetv2.common.prefs.DeArrowData;
import com.liskovsoft.smartyoutubetv2.common.prefs.FeedHygieneData;
import com.liskovsoft.smartyoutubetv2.common.prefs.GeneralData;
import com.liskovsoft.smartyoutubetv2.common.prefs.HomeRowComposerData;
import com.liskovsoft.smartyoutubetv2.common.prefs.MainUIData;
import com.liskovsoft.smartyoutubetv2.common.prefs.MainUIData.ColorScheme;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerTweaksData;
import com.liskovsoft.smartyoutubetv2.common.prefs.ThemeTokens;
import com.liskovsoft.smartyoutubetv2.common.utils.ClickbaitRemover;
import com.liskovsoft.smartyoutubetv2.common.utils.SimpleEditDialog;

import java.util.ArrayList;
import java.util.List;

public class MainUISettingsPresenter extends BasePresenter<Void> {
    private final MainUIData mMainUIData;
    private final GeneralData mGeneralData;
    private final PlayerData mPlayerData;
    private final DeArrowData mDeArrowData;
    private boolean mRestartApp;
    private final Runnable mOnFinish = () -> {
        if (mRestartApp) {
            mRestartApp = false;
            MessageHelpers.showLongMessage(getContext(), R.string.msg_restart_app);
        }
    };

    private MainUISettingsPresenter(Context context) {
        super(context);
        mMainUIData = MainUIData.instance(context);
        mGeneralData = GeneralData.instance(context);
        mPlayerData = PlayerData.instance(context);
        mDeArrowData = DeArrowData.instance(context);
    }

    public static MainUISettingsPresenter instance(Context context) {
        return new MainUISettingsPresenter(context);
    }

    public void show() {
        AppDialogPresenter settingsPresenter = AppDialogPresenter.instance(getContext());

        appendTopButtonsCategory(settingsPresenter);
        appendDesignEngineCategory(settingsPresenter);
        appendColorScheme(settingsPresenter);
        if (Build.VERSION.SDK_INT > 19) {
            appendCardTextScrollSpeed(settingsPresenter);
        }
        appendCardPreviews(settingsPresenter);
        appendCardStyle(settingsPresenter);
        if (Build.VERSION.SDK_INT > 19) {
            appendCardSize(settingsPresenter);
        }
        appendThumbSource(settingsPresenter);
        //appendCardTitleLines(settingsPresenter);
        appendChannelSortingCategory(settingsPresenter);
        //appendPlaylistsCategoryStyle(settingsPresenter);
        appendScaleUI(settingsPresenter);
        if (Build.VERSION.SDK_INT > 19) {
            appendVideoGridScale(settingsPresenter);
        }
        //appendTimeFormatCategory(settingsPresenter);
        appendFeedHygieneCategory(settingsPresenter);
        appendMiscCategory(settingsPresenter);

        settingsPresenter.showDialog(getContext().getString(R.string.dialog_main_ui), mOnFinish);
    }

    private void appendDesignEngineCategory(AppDialogPresenter settingsPresenter) {
        CardStyleData styleData = CardStyleData.instance(getContext());
        HomeRowComposerData homeRows = HomeRowComposerData.instance(getContext());

        // 1. Card Skin (Modern Cardless / Classic Boxed / Compact Dense)
        List<OptionItem> skins = new ArrayList<>(3);
        int curSkin = styleData.getSkin();
        skins.add(UiOptionItem.from(getContext().getString(R.string.card_skin_modern),
                o -> { styleData.setSkin(CardStyleData.SKIN_MODERN_CARDLESS); mRestartApp = true; },
                curSkin == CardStyleData.SKIN_MODERN_CARDLESS));
        skins.add(UiOptionItem.from(getContext().getString(R.string.card_skin_classic),
                o -> { styleData.setSkin(CardStyleData.SKIN_CLASSIC_BOXED); mRestartApp = true; },
                curSkin == CardStyleData.SKIN_CLASSIC_BOXED));
        skins.add(UiOptionItem.from(getContext().getString(R.string.card_skin_compact),
                o -> { styleData.setSkin(CardStyleData.SKIN_COMPACT_DENSE); mRestartApp = true; },
                curSkin == CardStyleData.SKIN_COMPACT_DENSE));
        settingsPresenter.appendRadioCategory(getContext().getString(R.string.card_skin_title), skins);

        // 1b. Focus Highlight Style (White Thumbnail Ring default / Whole-Card Highlight)
        List<OptionItem> focusStyles = new ArrayList<>(2);
        int curFocusStyle = styleData.getFocusStyle();
        focusStyles.add(UiOptionItem.from(getContext().getString(R.string.card_focus_white_ring),
                o -> styleData.setFocusStyle(CardStyleData.FOCUS_STYLE_WHITE_RING),
                curFocusStyle == CardStyleData.FOCUS_STYLE_WHITE_RING));
        focusStyles.add(UiOptionItem.from(getContext().getString(R.string.card_focus_whole_card),
                o -> styleData.setFocusStyle(CardStyleData.FOCUS_STYLE_WHOLE_CARD),
                curFocusStyle == CardStyleData.FOCUS_STYLE_WHOLE_CARD));
        settingsPresenter.appendRadioCategory(getContext().getString(R.string.card_focus_style_title), focusStyles);

        // 1c. Grouped Navigation Sidebar (Start / Discover / My Library)
        settingsPresenter.appendSingleSwitch(UiOptionItem.from(
                getContext().getString(R.string.compact_navigation_title),
                o -> {
                    styleData.setCompactNavigationEnabled(o.isSelected());
                    BrowsePresenter.instance(getContext()).updateSections();
                },
                styleData.isCompactNavigationEnabled()));

        // 2. 12-Hue OKLCH Accent Color Palette
        List<OptionItem> accents = new ArrayList<>(ThemeTokens.ACCENT_NAMES.length);
        int curAccent = styleData.getAccentIndex();
        for (int i = 0; i < ThemeTokens.ACCENT_NAMES.length; i++) {
            final int idx = i;
            accents.add(UiOptionItem.from(ThemeTokens.ACCENT_NAMES[i],
                    o -> { styleData.setAccentIndex(idx); mRestartApp = true; },
                    curAccent == idx));
        }
        settingsPresenter.appendRadioCategory(getContext().getString(R.string.accent_color_title), accents);

        // 3. Layout Physics & Custom Home Rows
        List<OptionItem> homeOptions = new ArrayList<>();
        homeOptions.add(UiOptionItem.from(getContext().getString(R.string.oled_black_canvas),
                o -> { styleData.setOledBlackCanvas(o.isSelected()); mRestartApp = true; },
                styleData.isOledBlackCanvas()));
        homeOptions.add(UiOptionItem.from(getContext().getString(R.string.fixed_horizon_focus),
                o -> { styleData.setFixedHorizonFocusEnabled(o.isSelected()); mRestartApp = true; },
                styleData.isFixedHorizonFocusEnabled()));
        homeOptions.add(UiOptionItem.from(getContext().getString(R.string.focus_dwell_prewarm),
                o -> styleData.setFocusDwellPrewarmEnabled(o.isSelected()),
                styleData.isFocusDwellPrewarmEnabled()));
        homeOptions.add(UiOptionItem.from(getContext().getString(R.string.custom_home_row_subs),
                o -> { homeRows.setShowSubscriptionsRow(o.isSelected()); mRestartApp = true; },
                homeRows.isShowSubscriptionsRow()));
        homeOptions.add(UiOptionItem.from(getContext().getString(R.string.custom_home_row_history),
                o -> { homeRows.setShowHistoryRow(o.isSelected()); mRestartApp = true; },
                homeRows.isShowHistoryRow()));
        homeOptions.add(UiOptionItem.from(getContext().getString(R.string.custom_home_row_wl),
                o -> { homeRows.setShowWatchLaterRow(o.isSelected()); mRestartApp = true; },
                homeRows.isShowWatchLaterRow()));
        settingsPresenter.appendCheckedCategory(getContext().getString(R.string.custom_home_rows), homeOptions);

        settingsPresenter.appendSingleButton(UiOptionItem.from(
                getContext().getString(R.string.custom_home_reorder),
                o -> showReorderCustomHomeRowsDialog(homeRows)));

        settingsPresenter.appendSingleButton(UiOptionItem.from(
                getContext().getString(R.string.quick_toggles_title),
                o -> QuickTogglesPresenter.instance(getContext()).show()));
    }

    private void showReorderCustomHomeRowsDialog(HomeRowComposerData homeRows) {
        List<HomeRowComposerData.HomeRowSpec> active = homeRows.getActiveOrderedRows();
        if (active.isEmpty()) {
            MessageHelpers.showMessage(getContext(), R.string.nothing_found);
            return;
        }
        AppDialogPresenter dialog = AppDialogPresenter.instance(getContext());
        List<OptionItem> items = new ArrayList<>(active.size());
        for (int i = 0; i < active.size(); i++) {
            final HomeRowComposerData.HomeRowSpec spec = active.get(i);
            final String label = (i + 1) + ". " + resolveHomeRowLabel(spec);
            items.add(UiOptionItem.from(label, opt -> {
                AppDialogPresenter actions = AppDialogPresenter.instance(getContext());
                List<OptionItem> actList = new ArrayList<>(3);
                actList.add(UiOptionItem.from(getContext().getString(R.string.queue_move_up), a -> {
                    homeRows.moveRowUp(spec.id);
                    mRestartApp = true;
                    actions.closeDialog();
                    dialog.closeDialog();
                    showReorderCustomHomeRowsDialog(homeRows);
                }));
                actList.add(UiOptionItem.from(getContext().getString(R.string.queue_move_down), a -> {
                    homeRows.moveRowDown(spec.id);
                    mRestartApp = true;
                    actions.closeDialog();
                    dialog.closeDialog();
                    showReorderCustomHomeRowsDialog(homeRows);
                }));
                if (spec.isChannelRow()) {
                    actList.add(UiOptionItem.from(getContext().getString(R.string.queue_remove), a -> {
                        homeRows.unpinChannelRow(spec.channelId);
                        mRestartApp = true;
                        actions.closeDialog();
                        dialog.closeDialog();
                        showReorderCustomHomeRowsDialog(homeRows);
                    }));
                }
                actions.appendStringsCategory(label, actList);
                actions.showDialog(label);
            }));
        }
        dialog.appendStringsCategory(getContext().getString(R.string.custom_home_reorder), items);
        dialog.showDialog(getContext().getString(R.string.custom_home_reorder));
    }

    private String resolveHomeRowLabel(HomeRowComposerData.HomeRowSpec spec) {
        if (HomeRowComposerData.ROW_HISTORY.equals(spec.id)) {
            return getContext().getString(R.string.header_history);
        }
        if (HomeRowComposerData.ROW_SUBSCRIPTIONS.equals(spec.id)) {
            return getContext().getString(R.string.header_subscriptions);
        }
        if (HomeRowComposerData.ROW_WATCH_LATER.equals(spec.id)) {
            return getContext().getString(R.string.header_playlists);
        }
        return spec.title != null ? spec.title : spec.channelId;
    }

    private void appendTopButtonsCategory(AppDialogPresenter settingsPresenter) {
        List<OptionItem> options = new ArrayList<>();

        for (int[] pair : new int[][] {
                {R.string.settings_search, MainUIData.TOP_BUTTON_SEARCH},
                {R.string.settings_language_country, MainUIData.TOP_BUTTON_CHANGE_LANGUAGE},
                {R.string.settings_accounts, MainUIData.TOP_BUTTON_BROWSE_ACCOUNTS}}) {
            options.add(UiOptionItem.from(getContext().getString(pair[0]), optionItem -> {
                if (optionItem.isSelected()) {
                    mMainUIData.setTopButtonEnabled(pair[1]);
                } else {
                    mMainUIData.setTopButtonDisabled(pair[1]);
                }
            }, mMainUIData.isTopButtonEnabled(pair[1])));
        }

        settingsPresenter.appendCheckedCategory(getContext().getString(R.string.various_buttons), options);
    }

    private void appendColorScheme(AppDialogPresenter settingsPresenter) {
        List<ColorScheme> colorSchemes = mMainUIData.getColorSchemes();

        settingsPresenter.appendRadioCategory(getContext().getString(R.string.color_scheme), fromColorSchemes(colorSchemes));
    }

    private List<OptionItem> fromColorSchemes(List<ColorScheme> colorSchemes) {
        List<OptionItem> styleOptions = new ArrayList<>();

        for (ColorScheme colorScheme : colorSchemes) {
            styleOptions.add(UiOptionItem.from(
                    getContext().getString(colorScheme.nameResId),
                    option -> {
                        mMainUIData.setColorScheme(colorScheme);
                        mRestartApp = true;
                    },
                    colorScheme.equals(mMainUIData.getColorScheme())));
        }

        return styleOptions;
    }

    private void appendCardPreviews(AppDialogPresenter settingsPresenter) {
        List<OptionItem> options = new ArrayList<>();

        for (int[] pair : new int[][] {
                {R.string.option_disabled, MainUIData.CARD_PREVIEW_DISABLED},
                {R.string.card_preview_full, MainUIData.CARD_PREVIEW_FULL},
                {R.string.card_preview_muted, MainUIData.CARD_PREVIEW_MUTED}}) {
            options.add(UiOptionItem.from(getContext().getString(pair[0]), optionItem -> {
                mMainUIData.setCardPreviewType(pair[1]);
            }, mMainUIData.getCardPreviewType() == pair[1]));
        }

        settingsPresenter.appendRadioCategory(getContext().getString(R.string.card_preview), options);
    }

    private void appendCardStyle(AppDialogPresenter settingsPresenter) {
        List<OptionItem> options = new ArrayList<>();

        OptionItem multilineTitle = UiOptionItem.from(getContext().getString(R.string.card_multiline_title),
                option -> mMainUIData.setCardMultilineTitleEnabled(option.isSelected()), mMainUIData.isCardMultilineTitleEnabled());

        OptionItem multilineSubtitle = UiOptionItem.from(getContext().getString(R.string.card_multiline_subtitle),
                option -> mMainUIData.setCardMultilineSubtitleEnabled(option.isSelected()), mMainUIData.isCardMultilineSubtitleEnabled());

        OptionItem autoScrolledTitle = UiOptionItem.from(getContext().getString(R.string.card_auto_scrolled_title),
                option -> mMainUIData.setCardTextAutoScrollEnabled(option.isSelected()), mMainUIData.isCardTextAutoScrollEnabled());

        OptionItem unlocalizedTitle = UiOptionItem.from(getContext().getString(R.string.card_unlocalized_titles),
                option -> mMainUIData.setUnlocalizedTitlesEnabled(option.isSelected()), mMainUIData.isUnlocalizedTitlesEnabled());

        OptionItem roundedCardCorners = UiOptionItem.from(getContext().getString(R.string.rounded_card_corners),
                option -> {
                    if (option.isSelected()) {
                        mMainUIData.setUiTweakEnabled(MainUIData.UI_TWEAK_ROUNDED_CORNERS);
                    } else {
                        mMainUIData.setUiTweakDisabled(MainUIData.UI_TWEAK_ROUNDED_CORNERS);
                    }
                    mRestartApp = true;
                },
                mMainUIData.isUiTweakEnabled(MainUIData.UI_TWEAK_ROUNDED_CORNERS));
        
        options.add(multilineTitle);
        options.add(multilineSubtitle);
        if (Build.VERSION.SDK_INT > 19) {
            options.add(autoScrolledTitle);
        }
        options.add(unlocalizedTitle);
        options.add(roundedCardCorners);

        settingsPresenter.appendCheckedCategory(getContext().getString(R.string.cards_style), options);
    }

    private void appendCardSize(AppDialogPresenter settingsPresenter) {
        List<OptionItem> options = new ArrayList<>();

        for (int[] pair : new int[][] {
                {R.string.card_size_small, MainUIData.CARD_SIZE_SMALL},
                {R.string.card_size_medium, MainUIData.CARD_SIZE_MEDIUM},
                {R.string.card_size_large, MainUIData.CARD_SIZE_LARGE}}) {
            options.add(UiOptionItem.from(getContext().getString(pair[0]), option -> {
                mMainUIData.setCardSize(pair[1]);
            }, mMainUIData.getCardSize() == pair[1]));
        }

        settingsPresenter.appendRadioCategory(getContext().getString(R.string.card_size), options);
    }

    private void appendCardTitleLines(AppDialogPresenter settingsPresenter) {
        List<OptionItem> options = new ArrayList<>();

        for (int linesNum : new int[] {1, 2, 3, 4}) {
            options.add(UiOptionItem.from(String.format("%s", linesNum),
                    optionItem -> mMainUIData.setCartTitleLinesNum(linesNum),
                    linesNum == mMainUIData.getCardTitleLinesNum()));
        }

        settingsPresenter.appendRadioCategory(getContext().getString(R.string.card_title_lines_num), options);
    }

    private void appendThumbSource(AppDialogPresenter settingsPresenter) {
        List<OptionItem> options = new ArrayList<>();

        for (int[] pair : new int[][] {
                {R.string.thumb_quality_default, ClickbaitRemover.THUMB_QUALITY_DEFAULT},
                {R.string.thumb_quality_start, ClickbaitRemover.THUMB_QUALITY_START},
                {R.string.thumb_quality_middle, ClickbaitRemover.THUMB_QUALITY_MIDDLE},
                {R.string.thumb_quality_end, ClickbaitRemover.THUMB_QUALITY_END}}) {
            options.add(UiOptionItem.from(getContext().getString(pair[0]),
                    optionItem -> mMainUIData.setThumbQuality(pair[1]),
                    mMainUIData.getThumbQuality() == pair[1]
                    ));
        }

        settingsPresenter.appendRadioCategory(getContext().getString(R.string.card_content), options);
    }

    private void appendChannelSortingCategory(AppDialogPresenter settingsPresenter) {
        List<OptionItem> options = new ArrayList<>();

        for (int[] pair : new int[][] {
                {R.string.sorting_last_viewed, MainUIData.CHANNEL_SORTING_LAST_VIEWED},
                {R.string.sorting_alphabetically, MainUIData.CHANNEL_SORTING_NAME},
                {R.string.sorting_by_new_content, MainUIData.CHANNEL_SORTING_NEW_CONTENT}}) {
            options.add(UiOptionItem.from(getContext().getString(pair[0]), optionItem -> {
                mMainUIData.setChannelCategorySorting(pair[1]);
                BrowsePresenter.instance(getContext()).updateChannelSorting();
            }, mMainUIData.getChannelCategorySorting() == pair[1]));
        }

        settingsPresenter.appendRadioCategory(getContext().getString(R.string.channels_section_sorting), options);
    }

    private void appendPlaylistsCategoryStyle(AppDialogPresenter settingsPresenter) {
        List<OptionItem> options = new ArrayList<>();

        for (int[] pair : new int[][] {
                {R.string.playlists_style_grid, MainUIData.PLAYLISTS_STYLE_GRID},
                {R.string.playlists_style_rows, MainUIData.PLAYLISTS_STYLE_ROWS}}) {
            options.add(UiOptionItem.from(getContext().getString(pair[0]), optionItem -> {
                mMainUIData.setPlaylistsStyle(pair[1]);
                BrowsePresenter.instance(getContext()).updatePlaylistsStyle();
            }, mMainUIData.getPlaylistsStyle() == pair[1]));
        }

        settingsPresenter.appendRadioCategory(getContext().getString(R.string.playlists_style), options);
    }

    private void appendScaleUI(AppDialogPresenter settingsPresenter) {
        List<OptionItem> options = new ArrayList<>();

        for (float scale : new float[] {0.4f, 0.5f, 0.6f, 0.65f, 0.7f, 0.75f, 0.8f, 0.85f, 0.9f, 0.95f, 1.0f, 1.05f, 1.1f, 1.15f, 1.2f, 1.25f, 1.3f, 1.35f, 1.4f}) {
            options.add(UiOptionItem.from(String.format("%sx", scale),
                    optionItem -> {
                        mMainUIData.setUIScale(scale);
                        mRestartApp = true;
                    },
                    Helpers.floatEquals(scale, mMainUIData.getUIScale())));
        }

        settingsPresenter.appendRadioCategory(getContext().getString(R.string.scale_ui), options);
    }

    private void appendCardTextScrollSpeed(AppDialogPresenter settingsPresenter) {
        List<OptionItem> options = new ArrayList<>();

        for (float factor : new float[] {1, 1.5f, 2, 2.5f, 3, 3.5f, 4, 4.5f, 5, 5.5f, 6, 6.5f, 7, 7.5f, 8}) {
            options.add(UiOptionItem.from(String.format("%sx", Helpers.formatFloat(factor)),
                    optionItem -> mMainUIData.setCardTextScrollSpeed(factor),
                    Helpers.floatEquals(factor, mMainUIData.getCardTextScrollSpeed())));
        }

        settingsPresenter.appendRadioCategory(getContext().getString(R.string.card_text_scroll_factor), options);
    }

    private void appendVideoGridScale(AppDialogPresenter settingsPresenter) {
        List<OptionItem> options = new ArrayList<>();

        for (float scale : new float[] {0.5f, 0.6f, 0.7f, 0.8f, 0.9f, 1.0f, 1.1f, 1.2f, 1.25f, 1.3f, 1.35f, 1.4f, 1.5f}) {
            options.add(UiOptionItem.from(String.format("%sx", scale),
                    optionItem -> {
                        mMainUIData.setVideoGridScaleSetting(scale);
                        mRestartApp = true;
                    },
                    Helpers.floatEquals(scale, mMainUIData.getVideoGridScaleSetting())));
        }

        settingsPresenter.appendRadioCategory(getContext().getString(R.string.video_grid_scale), options);
    }

    private void appendTimeFormatCategory(AppDialogPresenter settingsPresenter) {
        List<OptionItem> options = new ArrayList<>();

        options.add(UiOptionItem.from(
                getContext().getString(R.string.time_format_24),
                option -> {
                    mGeneralData.set24HourLocaleEnabled(true);
                    mRestartApp = true;
                },
                mGeneralData.is24HourLocaleEnabled()));

        options.add(UiOptionItem.from(
                getContext().getString(R.string.time_format_12),
                option -> {
                    mGeneralData.set24HourLocaleEnabled(false);
                    mRestartApp = true;
                },
                !mGeneralData.is24HourLocaleEnabled()));

        settingsPresenter.appendRadioCategory(getContext().getString(R.string.time_format), options);
    }

    private void appendFeedHygieneCategory(AppDialogPresenter settingsPresenter) {
        FeedHygieneData hygiene = FeedHygieneData.instance(getContext());
        List<OptionItem> options = new ArrayList<>();

        String kwRaw = hygiene.getBlockedKeywordsRaw();
        String kwLabel = getContext().getString(R.string.feed_hygiene_blocked_keywords)
                + (kwRaw.isEmpty() ? "" : " (" + kwRaw + ")");
        options.add(UiOptionItem.from(kwLabel, opt -> SimpleEditDialog.show(
                getContext(),
                getContext().getString(R.string.feed_hygiene_blocked_keywords),
                getContext().getString(R.string.feed_hygiene_blocked_keywords_hint),
                hygiene.getBlockedKeywordsRaw(),
                newVal -> {
                    hygiene.setBlockedKeywordsRaw(newVal);
                    return true;
                }
        )));

        long capMin = hygiene.getBedtimeMaxDurationMs() / 60_000L;
        String capLabel = getContext().getString(R.string.feed_hygiene_bedtime_filter)
                + ": " + (capMin > 0 ? (capMin + " min") : getContext().getString(R.string.option_disabled));
        options.add(UiOptionItem.from(capLabel, opt -> {
            AppDialogPresenter sub = AppDialogPresenter.instance(getContext());
            List<OptionItem> caps = new ArrayList<>();
            long[] mins = {0, 10, 20, 30, 45, 60};
            for (long m : mins) {
                String lbl = m == 0 ? getContext().getString(R.string.option_disabled) : (m + " min");
                caps.add(UiOptionItem.from(lbl, o -> {
                    hygiene.setBedtimeMaxDurationMs(m * 60_000L);
                    sub.closeDialog();
                }, capMin == m));
            }
            sub.appendRadioCategory(getContext().getString(R.string.feed_hygiene_bedtime_filter), caps);
            sub.showDialog(getContext().getString(R.string.feed_hygiene_bedtime_filter));
        }));

        options.add(UiOptionItem.from(
                getContext().getString(R.string.feed_hygiene_hide_home_mixes),
                opt -> hygiene.setHideHomeMixesEnabled(opt.isSelected()),
                hygiene.isHideHomeMixesEnabled()));

        options.add(UiOptionItem.from(
                getContext().getString(R.string.feed_hygiene_hide_shorts_everywhere),
                opt -> hygiene.setHideShortsEverywhereEnabled(opt.isSelected()),
                hygiene.isHideShortsEverywhereEnabled()));

        options.add(UiOptionItem.from(
                getContext().getString(R.string.feed_hygiene_hide_ai_labeled),
                opt -> hygiene.setHideAiLabeledEnabled(opt.isSelected()),
                hygiene.isHideAiLabeledEnabled()));

        int curAgeDays = hygiene.getMaxAgeDays();
        String ageLabel = getContext().getString(R.string.feed_hygiene_max_age)
                + " (" + (curAgeDays > 0 ? (curAgeDays + "d") : getContext().getString(R.string.option_disabled)) + ")";
        options.add(UiOptionItem.from(ageLabel, opt -> {
            AppDialogPresenter sub = AppDialogPresenter.instance(getContext());
            List<OptionItem> ages = new ArrayList<>();
            int[] dayOpts = {0, 7, 30, 180, 365};
            for (int d : dayOpts) {
                String lbl = d == 0 ? getContext().getString(R.string.option_disabled) : (d + "d");
                ages.add(UiOptionItem.from(lbl, o -> {
                    hygiene.setMaxAgeDays(d);
                    sub.closeDialog();
                }, curAgeDays == d));
            }
            sub.appendRadioCategory(getContext().getString(R.string.feed_hygiene_max_age), ages);
            sub.showDialog(getContext().getString(R.string.feed_hygiene_max_age));
        }));

        options.add(UiOptionItem.from(
                getContext().getString(R.string.feed_hygiene_playlist_filter),
                opt -> {
                    AppDialogPresenter sub = AppDialogPresenter.instance(getContext());
                    List<OptionItem> filters = new ArrayList<>();
                    int cur = hygiene.getPlaylistContentFilter();
                    filters.add(UiOptionItem.from(getContext().getString(R.string.feed_hygiene_filter_all),
                            o -> { hygiene.setPlaylistContentFilter(FeedHygieneData.PLAYLIST_FILTER_ALL); sub.closeDialog(); },
                            cur == FeedHygieneData.PLAYLIST_FILTER_ALL));
                    filters.add(UiOptionItem.from(getContext().getString(R.string.feed_hygiene_filter_videos),
                            o -> { hygiene.setPlaylistContentFilter(FeedHygieneData.PLAYLIST_FILTER_VIDEOS_ONLY); sub.closeDialog(); },
                            cur == FeedHygieneData.PLAYLIST_FILTER_VIDEOS_ONLY));
                    filters.add(UiOptionItem.from(getContext().getString(R.string.feed_hygiene_filter_shorts),
                            o -> { hygiene.setPlaylistContentFilter(FeedHygieneData.PLAYLIST_FILTER_SHORTS_ONLY); sub.closeDialog(); },
                            cur == FeedHygieneData.PLAYLIST_FILTER_SHORTS_ONLY));
                    sub.appendRadioCategory(getContext().getString(R.string.feed_hygiene_playlist_filter), filters);
                    sub.showDialog(getContext().getString(R.string.feed_hygiene_playlist_filter));
                }));

        options.add(UiOptionItem.from(
                getContext().getString(R.string.feed_hygiene_wl_sort),
                opt -> {
                    AppDialogPresenter sub = AppDialogPresenter.instance(getContext());
                    List<OptionItem> sorts = new ArrayList<>();
                    int cur = hygiene.getWatchLaterSortOrder();
                    sorts.add(UiOptionItem.from(getContext().getString(R.string.feed_hygiene_sort_default),
                            o -> { hygiene.setWatchLaterSortOrder(FeedHygieneData.WL_SORT_DEFAULT); sub.closeDialog(); },
                            cur == FeedHygieneData.WL_SORT_DEFAULT));
                    sorts.add(UiOptionItem.from(getContext().getString(R.string.feed_hygiene_sort_shortest),
                            o -> { hygiene.setWatchLaterSortOrder(FeedHygieneData.WL_SORT_SHORTEST_FIRST); sub.closeDialog(); },
                            cur == FeedHygieneData.WL_SORT_SHORTEST_FIRST));
                    sorts.add(UiOptionItem.from(getContext().getString(R.string.feed_hygiene_sort_longest),
                            o -> { hygiene.setWatchLaterSortOrder(FeedHygieneData.WL_SORT_LONGEST_FIRST); sub.closeDialog(); },
                            cur == FeedHygieneData.WL_SORT_LONGEST_FIRST));
                    sub.appendRadioCategory(getContext().getString(R.string.feed_hygiene_wl_sort), sorts);
                    sub.showDialog(getContext().getString(R.string.feed_hygiene_wl_sort));
                }));

        PlayerTweaksData tweaks = PlayerTweaksData.instance(getContext());
        options.add(UiOptionItem.from(
                getContext().getString(R.string.watch_later_auto_cleanup),
                opt -> tweaks.setAutoRemoveWatchLaterEnabled(opt.isSelected()),
                tweaks.isAutoRemoveWatchLaterEnabled()));

        options.add(UiOptionItem.from(
                getContext().getString(R.string.sidebar_collapse_groups),
                opt -> {
                    tweaks.setSidebarGroupsCollapsed(opt.isSelected());
                    BrowsePresenter.instance(getContext()).updateSections();
                },
                tweaks.isSidebarGroupsCollapsed()));

        settingsPresenter.appendStringsCategory(getContext().getString(R.string.feed_hygiene), options);
    }

    private void appendMiscCategory(AppDialogPresenter settingsPresenter) {
        List<OptionItem> options = new ArrayList<>();
        
        options.add(UiOptionItem.from(getContext().getString(R.string.card_unlocalized_titles),
                option -> {
                    mMainUIData.setUnlocalizedTitlesEnabled(option.isSelected());
                    mDeArrowData.setReplaceTitlesEnabled(false);
                },
                mMainUIData.isUnlocalizedTitlesEnabled()));

        options.add(UiOptionItem.from(getContext().getString(R.string.time_format_24) + " " + getContext().getString(R.string.time_format),
                option -> {
                    mGeneralData.set24HourLocaleEnabled(option.isSelected());
                    mRestartApp = true;
                },
                mGeneralData.is24HourLocaleEnabled()));

        options.add(UiOptionItem.from(getContext().getString(R.string.app_corner_clock),
                option -> {
                    mGeneralData.setGlobalClockEnabled(option.isSelected());
                    mRestartApp = true;
                },
                mGeneralData.isGlobalClockEnabled()));

        options.add(UiOptionItem.from(getContext().getString(R.string.player_corner_clock),
                option -> mPlayerData.setGlobalClockEnabled(option.isSelected()),
                mPlayerData.isGlobalClockEnabled()));

        options.add(UiOptionItem.from(getContext().getString(R.string.player_corner_ending_time),
                option -> mPlayerData.setGlobalEndingTimeEnabled(option.isSelected()),
                mPlayerData.isGlobalEndingTimeEnabled()));

        options.add(UiOptionItem.from(getContext().getString(R.string.channels_old_look),
                optionItem -> {
                    mMainUIData.setUploadsOldLookEnabled(optionItem.isSelected());
                    mRestartApp = true;
                },
                mMainUIData.isUploadsOldLookEnabled()));

        options.add(UiOptionItem.from(getContext().getString(R.string.fullscreen_mode),
                option -> {
                    mGeneralData.setFullscreenModeEnabled(option.isSelected());
                    mRestartApp = true;
                },
                mGeneralData.isFullscreenModeEnabled()));

        options.add(UiOptionItem.from(getContext().getString(R.string.pinned_channel_rows),
                optionItem -> {
                    mMainUIData.setPinnedChannelRowsEnabled(optionItem.isSelected());
                    mRestartApp = true;
                },
                mMainUIData.isPinnedChannelRowsEnabled()));

        options.add(UiOptionItem.from(getContext().getString(R.string.playlists_rows),
                optionItem -> {
                    mMainUIData.setPlaylistsStyle(optionItem.isSelected() ? MainUIData.PLAYLISTS_STYLE_ROWS : MainUIData.PLAYLISTS_STYLE_GRID);
                    BrowsePresenter.instance(getContext()).updatePlaylistsStyle();
                },
                mMainUIData.getPlaylistsStyle() == MainUIData.PLAYLISTS_STYLE_ROWS));

        options.add(UiOptionItem.from(getContext().getString(R.string.channels_filter),
                optionItem -> mMainUIData.setChannelsFilterEnabled(optionItem.isSelected()),
                mMainUIData.isChannelsFilterEnabled()));

        options.add(UiOptionItem.from(getContext().getString(R.string.channel_search_bar),
                optionItem -> mMainUIData.setChannelSearchBarEnabled(optionItem.isSelected()),
                mMainUIData.isChannelSearchBarEnabled()));

        options.add(UiOptionItem.from(getContext().getString(R.string.channels_auto_load),
                optionItem -> mMainUIData.setUploadsAutoLoadEnabled(optionItem.isSelected()),
                mMainUIData.isUploadsAutoLoadEnabled()));

        settingsPresenter.appendCheckedCategory(getContext().getString(R.string.player_other), options);
    }
}
