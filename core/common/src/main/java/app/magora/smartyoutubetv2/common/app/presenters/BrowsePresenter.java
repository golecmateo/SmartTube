package app.magora.smartyoutubetv2.common.app.presenters;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Pair;

import androidx.annotation.Nullable;

import app.magora.mediaserviceinterfaces.oauth.Account;
import app.magora.mediaserviceinterfaces.data.MediaGroup;
import app.magora.sharedutils.helpers.Helpers;
import app.magora.sharedutils.locale.LocaleUtility;
import app.magora.sharedutils.mylogger.Log;
import app.magora.sharedutils.rx.RxHelper;
import app.magora.smartyoutubetv2.common.R;
import app.magora.smartyoutubetv2.common.app.models.data.BrowseSection;
import app.magora.smartyoutubetv2.common.app.models.data.Playlist;
import app.magora.smartyoutubetv2.common.app.models.data.SettingsGroup;
import app.magora.smartyoutubetv2.common.app.models.data.SettingsItem;
import app.magora.smartyoutubetv2.common.app.models.data.Video;
import app.magora.smartyoutubetv2.common.app.models.data.VideoGroup;
import app.magora.smartyoutubetv2.common.app.models.errors.CategoryEmptyError;
import app.magora.smartyoutubetv2.common.app.models.errors.ErrorFragmentData;
import app.magora.smartyoutubetv2.common.app.models.errors.PasswordError;
import app.magora.smartyoutubetv2.common.app.models.errors.SignInError;
import app.magora.smartyoutubetv2.common.app.models.playback.service.VideoStateService;
import app.magora.smartyoutubetv2.common.app.models.playback.service.VideoStateService.State;
import app.magora.smartyoutubetv2.common.app.presenters.base.BasePresenter;
import app.magora.smartyoutubetv2.common.app.presenters.dialogs.VideoActionPresenter;
import app.magora.smartyoutubetv2.common.app.presenters.dialogs.menu.ChannelUploadsMenuPresenter;
import app.magora.smartyoutubetv2.common.app.presenters.dialogs.menu.SectionMenuPresenter;
import app.magora.smartyoutubetv2.common.app.presenters.dialogs.menu.VideoMenuPresenter;
import app.magora.smartyoutubetv2.common.app.presenters.dialogs.menu.VideoMenuPresenter.VideoMenuCallback;
import app.magora.smartyoutubetv2.common.app.presenters.dialogs.menu.providers.channelgroup.ChannelGroupServiceWrapper;
import app.magora.smartyoutubetv2.common.app.presenters.interfaces.SectionPresenter;
import app.magora.smartyoutubetv2.common.app.presenters.interfaces.VideoGroupPresenter;
import app.magora.smartyoutubetv2.common.app.views.BrowseView;
import app.magora.smartyoutubetv2.common.misc.AppDataSourceManager;
import app.magora.smartyoutubetv2.common.misc.BrowseProcessorManager;
import app.magora.smartyoutubetv2.common.misc.MediaServiceManager;
import app.magora.smartyoutubetv2.common.misc.PlaylistState;
import app.magora.smartyoutubetv2.common.misc.MediaServiceManager.AccountChangeListener;
import app.magora.smartyoutubetv2.common.prefs.AccountsData;
import app.magora.mediaserviceinterfaces.data.ItemGroup;
import app.magora.smartyoutubetv2.common.app.presenters.dialogs.menu.providers.channelgroup.ChannelGroupServiceWrapper;
import app.magora.sharedutils.okhttp.OkHttpManager;
import app.magora.smartyoutubetv2.common.prefs.BlockedChannelData;
import app.magora.smartyoutubetv2.common.prefs.CardStyleData;
import app.magora.smartyoutubetv2.common.prefs.FeedHygieneData;
import app.magora.smartyoutubetv2.common.prefs.HomeRowComposerData;
import app.magora.smartyoutubetv2.common.prefs.PinnedChannelBadgeData;
import app.magora.smartyoutubetv2.common.prefs.PlayerTweaksData;
import app.magora.smartyoutubetv2.common.prefs.MainUIData;
import app.magora.smartyoutubetv2.common.utils.Utils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;

import io.reactivex.Observable;
import io.reactivex.disposables.Disposable;

public class BrowsePresenter extends BasePresenter<BrowseView> implements SectionPresenter, VideoGroupPresenter, AccountChangeListener {
    private static final String TAG = BrowsePresenter.class.getSimpleName();
    @SuppressLint("StaticFieldLeak")
    private static BrowsePresenter sInstance;
    private final List<BrowseSection> mSections;
    private final List<BrowseSection> mErrorSections;
    private final Map<Integer, Observable<MediaGroup>> mGridMapping;
    private final Map<Integer, Observable<List<MediaGroup>>> mRowMapping;
    private final Map<Integer, Callable<List<SettingsItem>>> mSettingsGridMapping;
    private final Map<Integer, Callable<List<Video>>> mLocalGridMappings;
    private final Map<Integer, BrowseSection> mSectionsMapping;
    private final AppDataSourceManager mDataSourcePresenter;
    private final BrowseProcessorManager mBrowseProcessor;
    private final List<Disposable> mActions;
    private final Set<String> mRequestedPages = new HashSet<>();
    private final Runnable mRefreshSection = this::refresh;
    private long mLastFocusSelectMs;
    private long mEwmaStepMs = 300L;
    private VideoGroup mLastFocusGroup;
    private int mLastFocusIndex = -1;
    private boolean mHomeStaleActive;
    private boolean mHomeUserMovedDuringStale;
    private final Runnable mFocusDwellPrewarm = () -> {
        Video focused = this.mCurrentVideo;
        if (focused == null || !focused.hasVideo() || focused.isLive || focused.videoId == null) {
            return;
        }
        // Skip speculative /player prefetch while a background/PiP video is actively playing.
        if (getContext() != null && PlaybackPresenter.instance(getContext()).isRunningInBackground()) {
            return;
        }
        app.magora.smartyoutubetv2.common.misc.NextVideoPreStager.preStageOnFocusDwell(focused.videoId);
    };
    private BrowseSection mCurrentSection;
    private Video mCurrentVideo;
    private long mLastUpdateTimeMs = -1;
    private int mBootSectionIndex;
    private int mBootstrapSectionId = -1;

    private BrowsePresenter(Context context) {
        super(context);
        mDataSourcePresenter = AppDataSourceManager.instance();
        mSections = new ArrayList<>();
        mErrorSections = new ArrayList<>();
        mGridMapping = new HashMap<>();
        mRowMapping = new HashMap<>();
        mSettingsGridMapping = new HashMap<>();
        mLocalGridMappings = new HashMap<>();
        mSectionsMapping = new HashMap<>();
        MediaServiceManager.instance().addAccountListener(this);

        mBrowseProcessor = new BrowseProcessorManager(getContext(), this::syncItem);
        mActions = new ArrayList<>();

        initSectionMappings();
        updateChannelSorting();
        updatePlaylistsStyle();
    }

    // Pure-Java BrowseStateSnapshot (~150 KB) allows low-RAM BrowseActivity.finishReally() during
    // fullscreen playback (Activities: 2 -> 1, -20 MB PSS) with 0-network-reload Back restoration.
    private static final long SNAPSHOT_TTL_MS = 15L * 60 * 1_000L;
    private static final int MAX_SNAPSHOT_GROUPS = 32;
    private int mSnapshotSectionId = -1;
    private final List<VideoGroup> mSnapshotGroups = new ArrayList<>();
    private Video mSnapshotSelectedVideo;
    private long mSnapshotSavedAtMs;
    private long mLastSnapshotRestoredAtMs;
    private boolean mSnapshotRestoreArmed;

    public void captureBackSnapshot() {
        if (mCurrentSection != null && mCurrentSection.getId() == mSnapshotSectionId && !mSnapshotGroups.isEmpty()) {
            if (mCurrentVideo != null) {
                mSnapshotSelectedVideo = mCurrentVideo;
            }
            mSnapshotSavedAtMs = SystemClock.elapsedRealtime();
            mSnapshotRestoreArmed = true;
        }
    }

    public void invalidateBackSnapshot() {
        mSnapshotRestoreArmed = false;
        mLastSnapshotRestoredAtMs = 0L;
        mSnapshotGroups.clear();
        mSnapshotSelectedVideo = null;
        mSnapshotSectionId = -1;
    }

    private void beginSnapshotForSection(BrowseSection section) {
        mSnapshotRestoreArmed = false;
        mLastSnapshotRestoredAtMs = 0L;
        mSnapshotGroups.clear();
        mSnapshotSelectedVideo = null;
        mSnapshotSectionId = section != null ? section.getId() : -1;
    }

    private void recordSnapshotGroup(BrowseSection section, VideoGroup group) {
        if (section != null && group != null && section.getId() == mSnapshotSectionId
                && mSnapshotGroups.size() < MAX_SNAPSHOT_GROUPS) {
            mSnapshotGroups.add(group);
        }
    }

    private boolean tryRestoreFromSnapshot(BrowseSection section) {
        if (section == null || getView() == null) {
            return false;
        }
        long nowMs = SystemClock.elapsedRealtime();
        boolean isDuplicateInitCallback = !mSnapshotRestoreArmed
                && mLastSnapshotRestoredAtMs > 0L
                && (nowMs - mLastSnapshotRestoredAtMs) < 1_500L
                && section.getId() == mSnapshotSectionId
                && !mSnapshotGroups.isEmpty();
        if (!mSnapshotRestoreArmed && !isDuplicateInitCallback) {
            return false;
        }
        if ((nowMs - mSnapshotSavedAtMs) > SNAPSHOT_TTL_MS) {
            mSnapshotRestoreArmed = false;
            mLastSnapshotRestoredAtMs = 0L;
            mSnapshotGroups.clear();
            return false;
        }
        // Only disarm once the matching snapshot section is focused — prevents Leanback's
        // initial header-0 (Home) callback during activity recreation from disarming a
        // Subscriptions/History/Shorts/Pinned snapshot and triggering a full network reload!
        if (section.getId() != mSnapshotSectionId || mSnapshotGroups.isEmpty()) {
            return false;
        }
        mSnapshotRestoreArmed = false;
        mLastSnapshotRestoredAtMs = nowMs;
        VideoGroup reset = VideoGroup.from(section);
        reset.setAction(VideoGroup.ACTION_REPLACE);
        getView().updateSection(reset);
        for (int i = 0; i < mSnapshotGroups.size(); i++) {
            getView().updateSection(mSnapshotGroups.get(i));
        }
        getView().showProgressBar(false);
        if (mSnapshotSelectedVideo != null) {
            mCurrentVideo = mSnapshotSelectedVideo;
            getView().selectSectionItem(mSnapshotSelectedVideo);
        }
        return true;
    }

    public static BrowsePresenter instance(Context context) {
        if (sInstance == null) {
            sInstance = new BrowsePresenter(context);
        }

        sInstance.setContext(context);

        return sInstance;
    }

    public static void unhold() {
        sInstance = null;
    }

    @Override
    public void onViewInitialized() {
        super.onViewInitialized();

        if (getView() == null) {
            return;
        }

        updateSections();

        // Move default focus
        int selectedSectionIndex = findSectionIndex(mCurrentSection != null ? mCurrentSection.getId() : mBootstrapSectionId);
        mBootstrapSectionId = -1;
        getView().selectSection(selectedSectionIndex != -1 ? selectedSectionIndex : mBootSectionIndex, true);
    }

    @Override
    public void onViewPaused() {
        super.onViewPaused();

        saveSelectedItems();
    }

    @Override
    public void onViewResumed() {
        super.onViewResumed();

        refreshIfNeeded();
    }

    private void refreshIfNeeded() {
        if (getView() == null || !isHomeSection() || mLastUpdateTimeMs == -1 || System.currentTimeMillis() - mLastUpdateTimeMs < 3 * 60 * 60 * 1_000) {
            return;
        }

        Utils.testUrl("https://www.youtube.com", () -> refresh(false));
    }

    private void saveSelectedItems() {
        // Fix position reset when jumping between sections
        if (mCurrentVideo != null && mCurrentVideo.getPositionInsideGroup() == 0 && (System.currentTimeMillis() - mCurrentVideo.timestamp) < 10_000) {
            return;
        }

        if ((isSubscriptionsSection() && getGeneralData().isRememberSubscriptionsPositionEnabled()) ||
                (isPinnedSection() && getGeneralData().isRememberPinnedPositionEnabled())) {
            getGeneralData().setSelectedItem(mCurrentSection.getId(), mCurrentVideo);
        }
    }

    private void restoreSelectedItems() {
        if (getView() == null) {
            return;
        }

        if ((isSubscriptionsSection() && getGeneralData().isRememberSubscriptionsPositionEnabled()) ||
                (isPinnedSection() && getGeneralData().isRememberPinnedPositionEnabled())) {
            getView().selectSectionItem(getGeneralData().getSelectedItem(mCurrentSection.getId()));
        }
    }

    private void initSectionMappings() {
        initSectionMapping();

        initRowAndGridMapping();

        initSettingsGridMapping();
        initLocalGridMapping();
    }

    private void initSectionMapping() {
        String country = LocaleUtility.getCurrentLocale(getContext()).getCountry();
        int uploadsType = getMainUIData().isUploadsOldLookEnabled() ? BrowseSection.TYPE_GRID : BrowseSection.TYPE_MULTI_GRID;

        mSectionsMapping.put(MediaGroup.TYPE_HOME, new BrowseSection(MediaGroup.TYPE_HOME, getContext().getString(R.string.header_home), BrowseSection.TYPE_ROW, R.drawable.icon_home, false));
        mSectionsMapping.put(MediaGroup.TYPE_SHORTS, new BrowseSection(MediaGroup.TYPE_SHORTS, getContext().getString(R.string.header_shorts), BrowseSection.TYPE_SHORTS_GRID, R.drawable.icon_shorts));
        mSectionsMapping.put(MediaGroup.TYPE_TRENDING, new BrowseSection(MediaGroup.TYPE_TRENDING, getContext().getString(R.string.header_trending), BrowseSection.TYPE_ROW, R.drawable.icon_trending));
        mSectionsMapping.put(MediaGroup.TYPE_KIDS_HOME, new BrowseSection(MediaGroup.TYPE_KIDS_HOME, getContext().getString(R.string.header_kids_home), BrowseSection.TYPE_ROW, R.drawable.icon_kids_home));
        mSectionsMapping.put(MediaGroup.TYPE_SPORTS, new BrowseSection(MediaGroup.TYPE_SPORTS, getContext().getString(R.string.header_sports), BrowseSection.TYPE_ROW, R.drawable.icon_sports));
        mSectionsMapping.put(MediaGroup.TYPE_LIVE, new BrowseSection(MediaGroup.TYPE_LIVE, getContext().getString(R.string.badge_live), BrowseSection.TYPE_ROW, R.drawable.icon_live));
        mSectionsMapping.put(MediaGroup.TYPE_MY_VIDEOS, new BrowseSection(MediaGroup.TYPE_MY_VIDEOS, getContext().getString(R.string.my_videos), BrowseSection.TYPE_GRID, R.drawable.icon_my_videos));
        mSectionsMapping.put(MediaGroup.TYPE_GAMING, new BrowseSection(MediaGroup.TYPE_GAMING, getContext().getString(R.string.header_gaming), BrowseSection.TYPE_ROW, R.drawable.icon_gaming));
        if (!Helpers.equalsAny(country, "RU", "BY")) {
            mSectionsMapping.put(MediaGroup.TYPE_NEWS, new BrowseSection(MediaGroup.TYPE_NEWS, getContext().getString(R.string.header_news), BrowseSection.TYPE_ROW, R.drawable.icon_news));
        }
        mSectionsMapping.put(MediaGroup.TYPE_MUSIC, new BrowseSection(MediaGroup.TYPE_MUSIC, getContext().getString(R.string.header_music), BrowseSection.TYPE_ROW, R.drawable.icon_music));
        mSectionsMapping.put(MediaGroup.TYPE_CHANNEL_UPLOADS, new BrowseSection(MediaGroup.TYPE_CHANNEL_UPLOADS, getContext().getString(R.string.header_channels), uploadsType, R.drawable.icon_channels, false));
        mSectionsMapping.put(MediaGroup.TYPE_SUBSCRIPTIONS, new BrowseSection(MediaGroup.TYPE_SUBSCRIPTIONS, getContext().getString(R.string.header_subscriptions), BrowseSection.TYPE_GRID, R.drawable.icon_subscriptions, false));
        mSectionsMapping.put(MediaGroup.TYPE_HISTORY, new BrowseSection(MediaGroup.TYPE_HISTORY, getContext().getString(R.string.header_history), BrowseSection.TYPE_GRID, R.drawable.icon_history, true));
        mSectionsMapping.put(MediaGroup.TYPE_BLOCKED_CHANNELS,
                new BrowseSection(MediaGroup.TYPE_BLOCKED_CHANNELS, getContext().getString(R.string.header_blocked_channels), BrowseSection.TYPE_GRID, R.drawable.icon_blocked_channels, false));
        mSectionsMapping.put(MediaGroup.TYPE_USER_PLAYLISTS, new BrowseSection(MediaGroup.TYPE_USER_PLAYLISTS, getContext().getString(R.string.header_playlists), BrowseSection.TYPE_ROW, R.drawable.icon_playlist, false));
        mSectionsMapping.put(MediaGroup.TYPE_NOTIFICATIONS, new BrowseSection(MediaGroup.TYPE_NOTIFICATIONS, getContext().getString(R.string.header_notifications), BrowseSection.TYPE_GRID, R.drawable.icon_notification, false));
        mSectionsMapping.put(MediaGroup.TYPE_PLAYBACK_QUEUE, new BrowseSection(MediaGroup.TYPE_PLAYBACK_QUEUE, getContext().getString(R.string.playback_queue_category_title), BrowseSection.TYPE_GRID, R.drawable.icon_queue, false));

        BrowseSection discoverSection = new BrowseSection(BrowseSection.ID_DISCOVER, getContext().getString(R.string.header_discover), BrowseSection.TYPE_ROW, R.drawable.icon_discover, false);
        discoverSection.setGroupHeader(true);
        mSectionsMapping.put(BrowseSection.ID_DISCOVER, discoverSection);

        BrowseSection librarySection = new BrowseSection(BrowseSection.ID_LIBRARY, getContext().getString(R.string.header_library), BrowseSection.TYPE_GRID, R.drawable.icon_subscriptions, false);
        librarySection.setGroupHeader(true);
        mSectionsMapping.put(BrowseSection.ID_LIBRARY, librarySection);
        syncAccordionGroupTypes();

        if (getSidebarService().isSettingsSectionEnabled()) {
            mSectionsMapping.put(MediaGroup.TYPE_SETTINGS, new BrowseSection(MediaGroup.TYPE_SETTINGS, getContext().getString(R.string.header_settings), BrowseSection.TYPE_SETTINGS_GRID, R.drawable.icon_settings));
        }
    }

    private void initRowAndGridMapping() {
        mRowMapping.put(MediaGroup.TYPE_HOME, getContentService().getHomeObserve());
        mRowMapping.put(MediaGroup.TYPE_TRENDING, getContentService().getTrendingObserve());
        mRowMapping.put(MediaGroup.TYPE_KIDS_HOME, getContentService().getKidsHomeObserve());
        mRowMapping.put(MediaGroup.TYPE_SPORTS, getContentService().getSportsObserve());
        mRowMapping.put(MediaGroup.TYPE_LIVE, getContentService().getLiveObserve());
        mRowMapping.put(MediaGroup.TYPE_NEWS, getContentService().getNewsObserve());
        mRowMapping.put(MediaGroup.TYPE_MUSIC, getContentService().getMusicObserve());
        mRowMapping.put(MediaGroup.TYPE_GAMING, getContentService().getGamingObserve());
        mRowMapping.put(MediaGroup.TYPE_USER_PLAYLISTS, getContentService().getPlaylistRowsObserve());

        mGridMapping.put(MediaGroup.TYPE_SHORTS, getContentService().getShortsObserve());
        mGridMapping.put(MediaGroup.TYPE_SUBSCRIPTIONS, getContentService().getSubscriptionsObserve());
        mGridMapping.put(MediaGroup.TYPE_HISTORY, getContentService().getHistoryObserve());
        mGridMapping.put(MediaGroup.TYPE_CHANNEL_UPLOADS, getContentService().getSubscribedChannelsByNewContentObserve());
        mGridMapping.put(MediaGroup.TYPE_NOTIFICATIONS, getNotificationsService().getNotificationItemsObserve());
        mGridMapping.put(MediaGroup.TYPE_MY_VIDEOS, getContentService().getMyVideosObserve());
    }

    private static final int[] DISCOVER_TAB_ORDER = {
            MediaGroup.TYPE_SHORTS,
            MediaGroup.TYPE_LIVE,
            MediaGroup.TYPE_MUSIC,
            MediaGroup.TYPE_GAMING,
            MediaGroup.TYPE_NEWS,
            MediaGroup.TYPE_SPORTS,
            MediaGroup.TYPE_KIDS_HOME,
            MediaGroup.TYPE_TRENDING
    };

    private static final int[] LIBRARY_TAB_ORDER = {
            MediaGroup.TYPE_SUBSCRIPTIONS,
            MediaGroup.TYPE_CHANNEL_UPLOADS,
            MediaGroup.TYPE_HISTORY,
            MediaGroup.TYPE_USER_PLAYLISTS,
            MediaGroup.TYPE_MY_VIDEOS,
            MediaGroup.TYPE_PLAYBACK_QUEUE,
            MediaGroup.TYPE_BLOCKED_CHANNELS,
            MediaGroup.TYPE_NOTIFICATIONS
    };

    public List<BrowseSection> getHubSubSections(int hubId) {
        int[] order = hubId == BrowseSection.ID_DISCOVER ? DISCOVER_TAB_ORDER : LIBRARY_TAB_ORDER;
        List<BrowseSection> tabs = new ArrayList<>(order.length);
        app.magora.smartyoutubetv2.common.app.presenters.service.SidebarService sidebar = getSidebarService();
        for (int id : order) {
            BrowseSection s = mSectionsMapping.get(id);
            if (s != null && (sidebar == null || sidebar.isSectionPinned(id))) {
                tabs.add(s);
            }
        }
        if (sidebar != null && tabs.size() > 1) {
            Collections.sort(tabs, (a, b) -> {
                int idxA = sidebar.getSectionIndex(a.getId());
                int idxB = sidebar.getSectionIndex(b.getId());
                if (idxA == -1 && idxB == -1) return 0;
                if (idxA == -1) return 1;
                if (idxB == -1) return -1;
                return Integer.compare(idxA, idxB);
            });
        }
        return tabs;
    }

    public int getActiveHubSubSectionId(int hubId) {
        List<BrowseSection> tabs = getHubSubSections(hubId);
        if (tabs.isEmpty()) {
            return MediaGroup.TYPE_HOME;
        }
        CardStyleData styleData = CardStyleData.instance(getContext());
        int saved = hubId == BrowseSection.ID_DISCOVER
                ? styleData.getLastDiscoverTabId()
                : styleData.getLastLibraryTabId();
        for (BrowseSection tab : tabs) {
            if (tab.getId() == saved) {
                return saved;
            }
        }
        return tabs.get(0).getId();
    }

    public void onHubSubSectionSelected(int hubId, int subSectionId) {
        CardStyleData styleData = CardStyleData.instance(getContext());
        if (hubId == BrowseSection.ID_DISCOVER) {
            styleData.setLastDiscoverTabId(subSectionId);
        } else if (hubId == BrowseSection.ID_LIBRARY) {
            styleData.setLastLibraryTabId(subSectionId);
        }
        saveSelectedItems();
        mCurrentSection = mSectionsMapping.get(subSectionId);
        mCurrentVideo = null;
        updateCurrentSection();
        restoreSelectedItems();
    }

    public int findHubForSubSection(int subSectionId) {
        for (int id : DISCOVER_TAB_ORDER) {
            if (id == subSectionId) {
                return BrowseSection.ID_DISCOVER;
            }
        }
        for (int id : LIBRARY_TAB_ORDER) {
            if (id == subSectionId) {
                return BrowseSection.ID_LIBRARY;
            }
        }
        return -1;
    }

    private int mExpandedGroupId = -1;

    public boolean isAccordionGroupId(int sectionId) {
        return sectionId == BrowseSection.ID_DISCOVER || sectionId == BrowseSection.ID_LIBRARY;
    }

    public void toggleAccordionGroup(int groupId) {
        if (!isAccordionGroupId(groupId) || getView() == null) {
            return;
        }
        int activeChildId = getActiveHubSubSectionId(groupId);
        BrowseSection child = mSectionsMapping.get(activeChildId);
        if (child != null) {
            mCurrentSection = child;
        }
        if (mExpandedGroupId == groupId) {
            mExpandedGroupId = -1;
        } else {
            mExpandedGroupId = groupId;
        }
        syncAccordionGroupTypes();
        initPinnedData();
        refreshSections();
    }

    private void syncAccordionGroupTypes() {
        syncGroupType(BrowseSection.ID_DISCOVER);
        syncGroupType(BrowseSection.ID_LIBRARY);
    }

    private void syncGroupType(int groupId) {
        BrowseSection group = mSectionsMapping.get(groupId);
        if (group == null) {
            return;
        }
        BrowseSection activeChild = mSectionsMapping.get(getActiveHubSubSectionId(groupId));
        if (activeChild != null) {
            group.setType(activeChild.getType());
        }
    }

    private void initPinnedSections() {
        mSections.clear();

        // Reset child markers before rebuilding the rail.
        for (BrowseSection mapped : mSectionsMapping.values()) {
            if (mapped != null) {
                mapped.setParentGroupId(0);
                if (mapped.isGroupHeader()) {
                    mapped.setGroupExpanded(false);
                }
            }
        }

        Collection<Video> pinnedItems = getSidebarService().getPinnedItems();

        if (getContext() != null && CardStyleData.instance(getContext()).isCompactNavigationEnabled()) {
            syncAccordionGroupTypes();
            BrowseSection home = mSectionsMapping.get(MediaGroup.TYPE_HOME);
            BrowseSection discover = mSectionsMapping.get(BrowseSection.ID_DISCOVER);
            BrowseSection library = mSectionsMapping.get(BrowseSection.ID_LIBRARY);
            if (home != null && getSidebarService().isSectionPinned(MediaGroup.TYPE_HOME)) {
                mSections.add(home);
            }
            List<BrowseSection> discoverChildren = getHubSubSections(BrowseSection.ID_DISCOVER);
            if (discover != null && !discoverChildren.isEmpty()) {
                boolean expanded = (mExpandedGroupId == BrowseSection.ID_DISCOVER);
                discover.setGroupExpanded(expanded);
                mSections.add(discover);
                if (expanded) {
                    for (BrowseSection child : discoverChildren) {
                        child.setParentGroupId(BrowseSection.ID_DISCOVER);
                        mSections.add(child);
                    }
                }
            }
            List<BrowseSection> libraryChildren = getHubSubSections(BrowseSection.ID_LIBRARY);
            if (library != null && !libraryChildren.isEmpty()) {
                boolean expanded = (mExpandedGroupId == BrowseSection.ID_LIBRARY);
                library.setGroupExpanded(expanded);
                mSections.add(library);
                if (expanded) {
                    for (BrowseSection child : libraryChildren) {
                        child.setParentGroupId(BrowseSection.ID_LIBRARY);
                        mSections.add(child);
                    }
                }
            }
            for (Video item : pinnedItems) {
                if (item != null && item.sectionId == -1) {
                    mSections.add(createPinnedSection(item));
                }
            }
            BrowseSection settings = mSectionsMapping.get(MediaGroup.TYPE_SETTINGS);
            if (settings != null) {
                mSections.add(settings);
            }
            return;
        }

        for (Video item : pinnedItems) {
            if (item != null) {
                if (item.sectionId == -1) { // pinned channel or playlist
                    BrowseSection section = createPinnedSection(item);
                    mSections.add(section);
                } else {
                    BrowseSection section = mSectionsMapping.get(item.sectionId);

                    if (section != null) {
                        mSections.add(section);
                    }
                }
            }
        }
    }

    private void initPinnedCallbacks() {
        Collection<Video> pinnedItems = getSidebarService().getPinnedItems();

        for (Video item : pinnedItems) {
            if (item != null && item.sectionId == -1) {
                createPinnedMapping(item);
            }
        }
    }

    private void initSettingsGridMapping() {
        mSettingsGridMapping.put(MediaGroup.TYPE_SETTINGS, () -> mDataSourcePresenter.getSettingItems(getContext()));
    }

    private void initLocalGridMapping() {
        mLocalGridMappings.put(MediaGroup.TYPE_PLAYBACK_QUEUE, () -> Playlist.instance().getAllReversed());
        mLocalGridMappings.put(MediaGroup.TYPE_BLOCKED_CHANNELS, this::getBlockedChannels);
    }

    private List<Video> getBlockedChannels() {
        BlockedChannelData blockedChannelData = BlockedChannelData.instance(getContext());
        List<Video> videos = new ArrayList<>();

        for (Pair<String, String> entry : blockedChannelData.getChannelIdsWithNames()) {
            Video video = new Video();
            video.channelId = entry.first;
            video.title = entry.second;
            videos.add(video);
        }

        return videos;
    }

    public void updateSections() {
        if (getView() == null) {
            return;
        }

        initPinnedData();

        refreshSections();
    }

    private void refreshSections() {
        if (getView() == null) {
            return;
        }

        // clean up (profile changed etc)
        getView().removeAllSections();

        int bootSectionId = getSidebarService().getBootSectionId();

        // Empty Home on first run fix. Switch to something non-empty.
        if (!getSignInService().isSigned() && VideoStateService.instance(getContext()).isEmpty()) {
            bootSectionId = MediaGroup.TYPE_MUSIC;
        }

        int index = 0;

        for (BrowseSection section : mErrorSections) {
            getView().addSection(index++, section);
        }

        boolean collapsePinned = PlayerTweaksData.instance(getContext()).isSidebarGroupsCollapsed();
        for (BrowseSection section : mSections) { // contains sections and pinned items!
            if (section.getId() == MediaGroup.TYPE_SETTINGS) {
                section.setEnabled(true);
            }

            if (collapsePinned && section.getData() instanceof Video) {
                getView().removeSection(section);
                continue;
            }

            if (section.isEnabled()) {
                if (section.getId() == bootSectionId) {
                    mBootSectionIndex = index;
                }
                getView().addSection(index++, section);
            } else {
                getView().removeSection(section);
            }
        }

        // Refresh and restore last focus
        int resolvedBoot = findSectionIndex(bootSectionId);
        if (resolvedBoot != -1) {
            mBootSectionIndex = resolvedBoot;
        }
        int selectedSectionIndex = findSectionIndex(mCurrentSection != null ? mCurrentSection.getId() : -1);
        getView().selectSection(selectedSectionIndex != -1 ? selectedSectionIndex : mBootSectionIndex, false);
    }

    private void initPinnedData() {
        initPinnedSections();
        initPinnedCallbacks();
        initPasswordSection();
    }

    private void sortSections() {
        // NOTE: Comparator.comparingInt API >= 24
        Collections.sort(mSections, (o1, o2) -> {
            return getSidebarService().getSectionIndex(o1.getId()) - getSidebarService().getSectionIndex(o2.getId());
        });
    }

    public void updateChannelSorting() {
        int sortingType = getMainUIData().getChannelCategorySorting();

        switch (sortingType) {
            case MainUIData.CHANNEL_SORTING_DEFAULT:
                mGridMapping.put(MediaGroup.TYPE_CHANNEL_UPLOADS, getContentService().getSubscribedChannelsObserve());
                break;
            case MainUIData.CHANNEL_SORTING_NAME2:
            case MainUIData.CHANNEL_SORTING_NAME:
                mGridMapping.put(MediaGroup.TYPE_CHANNEL_UPLOADS, getContentService().getSubscribedChannelsByNameObserve());
                break;
            case MainUIData.CHANNEL_SORTING_NEW_CONTENT:
                mGridMapping.put(MediaGroup.TYPE_CHANNEL_UPLOADS, getContentService().getSubscribedChannelsByNewContentObserve());
                break;
            case MainUIData.CHANNEL_SORTING_LAST_VIEWED:
                mGridMapping.put(MediaGroup.TYPE_CHANNEL_UPLOADS, getContentService().getSubscribedChannelsByLastViewedObserve());
                break;
        }
    }

    public void updatePlaylistsStyle() {
        int playlistsStyle = getMainUIData().getPlaylistsStyle();

        switch (playlistsStyle) {
            case MainUIData.PLAYLISTS_STYLE_GRID:
                mRowMapping.remove(MediaGroup.TYPE_USER_PLAYLISTS);
                mGridMapping.put(MediaGroup.TYPE_USER_PLAYLISTS, getContentService().getPlaylistsObserve());
                updateCategoryType(MediaGroup.TYPE_USER_PLAYLISTS, BrowseSection.TYPE_GRID);
                break;
            case MainUIData.PLAYLISTS_STYLE_ROWS:
                mGridMapping.remove(MediaGroup.TYPE_USER_PLAYLISTS);
                mRowMapping.put(MediaGroup.TYPE_USER_PLAYLISTS, getContentService().getPlaylistRowsObserve());
                updateCategoryType(MediaGroup.TYPE_USER_PLAYLISTS, BrowseSection.TYPE_ROW);
                break;
        }
    }

    private void updateCategoryType(int categoryId, int categoryType) {
        if (categoryType == -1 || categoryId == -1 || mSections == null) {
            return;
        }

        BrowseSection section = mSectionsMapping.get(categoryId);

        if (section != null) {
            section.setType(categoryType);
        }

        for (BrowseSection category : mSections) {
            if (category.getId() == categoryId) {
                category.setType(categoryType);
                break;
            }
        }
    }

    @Override
    public void onViewDestroyed() {
        super.onViewDestroyed();
        disposeActions();
        saveSelectedItems();
    }

    @Override
    public void onVideoItemSelected(Video item) {
        if (getView() == null) {
            return;
        }

        if (belongsToChannelUploadsMultiGrid(item)) {
            if (getMainUIData().isUploadsAutoLoadEnabled()) {
                updateChannelUploadsMultiGrid(item);
            } else {
                updateChannelUploadsMultiGrid(null); // clear
            }
        }

        mCurrentVideo = item;

        // Track 2D DPAD motion velocity cone along the current VideoGroup to warm adjacent cards
        // strictly in the user's forward movement direction.
        if (item != null && item.getGroup() != null && item.getGroup().getVideos() != null) {
            List<Video> rowVideos = item.getGroup().getVideos();
            int curIdx = rowVideos.indexOf(item);
            if (curIdx >= 0) {
                int dir = (mLastFocusGroup == item.getGroup() && mLastFocusIndex >= 0)
                        ? Integer.compare(curIdx, mLastFocusIndex) : 1;
                mLastFocusGroup = item.getGroup();
                mLastFocusIndex = curIdx;
                int lookaheadIdx = curIdx + (dir == 0 ? 1 : dir);
                if (lookaheadIdx >= 0 && lookaheadIdx < rowVideos.size()) {
                    Video ahead = rowVideos.get(lookaheadIdx);
                    if (ahead != null && ahead.hasVideo() && !ahead.isLive && ahead.cardImageUrl != null) {
                        app.magora.smartyoutubetv2.common.misc.NextVideoPreStager
                                .preWarmMediaCdnHostAsync(ahead.cardImageUrl, false);
                    }
                }
            }
        }

        // Schedule cancelable EWMA-adaptive DPAD focus-dwell /player + SABR TLS prefetch.
        Utils.removeCallbacks(mFocusDwellPrewarm);
        long nowMs = SystemClock.elapsedRealtime();
        if (mLastFocusSelectMs > 0L) {
            if (mHomeStaleActive) {
                mHomeUserMovedDuringStale = true;
            }
            mEwmaStepMs = app.magora.smartyoutubetv2.common.misc.NextVideoPreStager
                    .updateEwmaStepMs(mEwmaStepMs, nowMs - mLastFocusSelectMs);
        }
        if (item != null && item.getGroup() != null) {
            int rowPos = Math.max(0, item.getGroup().getPosition());
            int colPos = item.getGroup().getVideos() != null ? Math.max(0, item.getGroup().getVideos().indexOf(item)) : 0;
            app.magora.smartyoutubetv2.common.misc.FovealPriorityTracker.setFocused(rowPos, colPos);
        }
        mLastFocusSelectMs = nowMs;
        if (item != null && item.hasVideo() && !item.isLive && getContext() != null
                && CardStyleData.instance(getContext()).isFocusDwellPrewarmEnabled()) {
            long dwellMs = app.magora.smartyoutubetv2.common.misc.NextVideoPreStager
                    .computeAdaptiveDwellMs(mEwmaStepMs);
            Utils.postDelayed(mFocusDwellPrewarm, dwellMs);
        }
    }

    @Override
    public void onVideoItemClicked(Video item) {
        if (getContext() == null) {
            return;
        }

        if (item != null) {
            mCurrentVideo = item;
            if (mCurrentSection != null && mCurrentSection.getId() == mSnapshotSectionId) {
                mSnapshotSelectedVideo = item;
            }
        }

        // Check that channels new look enabled and we're on the first columnAdd commentMore actions
        if (belongsToChannelUploadsMultiGrid(item)) {
            if (getMainUIData().isUploadsAutoLoadEnabled()) {
                VideoActionPresenter.instance(getContext()).apply(item);
            } else {
                updateChannelUploadsMultiGrid(item);
            }
        } else {
            VideoActionPresenter.instance(getContext()).apply(item);
        }
    }

    @Override
    public void onVideoItemLongClicked(Video item) {
        if (getContext() == null) {
            return;
        }

        if (belongsToChannelUploads(item)) { // We need to be sure we exactly on Channels section
            ChannelUploadsMenuPresenter.instance(getContext()).showMenu(item, (videoItem, action) -> {
                if (action == VideoMenuCallback.ACTION_UNSUBSCRIBE) { // works with any uploads section look
                    removeItem(item);
                }
            });
        } else {
            VideoMenuPresenter.instance(getContext()).showMenu(item, (videoItem, action) -> {
                if (action == VideoMenuCallback.ACTION_REMOVE ||
                    action == VideoMenuCallback.ACTION_REMOVE_FROM_PLAYLIST ||
                    (action == VideoMenuCallback.ACTION_REMOVE_FROM_QUEUE && isPlaybackQueueSection())) {
                    removeItem(videoItem);
                } else if (action == VideoMenuCallback.ACTION_UNSUBSCRIBE && isMultiGridChannelUploadsSection()) {
                    removeItem(mCurrentVideo);
                    VideoMenuPresenter.instance(getContext()).closeDialog();
                } else if (action == VideoMenuCallback.ACTION_UNSUBSCRIBE && isSubscriptionsSection()) {
                    removeItemAuthor(videoItem);
                    VideoMenuPresenter.instance(getContext()).closeDialog();
                } else if (action == VideoMenuCallback.ACTION_REMOVE_AUTHOR) {
                    removeItemAuthor(videoItem);
                }
            });
        }
    }

    @Override
    public void onScrollEnd(Video item) {
        if (item == null) {
            Log.e(TAG, "Can't scroll. Video is null.");
            return;
        }

        VideoGroup group = item.getGroup();

        // The grid of the previous section can still ask for its next page after the switch.
        // The result would be added to the current section.
        if (group != null && group.getSection() != null && mCurrentSection != null && group.getSection().getId() != mCurrentSection.getId()) {
            return;
        }

        continueGroup(group);
    }

    @Override
    public void onSectionFocused(int sectionId) {
        if (sectionId == MediaGroup.TYPE_SETTINGS
                && mCurrentSection != null
                && mCurrentSection.getId() != MediaGroup.TYPE_SETTINGS) {
            mReturnSectionIdFromSettings = mCurrentSection.getId();
        } else if (sectionId != MediaGroup.TYPE_SETTINGS) {
            mReturnSectionIdFromSettings = -1;
        }

        saveSelectedItems(); // save previous state
        if (sectionId == BrowseSection.ID_DISCOVER || sectionId == BrowseSection.ID_LIBRARY) {
            mCurrentSection = mSectionsMapping.get(getActiveHubSubSectionId(sectionId));
        } else {
            mCurrentSection = findSectionById(sectionId);
            if (getContext() != null && CardStyleData.instance(getContext()).isCompactNavigationEnabled()) {
                int parentHub = findHubForSubSection(sectionId);
                if (parentHub == BrowseSection.ID_DISCOVER) {
                    CardStyleData.instance(getContext()).setLastDiscoverTabId(sectionId);
                    syncGroupType(BrowseSection.ID_DISCOVER);
                } else if (parentHub == BrowseSection.ID_LIBRARY) {
                    CardStyleData.instance(getContext()).setLastLibraryTabId(sectionId);
                    syncGroupType(BrowseSection.ID_LIBRARY);
                }
            }
        }
        mCurrentVideo = null; // fast scroll through the sections (fix empty selected item)
        updateCurrentSection();
        restoreSelectedItems(); // Don't place anywhere else
    }

    @Override
    public void onSectionLongPressed(int sectionId) {
        SectionMenuPresenter.instance(getContext()).showMenu(findSectionById(sectionId));
    }

    @Override
    public boolean hasPendingActions() {
        return RxHelper.isAnyActionRunning(mActions);
    }

    public boolean isItemPinned(Video item) {
        Collection<Video> items = getSidebarService().getPinnedItems();

        return items.contains(item);
    }

    public void moveSectionUp(BrowseSection section) {
        if (section == null) {
            return;
        }
        mCurrentSection = section; // move current focus
        if (!moveAccordionChild(section, -1)) {
            getSidebarService().moveSectionUp(section.getId());
        }
        updateSections();
    }

    public void moveSectionDown(BrowseSection section) {
        if (section == null) {
            return;
        }
        mCurrentSection = section; // move current focus
        if (!moveAccordionChild(section, 1)) {
            getSidebarService().moveSectionDown(section.getId());
        }
        updateSections();
    }

    private boolean moveAccordionChild(BrowseSection section, int delta) {
        if (getContext() == null || !CardStyleData.instance(getContext()).isCompactNavigationEnabled()) {
            return false;
        }
        int hubId = findHubForSubSection(section.getId());
        if (hubId == -1) {
            return false;
        }
        List<BrowseSection> siblings = getHubSubSections(hubId);
        int pos = -1;
        for (int i = 0; i < siblings.size(); i++) {
            if (siblings.get(i).getId() == section.getId()) {
                pos = i;
                break;
            }
        }
        int neighbor = pos + delta;
        if (pos != -1 && neighbor >= 0 && neighbor < siblings.size()) {
            getSidebarService().swapSections(section.getId(), siblings.get(neighbor).getId());
        }
        return true;
    }

    public void renameSection(BrowseSection section) {
        mCurrentSection = section; // move current focus
        getSidebarService().renameSection(section.getId(), section.getTitle());
        updateSections();
    }

    public void renameSection(Video section) {
        getSidebarService().renameSection(section.getId(), section.getTitle());
        updateSections();
    }

    public void enableAllSections(boolean enable) {
        enableSection(MediaGroup.TYPE_HISTORY, enable);
        enableSection(MediaGroup.TYPE_USER_PLAYLISTS, enable);
        enableSection(MediaGroup.TYPE_SUBSCRIPTIONS, enable);
        enableSection(MediaGroup.TYPE_CHANNEL_UPLOADS, enable);
        enableSection(MediaGroup.TYPE_GAMING, enable);
        enableSection(MediaGroup.TYPE_MUSIC, enable);
        enableSection(MediaGroup.TYPE_NEWS, enable);
        enableSection(MediaGroup.TYPE_HOME, enable);
        enableSection(MediaGroup.TYPE_TRENDING, enable);
        enableSection(MediaGroup.TYPE_SHORTS, enable);
    }

    public void enableSection(int sectionId, boolean enable) {
        getSidebarService().enableSection(sectionId, enable);

        if (!enable && mCurrentSection != null && mCurrentSection.getId() == sectionId) {
            mCurrentSection = findNearestSection(sectionId);
        }

        updateSections();
    }

    public void pinItem(Video item) {
        if (getView() == null) {
            return;
        }

        int idx = getSidebarService().addPinnedItem(item);

        createPinnedMapping(item);

        BrowseSection newSection = createPinnedSection(item);
        if (!mSections.contains(newSection)) {
            if (idx != -1) {
                mSections.add(idx, newSection);
            } else {
                mSections.add(newSection);
            }
        }
        getView().addSection(idx, newSection);
    }

    public void pinItem(String title, int resId, ErrorFragmentData data) {
        if (getView() == null) {
            return;
        }

        BrowseSection newSection = new BrowseSection(title.hashCode(), title, BrowseSection.TYPE_ERROR, resId, false, data);
        Helpers.removeIf(mErrorSections, section -> section.getId() == newSection.getId());
        mErrorSections.add(newSection);
        getView().addSection(0, newSection);
    }

    private void appendToSections(String title, int resId, ErrorFragmentData data) {
        int id = title.hashCode();
        Helpers.removeIf(mSections, section -> section.getId() == id);
        mSections.add(new BrowseSection(id, title, BrowseSection.TYPE_ERROR, resId, false, data));
    }

    public void unpinItem(Video item) {
        getSidebarService().removePinnedItem(item);
        getGeneralData().removeSelectedItem(item.getId());

        BrowseSection section = null;

        for (BrowseSection cat : mSections) {
            if (cat.getId() == item.getId()) {
                section = cat;
                break;
            }
        }

        mGridMapping.remove(item.getId());

        if (getView() != null) {
            getView().removeSection(section);
        }
    }

    public void refresh() {
        refresh(true);
    }

    public void refresh(boolean focusOnContent) {
        mSnapshotRestoreArmed = false;
        mLastSnapshotRestoredAtMs = 0L;
        updateCurrentSection();
        if (focusOnContent && getView() != null) {
            getView().focusOnContent();
        }
    }

    private void updateRefreshTime() {
        mLastUpdateTimeMs = System.currentTimeMillis();
    }

    private void updateCurrentSection() {
        disposeActions();

        if (getView() == null || mCurrentSection == null) {
            return;
        }

        if (tryRestoreFromSnapshot(mCurrentSection)) {
            Log.d(TAG, "Restored section %s from in-memory snapshot (0 network calls)", mCurrentSection.getTitle());
            return;
        }

        // Skip transient header-0 network fetch while a non-zero snapshot section is being restored.
        if (mSnapshotRestoreArmed && mCurrentSection.getId() != mSnapshotSectionId) {
            return;
        }

        Log.d(TAG, "Update section %s", mCurrentSection.getTitle());
        updateSection(mCurrentSection);
    }

    private void updateSection(BrowseSection section) {
        if (section != null && getContext() != null) {
            app.magora.smartyoutubetv2.common.misc.LocalMarkovPrefetcher
                    .instance(getContext()).onSectionVisited(section.getId());
        }
        switch (section.getType()) {
            case BrowseSection.TYPE_GRID:
            case BrowseSection.TYPE_SHORTS_GRID:
                if (mGridMapping.containsKey(section.getId())) {
                    Observable<MediaGroup> group = mGridMapping.get(section.getId());
                    updateVideoGrid(section, group, section.isAuthOnly());
                } else if (mLocalGridMappings.containsKey(section.getId())) {
                    Callable<List<Video>> localVideos = mLocalGridMappings.get(section.getId());
                    updateLocalGrid(section, localVideos);
                }
                break;
            case BrowseSection.TYPE_ROW:
                Observable<List<MediaGroup>> groups = mRowMapping.get(section.getId());
                updateVideoRows(section, groups, section.isAuthOnly());
                break;
            case BrowseSection.TYPE_SETTINGS_GRID:
                Callable<List<SettingsItem>> items = mSettingsGridMapping.get(section.getId());
                updateSettingsGrid(section, items);
                break;
            case BrowseSection.TYPE_MULTI_GRID:
                Observable<MediaGroup> group2 = mGridMapping.get(section.getId());
                updateVideoGrid(section, group2, 0, section.isAuthOnly());
                break;
            case BrowseSection.TYPE_ERROR:
                getView().showProgressBar(false);
                break;
        }

        updateRefreshTime();
    }

    private void updateSettingsGrid(BrowseSection section, Callable<List<SettingsItem>> items) {
        getView().updateSection(SettingsGroup.from(Helpers.get(items), section));
        getView().showProgressBar(false);
    }

    private void updateLocalGrid(BrowseSection section, Callable<List<Video>> items) {
        VideoGroup videoGroup = VideoGroup.from(Helpers.get(items), section);
        videoGroup.setAction(VideoGroup.ACTION_REPLACE);
        videoGroup.setId(videoGroup.hashCode());
        videoGroup.setTitle(section.getTitle());
        getView().updateSection(videoGroup);
        getView().showProgressBar(false);
    }

    private void updateVideoRows(BrowseSection section, Observable<List<MediaGroup>> groups, boolean authCheck) {
        Log.d(TAG, "loadRowsHeader: Start loading section: " + section.getTitle());

        authCheck(authCheck, () -> updateVideoRows(section, groups));
    }

    private void updateVideoGrid(BrowseSection section, Observable<MediaGroup> group, boolean authCheck) {
        updateVideoGrid(section, group, -1, authCheck);
    }

    private void updateVideoGrid(BrowseSection section, Observable<MediaGroup> group, int column, boolean authCheck) {
        Log.d(TAG, "loadMultiGridHeader: Start loading section: " + section.getTitle());

        authCheck(authCheck, () -> updateVideoGrid(section, group, column));
    }

    private void updateVideoRows(BrowseSection section, Observable<List<MediaGroup>> groups) {
        Log.d(TAG, "updateRowsHeader: Start loading section: " + section.getTitle());

        disposeActions();

        if (getView() == null) {
            Log.e(TAG, "Browse view has been unloaded from the memory. Low RAM?");
            getViewManager().startView(BrowseView.class);
            return;
        }
        
        getView().showProgressBar(true);

        VideoGroup firstGroup = VideoGroup.from(section);
        firstGroup.setAction(VideoGroup.ACTION_REPLACE);
        getView().updateSection(firstGroup);
        beginSnapshotForSection(section);

        if (groups == null) {
            // No group. Maybe just clear.
            getView().showProgressBar(false);
            return;
        }

        AtomicInteger groupIndex = new AtomicInteger(-1);

        // Instant-Paint Stale-While-Revalidate (SWR) Home snapshot: paint cached Home cards on
        // Frame 1 (< 50 ms, zero spinner) while the live /browse request loads in the background.
        final boolean isHome = section != null && section.getId() == MediaGroup.TYPE_HOME;
        final String accountKey = getSignInService().getSelectedAccount() != null
                ? String.valueOf(getSignInService().getSelectedAccount().getId()) : "anon";
        boolean paintedStaleHome = false;
        int cachedRowCount = 0;
        mHomeStaleActive = false;
        mHomeUserMovedDuringStale = false;
        if (isHome) {
            List<VideoGroup> cachedRows = app.magora.smartyoutubetv2.common.misc.HomeSnapshotStore
                    .loadSync(getContext(), accountKey, section);
            if (cachedRows != null && !cachedRows.isEmpty()) {
                for (int i = 0; i < cachedRows.size(); i++) {
                    getView().updateSection(cachedRows.get(i));
                }
                getView().showProgressBar(false);
                paintedStaleHome = true;
                cachedRowCount = cachedRows.size();
                mHomeStaleActive = true;
            }
        }
        final boolean hadStalePaint = paintedStaleHome;
        final int initialCachedRows = cachedRowCount;
        final java.util.concurrent.atomic.AtomicBoolean firstLiveBatch = new java.util.concurrent.atomic.AtomicBoolean(true);

        // Custom Home Row Composer: prepend user-pinned History / Subscriptions / Watch Later rows on Home.
        if (isHome && getSignInService().isSigned()) {
            appendCustomHomeRowsIfEnabled(section, groupIndex);
        }

        Disposable updateAction = groups
                .subscribe(
                        mediaGroups -> {
                            getView().showProgressBar(false);

                            filterHomeIfNeeded(mediaGroups);
                            boolean isFirstLive = !mediaGroups.isEmpty() && firstLiveBatch.compareAndSet(true, false);
                            boolean userAlreadyBrowsingStale = isFirstLive && hadStalePaint && mHomeUserMovedDuringStale;
                            if (isFirstLive) {
                                mHomeStaleActive = false;
                                if (hadStalePaint) {
                                    // Surgical keyed reconciliation strictly on Batch #1 (never wipe Batch #1 when Batch #2 arrives!).
                                    beginSnapshotForSection(section);
                                    groupIndex.set(-1);
                                }
                            }

                            List<VideoGroup> freshHomeGroups = (isHome && isFirstLive) ? new ArrayList<>(mediaGroups.size()) : null;
                            for (MediaGroup mediaGroup : mediaGroups) {
                                if (mediaGroup.isEmpty()) {
                                    Log.e(TAG, "loadRowsHeader: MediaGroup is empty. Group Name: " + mediaGroup.getTitle());
                                    continue;
                                }

                                int rowIdx = groupIndex.incrementAndGet();
                                VideoGroup videoGroup = VideoGroup.from(mediaGroup, section, rowIdx);

                                if (TextUtils.isEmpty(videoGroup.getTitle())) {
                                    videoGroup.setTitle(getContext().getString(R.string.suggestions));
                                }

                                filterFeedHygieneIfNeeded(section, videoGroup);
                                recordSnapshotGroup(section, videoGroup);
                                if (freshHomeGroups != null) {
                                    freshHomeGroups.add(videoGroup);
                                }
                                if (isFirstLive && hadStalePaint && rowIdx < initialCachedRows) {
                                    // Anti-yank guardrail: if user already navigated into cached rows,
                                    // keep visible top rows steady so cards never jump under their cursor.
                                    if (userAlreadyBrowsingStale) {
                                        continue;
                                    }
                                    videoGroup.setAction(VideoGroup.ACTION_RECONCILE);
                                }
                                getView().updateSection(videoGroup);
                                app.magora.smartyoutubetv2.common.utils.FrameBudgetScheduler.instance()
                                        .enqueue(() -> mBrowseProcessor.process(videoGroup));

                                continueGroupIfNeeded(videoGroup, false);
                            }
                            if (freshHomeGroups != null && !freshHomeGroups.isEmpty()) {
                                app.magora.smartyoutubetv2.common.misc.HomeSnapshotStore
                                        .saveAsync(getContext(), accountKey, freshHomeGroups);
                            }
                        },
                        error -> {
                            Log.e(TAG, "updateRowsHeader error: %s", error.getMessage());
                            handleLoadError(error);
                        }, () -> handleLoadError(null));

        mActions.add(updateAction);
    }

    private void updateVideoGrid(BrowseSection section, Observable<MediaGroup> group, int column) {
        disposeActions();

        if (getView() == null) {
            Log.e(TAG, "Browse view has been unloaded from the memory. Low RAM?");
            getViewManager().startView(BrowseView.class);
            return;
        }

        Log.d(TAG, "updateGridHeader: Start loading section: " + section.getTitle());

        getView().showProgressBar(true);

        // Stay on the same group in case of multiple subscribe calls
        VideoGroup baseGroup = VideoGroup.from(section, column);
        baseGroup.setAction(VideoGroup.ACTION_REPLACE);
        getView().updateSection(baseGroup);
        beginSnapshotForSection(section);

        if (group == null) {
            // No group. Maybe just clear.
            getView().showProgressBar(false);
            return;
        }

        Disposable updateAction = group
                .subscribe(
                        mediaGroup -> {
                            getView().showProgressBar(false);

                            if (getView() == null) {
                                Log.e(TAG, "Browse view has been unloaded from the memory. Low RAM?");
                                getViewManager().startView(BrowseView.class);
                                return;
                            }

                            VideoGroup videoGroup = VideoGroup.from(baseGroup, mediaGroup);
                            if (section != null && section.getId() == MediaGroup.TYPE_SUBSCRIPTIONS) {
                                // #6184: Zero-polling passive update of pinned channel new-upload badges.
                                PinnedChannelBadgeData.instance(getContext()).recordSubscriptionsFeed(videoGroup.getVideos());
                            } else if (section != null && section.getData() instanceof Video) {
                                Video sectionData = (Video) section.getData();
                                String latestId = videoGroup.getVideos() != null && !videoGroup.getVideos().isEmpty()
                                        ? videoGroup.getVideos().get(0).videoId : null;
                                PinnedChannelBadgeData.instance(getContext()).markChannelOpened(
                                        sectionData.channelId, section.getTitle(), latestId);
                            }
                            filterGroupedSubscriptionChannelsIfNeeded(section, videoGroup);
                            filterFeedHygieneIfNeeded(section, videoGroup);
                            appendLocalHistory(videoGroup);
                            recordSnapshotGroup(section, videoGroup);
                            getView().updateSection(videoGroup);
                            mBrowseProcessor.process(videoGroup);

                            continueGroupIfNeeded(videoGroup);
                        },
                        error -> {
                            Log.e(TAG, "updateGridHeader error: %s", error.getMessage());
                            handleLoadError(error);
                        }, () -> handleLoadError(null));

        mActions.add(updateAction);
    }

    private void appendCustomHomeRowsIfEnabled(BrowseSection section, AtomicInteger groupIndex) {
        HomeRowComposerData composer = HomeRowComposerData.instance(getContext());
        List<HomeRowComposerData.HomeRowSpec> rows = composer.getActiveOrderedRows();
        if (rows.isEmpty()) {
            return;
        }
        for (int i = 0; i < rows.size(); i++) {
            HomeRowComposerData.HomeRowSpec spec = rows.get(i);
            if (HomeRowComposerData.ROW_HISTORY.equals(spec.id)) {
                appendSingleCustomHomeRow(section, getContentService().getHistoryObserve(),
                        getContext().getString(R.string.header_history), groupIndex);
            } else if (HomeRowComposerData.ROW_SUBSCRIPTIONS.equals(spec.id)) {
                appendSingleCustomHomeRow(section, getContentService().getSubscriptionsObserve(),
                        getContext().getString(R.string.header_subscriptions), groupIndex);
            } else if (HomeRowComposerData.ROW_WATCH_LATER.equals(spec.id)) {
                appendSingleCustomHomeRow(section, getContentService().getPlaylistsObserve(),
                        getContext().getString(R.string.header_playlists), groupIndex);
            } else if (spec.isChannelRow()) {
                Video channelVideo = new Video();
                channelVideo.channelId = spec.channelId;
                channelVideo.title = spec.title;
                Observable<MediaGroup> uploads = ChannelUploadsPresenter.instance(getContext())
                        .obtainUploadsObservable(channelVideo);
                appendSingleCustomHomeRow(section, uploads, spec.title, groupIndex);
            }
        }
    }

    private void appendSingleCustomHomeRow(BrowseSection section, Observable<MediaGroup> source,
                                           String fallbackTitle, AtomicInteger groupIndex) {
        if (source == null) {
            return;
        }
        Disposable d = source.subscribe(
                mediaGroup -> {
                    if (getView() == null || mediaGroup == null || mediaGroup.isEmpty()) {
                        return;
                    }
                    VideoGroup vg = VideoGroup.from(mediaGroup, section, groupIndex.incrementAndGet());
                    if (TextUtils.isEmpty(vg.getTitle())) {
                        vg.setTitle(fallbackTitle);
                    }
                    filterFeedHygieneIfNeeded(section, vg);
                    recordSnapshotGroup(section, vg);
                    getView().updateSection(vg);
                },
                error -> Log.d(TAG, "Custom home row skipped: %s", error.getMessage())
        );
        mActions.add(d);
    }

    /**
     * #5883, #6718, #6710, #6319, #5336, #3867: Upstream Smart Feed Hygiene filter & sort.
     * Drops blocked keywords (zero-regex char[][]), bedtime-exceeding videos, Home mixes,
     * and unwanted playlist Shorts/Videos before cards reach Leanback/Glide.
     */
    private void filterFeedHygieneIfNeeded(BrowseSection section, VideoGroup videoGroup) {
        if (videoGroup == null) {
            return;
        }
        FeedHygieneData hygiene = FeedHygieneData.instance(getContext());
        if (!hygiene.isAnyBrowseFilterActive()) {
            return;
        }
        List<Video> videos = videoGroup.getVideos();
        if (videos == null || videos.isEmpty()) {
            return;
        }
        final int sectionId = section != null ? section.getId() : -1;
        final boolean isHome = sectionId == MediaGroup.TYPE_HOME;
        final boolean isPlaylistSection = sectionId == MediaGroup.TYPE_USER_PLAYLISTS;
        final boolean isShortsTab = sectionId == MediaGroup.TYPE_SHORTS;
        final boolean hasKeywords = hygiene.hasBlockedKeywords();
        final boolean hideMixes = isHome && hygiene.isHideHomeMixesEnabled();
        final boolean hideShortsEverywhere = !isShortsTab && hygiene.isHideShortsEverywhereEnabled();
        final boolean hideAi = hygiene.isHideAiLabeledEnabled();
        boolean hasWatchLater = false;

        for (int i = videos.size() - 1; i >= 0; i--) {
            Video v = videos.get(i);
            if (v == null) {
                continue;
            }
            if ("WL".equals(v.playlistId)) {
                hasWatchLater = true;
            }
            // Persistent "Not Interested" across every row (Home, Subs, Gaming, Music, Sports, etc.)
            if (v.videoId != null && hygiene.isNotInterested(v.videoId)) {
                videos.remove(i);
                continue;
            }
            // #5392-safe Hide Shorts across all non-Shorts sections: strictly checks videoId != null so hybrid channels are never dropped.
            if (hideShortsEverywhere && v.videoId != null && v.isShorts) {
                videos.remove(i);
                continue;
            }
            if (hideAi && FeedHygieneData.isAiLabeled(v)) {
                videos.remove(i);
                continue;
            }
            if (hygiene.isOlderThanMaxAge(v)) {
                videos.remove(i);
                continue;
            }
            if (hideMixes && FeedHygieneData.isHomeMix(v)) {
                videos.remove(i);
                continue;
            }
            if (hasKeywords && (hygiene.matchesBlockedKeyword(v.getTitle())
                    || hygiene.matchesBlockedKeyword(v.getAuthor()))) {
                videos.remove(i);
                continue;
            }
            if (hygiene.exceedsBedtimeCap(v)) {
                videos.remove(i);
                continue;
            }
            if ((isPlaylistSection || "WL".equals(v.playlistId)) && hygiene.shouldFilterPlaylistItem(v)) {
                videos.remove(i);
            }
        }

        if (hasWatchLater || (section != null && section.getData() instanceof Video && "WL".equals(((Video) section.getData()).playlistId))) {
            hygiene.sortWatchLaterInPlace(videos);
        }
    }

    /**
     * #3948: Exclude channels that belong to a user Subscription Group from the main Subscriptions feed
     * via an O(1) HashSet lookup before items enter the adapter (also trims Browse RAM & Glide load).
     */
    private void filterGroupedSubscriptionChannelsIfNeeded(BrowseSection section, VideoGroup videoGroup) {
        if (section == null || section.getId() != MediaGroup.TYPE_SUBSCRIPTIONS || videoGroup == null) {
            return;
        }
        if (!PlayerTweaksData.instance(getContext()).isExcludeSubGroupChannelsEnabled()) {
            return;
        }
        List<Video> videos = videoGroup.getVideos();
        if (videos == null || videos.isEmpty()) {
            return;
        }
        List<ItemGroup> groups = ChannelGroupServiceWrapper.instance(getContext()).getChannelGroups();
        if (groups == null || groups.isEmpty()) {
            return;
        }
        java.util.HashSet<String> groupedChannelIds = new java.util.HashSet<>();
        for (ItemGroup g : groups) {
            if (g == null || g.getItems() == null) {
                continue;
            }
            for (ItemGroup.Item item : g.getItems()) {
                if (item != null && item.getChannelId() != null) {
                    groupedChannelIds.add(item.getChannelId());
                }
            }
        }
        if (groupedChannelIds.isEmpty()) {
            return;
        }
        for (int i = videos.size() - 1; i >= 0; i--) {
            Video v = videos.get(i);
            if (v != null && v.channelId != null && groupedChannelIds.contains(v.channelId)) {
                videos.remove(i);
            }
        }
    }

    private void continueGroup(VideoGroup group) {
        continueGroup(group, true);
    }

    private void continueGroup(VideoGroup group, boolean showLoading) {
        if (getView() == null) {
            Log.e(TAG, "Can't continue group. The view is null.");
            return;
        }

        if (group == null) {
            Log.e(TAG, "Can't continue group. The group is null.");
            return;
        }

        if (getCurrentSection() != null && mLocalGridMappings.containsKey(getCurrentSection().getId())) {
            Log.d(TAG, "Local grid section doesn't assume a continuation...");
            return;
        }

        MediaGroup mediaGroup = group.getMediaGroup();
        String pageKey = mediaGroup != null ? mediaGroup.getNextPageKey() : null;

        // Load every page once. The last page of Watch later points to the first one again.
        if (pageKey != null && !mRequestedPages.add(pageKey)) {
            return;
        }

        Log.d(TAG, "continueGroup: start continue group: " + group.getTitle());

        // Small amount of items == small load time. Loading bar are useless?
        if (showLoading) {
            getView().showProgressBar(true);
        }

        Observable<MediaGroup> continuation;

        //if (mediaGroup.getType() == MediaGroup.TYPE_SUGGESTIONS) { // Pinned playlist
        //    continuation = mItemService.continueGroupObserve(mediaGroup);
        //} else {
        //    continuation = getContentService().continueGroupObserve(mediaGroup);
        //}

        continuation = getContentService().continueGroupObserve(mediaGroup);

        int sizeBefore = Math.max(group.getSize(), 0);

        Disposable continueAction = continuation
                .subscribe(
                        continueGroup -> {
                            getView().showProgressBar(false);

                            VideoGroup videoGroup = VideoGroup.from(group, continueGroup);
                            recordSnapshotGroup(mCurrentSection, videoGroup);
                            getView().updateSection(videoGroup);
                            mBrowseProcessor.process(videoGroup);

                            // #6630: Strict progress invariant - only auto-continue when this page
                            // actually added at least one new visible item.
                            if (videoGroup.getSize() > sizeBefore) {
                                continueGroupIfNeeded(videoGroup, showLoading);
                            }
                        },
                        error -> {
                            Log.e(TAG, "continueGroup error: %s", error.getMessage());
                            mRequestedPages.remove(pageKey); // allow retry
                            if (getView() != null) {
                                getView().showProgressBar(false);
                            }
                        },
                        () -> {
                            if (getView() != null) {
                                getView().showProgressBar(false);
                            }
                        }
                );

        mActions.add(continueAction);
    }

    private void authCheck(boolean check, Runnable callback) {
        if (!check) {
            callback.run();
            return;
        }

        getView().showProgressBar(true);

        if (getSignInService().isSigned()) {
            callback.run();
        } else if (getView() != null) {
            if (isHistorySection() && !VideoStateService.instance(getContext()).isEmpty()) {
                getView().showProgressBar(false);
                VideoGroup videoGroup = VideoGroup.from(getCurrentSection());
                appendLocalHistory(videoGroup);
                getView().updateSection(videoGroup);
            } else {
                getView().showProgressBar(false);
                getView().showError(new SignInError(getContext()));
            }
        }
    }

    /**
     * Most tiny ui has 8 cards in a row or 24 in grid.
     */
    private void continueGroupIfNeeded(VideoGroup group) {
        continueGroupIfNeeded(group, true);
    }

    /**
     * Most tiny ui has 8 cards in a row or 24 in grid.
     */
    private void continueGroupIfNeeded(VideoGroup group, boolean showLoading) {
        if (MediaServiceManager.instance().shouldContinueTheGroup(getContext(), group, isGridSection())) {
            continueGroup(group, showLoading);
        }
    }

    private void disposeActions() {
        RxHelper.disposeActions(mActions);
        mRequestedPages.clear();
        Utils.removeCallbacks(mRefreshSection);
        mLastUpdateTimeMs = -1;
        mBrowseProcessor.dispose();
        MediaServiceManager.instance().resetContinuationGuard();
    }

    private void updateChannelUploadsMultiGrid(Video item) {
        if (mCurrentSection == null) {
            return;
        }

        updateVideoGrid(mCurrentSection, ChannelUploadsPresenter.instance(getContext()).obtainUploadsObservable(item), 1, false);
    }

    private boolean belongsToChannelUploadsMultiGrid(Video item) {
        return isMultiGridChannelUploadsSection() && belongsToChannelUploads(item);
    }

    private boolean belongsToChannelUploads(Video item) {
        return item.belongsToChannelUploads() && !item.hasVideo();
    }

    @Nullable
    public BrowseSection getCurrentSection() {
        return mCurrentSection;
    }

    private BrowseSection findSectionById(int sectionId) {
        for (BrowseSection section : mErrorSections) {
            if (section.getId() == sectionId) {
                return section;
            }
        }

        for (BrowseSection section : mSections) {
            if (section.getId() == sectionId) {
                return section;
            }
        }

        return mSectionsMapping.get(sectionId);
    }

    private int findSectionIndex(int sectionId) {
        if (sectionId == -1) {
            return -1;
        }

        int exact = findExactSectionIndex(sectionId);
        if (exact != -1) {
            return exact;
        }

        if (getContext() != null && CardStyleData.instance(getContext()).isCompactNavigationEnabled()) {
            int hubId = findHubForSubSection(sectionId);
            if (hubId != -1) {
                return findExactSectionIndex(hubId);
            }
        }

        return -1;
    }

    private int findExactSectionIndex(int targetId) {
        int sectionIndex = -1;

        for (BrowseSection section : mErrorSections) {
            if (section.isEnabled()) {
                sectionIndex++;
                if (section.getId() == targetId) {
                    return sectionIndex;
                }
            }
        }

        for (BrowseSection section : mSections) {
            if (section.isEnabled()) {
                sectionIndex++;
                if (section.getId() == targetId) {
                    return sectionIndex;
                }
            }
        }

        return -1;
    }

    private BrowseSection findNearestSection(int sectionId) {
        BrowseSection result = findNearestSection(mErrorSections, sectionId);

        if (result == null) {
            result = findNearestSection(mSections, sectionId);
        }

        return result;
    }

    private BrowseSection findNearestSection(List<BrowseSection> sections, int sectionId) {
        BrowseSection result = null;
        BrowseSection previousSection = null;
        boolean found = false;
        for (BrowseSection section : sections) {
            if (section.getId() == sectionId) {
                found = true;
                continue;
            }
            if (section.isEnabled()) {
                if (found) {
                    result = section;
                    break;
                }
                previousSection = section;
            }
        }

        return result != null ? result : previousSection;
    }

    private void filterHomeIfNeeded(List<MediaGroup> mediaGroups) {
        if (mediaGroups == null || !isHomeSection()) {
            return;
        }

        Helpers.removeIf(mediaGroups, value -> Helpers.containsAny(
                value.getTitle(),
                "Primetime", // Free movies and shows row
                "News", // Top news
                "news", // Top news
                "NBA TV", // Sports
                "The Life of a Showgirl", // Taylor Swift ADS
                "FIFA", // Sports (FIFA World Cup 2026™)
                "FORMULA 1" // Sports (FORMULA 1 BRITISH GRAND PRIX)
        ) || Helpers.equalsAny(
                value.getTitle(),
                //getContext().getString(R.string.news_row_name),
                getContext().getString(R.string.breaking_news_row_name),
                getContext().getString(R.string.covid_news_row_name)
        ));
    }

    private int moveToTopIfNeeded(MediaGroup mediaGroup) {
        if (mediaGroup == null) {
            return -1;
        }

        return Helpers.equalsAny(mediaGroup.getTitle(), getContext().getString(R.string.trending_row_name)) ? 0 : -1;
    }

    private Observable<MediaGroup> createPinnedGridAction(Video item) {
        if (item.channelGroupId != null) {
            return getContentService().getRssFeedObserve(ChannelGroupServiceWrapper.instance(getContext()).findChannelIdsForGroup(item.channelGroupId));
        }

        return ChannelUploadsPresenter.instance(getContext()).obtainUploadsObservable(item);
    }

    private Observable<List<MediaGroup>> createPinnedRowAction(Video item) {
        return ChannelPresenter.instance(getContext()).obtainChannelObservable(item.channelId);
    }

    /**
     * Is Channels new look enabled?
     */
    public boolean isMultiGridChannelUploadsSection() {
        return mCurrentSection != null && mCurrentSection.getType() == BrowseSection.TYPE_MULTI_GRID && mCurrentSection.getId() == MediaGroup.TYPE_CHANNEL_UPLOADS;
    }

    public boolean isSettingsSection() {
        return isSection(MediaGroup.TYPE_SETTINGS);
    }

    public boolean isPlaylistsSection() {
        return isSection(MediaGroup.TYPE_USER_PLAYLISTS);
    }

    public boolean isHomeSection() {
        return isSection(MediaGroup.TYPE_HOME);
    }

    public boolean isHistorySection() {
        return isSection(MediaGroup.TYPE_HISTORY);
    }

    public boolean isSubscriptionsSection() {
        return isSection(MediaGroup.TYPE_SUBSCRIPTIONS);
    }
    
    public boolean isPlaybackQueueSection() {
        return isSection(MediaGroup.TYPE_PLAYBACK_QUEUE);
    }

    public boolean isPinnedSection() {
        return mCurrentSection != null && isPinnedId(mCurrentSection.getId());
    }

    private boolean isPinnedId(int id) {
        return id > 100;
    }

    private boolean isSection(int sectionId) {
        return mCurrentSection != null && mCurrentSection.getId() == sectionId;
    }

    private int mReturnSectionIdFromSettings = -1;

    public void selectSection(int sectionId) {
        if (sectionId == MediaGroup.TYPE_SETTINGS
                && mCurrentSection != null
                && mCurrentSection.getId() != MediaGroup.TYPE_SETTINGS) {
            mReturnSectionIdFromSettings = mCurrentSection.getId();
        } else if (sectionId != MediaGroup.TYPE_SETTINGS) {
            mReturnSectionIdFromSettings = -1;
        }

        getViewManager().startView(BrowseView.class); // focus view

        if (getContext() != null && CardStyleData.instance(getContext()).isCompactNavigationEnabled()) {
            int hubId = findHubForSubSection(sectionId);
            if (hubId == BrowseSection.ID_DISCOVER) {
                CardStyleData.instance(getContext()).setLastDiscoverTabId(sectionId);
            } else if (hubId == BrowseSection.ID_LIBRARY) {
                CardStyleData.instance(getContext()).setLastLibraryTabId(sectionId);
            }
            if (hubId != -1 && mExpandedGroupId != hubId) {
                mExpandedGroupId = hubId;
                syncAccordionGroupTypes();
                if (getView() != null) {
                    initPinnedData();
                    refreshSections();
                }
            }
        }

        if (getView() == null) {
            mBootstrapSectionId = sectionId;
            return;
        }

        int sectionIndex = findSectionIndex(sectionId);

        if (sectionIndex == -1) {
            enableSection(sectionId, true);
            sectionIndex = findSectionIndex(sectionId);
            getSidebarService().enableSection(sectionId, false); // enable temporally (till restart)
        }

        if (sectionIndex != -1) {
            getView().selectSection(sectionIndex, true);
        }
    }

    /**
     * When the user presses Back while viewing Settings, return straight to the section they came
     * from instead of opening the left navigation bar with Settings highlighted.
     */
    public boolean returnFromSettingsIfActive() {
        if (mCurrentSection == null || mCurrentSection.getId() != MediaGroup.TYPE_SETTINGS) {
            return false;
        }
        int targetSectionId = mReturnSectionIdFromSettings != -1
                ? mReturnSectionIdFromSettings
                : MediaGroup.TYPE_HOME;
        mReturnSectionIdFromSettings = -1;
        selectSection(targetSectionId);
        return true;
    }

    public boolean inForeground() {
        return getViewManager().getTopView() == BrowseView.class;
    }

    private boolean isGridSection() {
        return mCurrentSection != null && mCurrentSection.getType() != BrowseSection.TYPE_ROW;
    }

    @Override
    public void onAccountChanged(Account account) {
        Log.d(TAG, "On account changed");

        PlaylistState.clear();
        invalidateBackSnapshot();

        if (getView() == null) {
            return;
        }

        initSectionMappings();
        updateChannelSorting();
        updatePlaylistsStyle();
        updateSections();
    }

    public Video getCurrentVideo() {
        return mCurrentVideo;
    }

    private void initPasswordSection() {
        AccountsData accountsData = AccountsData.instance(getContext());
        if (accountsData.getAccountPassword() == null || accountsData.isPasswordAccepted()) {
            return;
        }

        mSections.clear();
        appendToSections(getContext().getString(R.string.header_notifications), R.drawable.icon_notification, new PasswordError(getContext()));
    }

    private void createPinnedMapping(Video item) {
        if (enableRows(item)) {
            mRowMapping.put(item.getId(), createPinnedRowAction(item));
        } else {
            mGridMapping.put(item.getId(), createPinnedGridAction(item));
        }
    }

    private BrowseSection createPinnedSection(Video item) {
        return new BrowseSection(
                item.getId(), item.getTitle(), enableRows(item) ? BrowseSection.TYPE_ROW : BrowseSection.TYPE_GRID, R.drawable.icon_pin, item.getCardImageUrl(), false, item);
    }

    private boolean enableRows(Video item) {
        return getMainUIData().isPinnedChannelRowsEnabled() && item.hasChannel() && !item.isPlaylistAsChannel();
    }

    private void handleLoadError(Throwable error) {
        if (getView() == null) {
            return;
        }

        getView().showProgressBar(false);

        if (getView().isEmpty() || error != null) {
            ErrorFragmentData errorFragmentData;
            if (error != null && !Helpers.containsAny(error.getMessage(), RxHelper.NULL_RESULT)) {
                errorFragmentData = new CategoryEmptyError(getContext(), error);
            } else if (getSignInService().isSigned()) {
                errorFragmentData = new CategoryEmptyError(getContext(), null);
            } else {
                errorFragmentData = new SignInError(getContext());
            }

            getView().showError(errorFragmentData);

            if (Utils.fixRetrofitErrors(getContext(), error)) {
                return;
            }

            Utils.postDelayed(mRefreshSection, 30_000);
        }
    }

    private void appendLocalHistory(VideoGroup videoGroup) {
        if (!isHistorySection()) {
            return;
        }

        VideoStateService stateService = VideoStateService.instance(getContext());

        if (stateService.isEmpty() || (!stateService.isHistoryBroken() && !videoGroup.isEmpty())) {
            return;
        }

        Video lastHistoryItem = videoGroup.isEmpty() ? null : videoGroup.get(0);
        State lastState = stateService.getLastState();

        if (lastState == null || Helpers.equals(lastHistoryItem, lastState.video)) {
            return;
        }

        for (State state : stateService.getStates()) {
            if (lastHistoryItem == null || state.timestamp > stateService.getSessionStartTimeMs()) {
                videoGroup.add(0, state.video);
            }
        }
    }
}
