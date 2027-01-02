package app.magora.smartyoutubetv2.common.app.models.playback.controllers;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import app.magora.mediaserviceinterfaces.MediaItemService;
import app.magora.mediaserviceinterfaces.ServiceManager;
import app.magora.mediaserviceinterfaces.data.MediaItemMetadata;
import app.magora.mediaserviceinterfaces.data.SponsorSegment;
import app.magora.sharedutils.helpers.Helpers;
import app.magora.sharedutils.helpers.MessageHelpers;
import app.magora.sharedutils.mylogger.Log;
import app.magora.smartyoutubetv2.common.R;
import app.magora.smartyoutubetv2.common.app.models.data.Video;
import app.magora.smartyoutubetv2.common.app.models.playback.BasePlayerController;
import app.magora.smartyoutubetv2.common.app.models.playback.manager.PlayerUI;
import app.magora.smartyoutubetv2.common.app.models.playback.ui.OptionItem;
import app.magora.smartyoutubetv2.common.app.models.playback.ui.SeekBarSegment;
import app.magora.smartyoutubetv2.common.app.models.playback.ui.UiOptionItem;
import app.magora.smartyoutubetv2.common.app.presenters.AppDialogPresenter;
import app.magora.smartyoutubetv2.common.app.presenters.settings.SponsorBlockSettingsPresenter;
import app.magora.smartyoutubetv2.common.misc.SponsorBlockSubmitter;
import app.magora.smartyoutubetv2.common.prefs.ChannelRulesData;
import app.magora.smartyoutubetv2.common.prefs.SponsorBlockData;
import app.magora.sharedutils.rx.RxHelper;
import app.magora.smartyoutubetv2.common.utils.Utils;
import app.magora.youtubeapi.service.YouTubeServiceManager;
import io.reactivex.Observable;
import io.reactivex.disposables.Disposable;

import java.util.ArrayList;
import java.util.List;

public class SponsorBlockController extends BasePlayerController {
    private static final String TAG = SponsorBlockController.class.getSimpleName();
    private static final long MIN_WAIT_MS = 200;
    private static final long MAX_WAIT_MS = 60_000;
    private static final long ACTIVE_POLL_MS = 1_000;
    private static final int CONTENT_BLOCK_ID = 144;
    private MediaItemService mMediaItemService;
    private List<SponsorSegment> mOriginalSegments;
    private List<SponsorSegment> mActiveSegments;
    private app.magora.smartyoutubetv2.common.misc.SegmentIndex mSegmentIndex;
    private long mLastSkipPosMs;
    private long mLastPreStagedEndMs = -1L;
    private boolean mSkipExclude;
    private Disposable mSegmentsAction;
    private Observable<List<SponsorSegment>> mCachedSegmentsAction;
    private String mVideoId;
    // #6048: In-player 3-step SponsorBlock submission & quick upvote/downvote state.
    private long mPendingStartMs = -1L;
    private String mLastSkippedSegmentUuid;
    private final Runnable mSegmentCheck = this::checkSegmentsAndReschedule;

    public static class SegmentAction {
        public String segmentCategory;
        public int actionType;

        public static SegmentAction from(String spec) {
            if (spec == null) {
                return null;
            }

            String[] split = spec.split(",");

            if (split.length != 2) {
                return null;
            }

            String name = Helpers.parseStr(split[0]);
            int action = Helpers.parseInt(split[1]);

            return from(name, action);
        }

        public static SegmentAction from(String name, int action) {
            SegmentAction blockedSegment = new SegmentAction();
            blockedSegment.segmentCategory = name;
            blockedSegment.actionType = action;

            return blockedSegment;
        }

        @NonNull
        @Override
        public String toString() {
            return String.format("%s,%s", segmentCategory, actionType);
        }
    }

    @Override
    public void onInit() {
        ServiceManager service = YouTubeServiceManager.instance();
        mMediaItemService = service.getMediaItemService();
    }

    @Override
    public void onNewVideo(Video item) {
        mSkipExclude = false;
        if (getPlayer() != null) {
            getPlayer().setSeekBarSegments(null); // reset colors
        }
    }

    @Override
    public void onVideoLoaded(Video item) {
        disposeActions();

        if (getPlayer() == null) {
            return;
        }

        boolean enabled = getSponsorBlockData().isSponsorBlockEnabled() && checkVideo(item) && !isChannelExcluded(item.channelId);
        getPlayer().setButtonState(R.id.action_content_block, enabled ? PlayerUI.BUTTON_ON : PlayerUI.BUTTON_OFF);

        if (enabled) {
            updateSponsorSegmentsAndWatch(item);
        }
    }

    @Override
    public void onMetadata(MediaItemMetadata metadata) {
        // Disable sponsor for the live streams.
        // Fix when using remote control.
        if (!getSponsorBlockData().isSponsorBlockEnabled() || !checkVideo(getVideo())) {
            disposeActions();
        } else if (isChannelExcluded(metadata.getChannelId())) { // got channel id. check the exclusions
            if (getPlayer() != null) {
                getPlayer().setButtonState(R.id.action_content_block, PlayerUI.BUTTON_OFF);
            }
            disposeActions();
        }
    }

    @Override
    public void onPlay() {
        scheduleNextSegmentCheck();
    }

    @Override
    public void onPause() {
        Utils.removeCallbacks(mSegmentCheck);
    }

    @Override
    public void onSeekEnd() {
        scheduleNextSegmentCheck();
    }

    @Override
    public void onSpeedChanged(float speed) {
        scheduleNextSegmentCheck();
    }

    @Override
    public void onPlayEnd() {
        Utils.removeCallbacks(mSegmentCheck);
    }

    @Override
    public void onEngineReleased() {
        disposeActions();
    }

    @Override
    public void onButtonClicked(int buttonId, int buttonState) {
        if (getPlayer() == null) {
            return;
        }

        if (buttonId == R.id.action_content_block) {
            List<SponsorSegment> foundSegments = findMatchedSegments(getPlayer().getPositionMs(), mOriginalSegments, true);

            if (foundSegments != null) {
                SponsorSegment lastSegment = foundSegments.get(foundSegments.size() - 1);
        if (lastSegment.getUuid() != null && !lastSegment.getUuid().isEmpty()) {
            mLastSkippedSegmentUuid = lastSegment.getUuid();
        }
                setPositionMs(lastSegment.getEndMs());
            } else {
                Video video = getVideo();
                String channelId = video != null ? video.channelId : null;

                getSponsorBlockData().setSponsorBlockEnabled(buttonState != PlayerUI.BUTTON_ON);
                getSponsorBlockData().stopExcludingChannel(channelId);
                onVideoLoaded(video);
            }
        }
    }

    @Override
    public void onButtonLongClicked(int buttonId, int buttonState) {
        if (buttonId == R.id.action_content_block) {
            showSponsorBlockActionDialog();
        }
    }

    /**
     * #6048: In-player 3-step SponsorBlock segment submission (Mark Start -> Mark End -> Category)
     * plus 1-click Upvote/Downvote on the last skipped segment and quick access to settings.
     */
    private void showSponsorBlockActionDialog() {
        if (getContext() == null || getPlayer() == null) {
            return;
        }
        AppDialogPresenter dialog = AppDialogPresenter.instance(getContext());
        List<OptionItem> options = new ArrayList<>();

        long curPosMs = Math.max(0L, getPlayer().getPositionMs());
        if (mPendingStartMs < 0L) {
            options.add(UiOptionItem.from(
                    getContext().getString(R.string.sb_mark_start) + " (" + (curPosMs / 1000L) + "s)",
                    opt -> {
                        mPendingStartMs = curPosMs;
                        dialog.closeDialog();
                        MessageHelpers.showMessage(getContext(),
                                getContext().getString(R.string.sb_mark_start) + ": " + (mPendingStartMs / 1000L) + "s");
                    }));
        } else {
            final long startMs = mPendingStartMs;
            final long endMs = Math.max(startMs + 1000L, curPosMs);
            options.add(UiOptionItem.from(
                    getContext().getString(R.string.sb_mark_end_submit)
                            + " (" + (startMs / 1000L) + "s -> " + (endMs / 1000L) + "s)",
                    opt -> {
                        dialog.closeDialog();
                        showSubmitCategoryPicker(startMs, endMs);
                    }));
            options.add(UiOptionItem.from(
                    getContext().getString(R.string.sb_mark_start) + " (Reset)",
                    opt -> {
                        mPendingStartMs = -1L;
                        dialog.closeDialog();
                    }));
        }

        if (mLastSkippedSegmentUuid != null && !mLastSkippedSegmentUuid.isEmpty()) {
            final String uuid = mLastSkippedSegmentUuid;
            options.add(UiOptionItem.from(getContext().getString(R.string.sb_upvote_last), opt -> {
                dialog.closeDialog();
                SponsorBlockSubmitter.voteSegmentAsync(getContext(), uuid, 1,
                        (ok, msg) -> Utils.post(() -> MessageHelpers.showMessage(getContext(), msg)));
            }));
            options.add(UiOptionItem.from(getContext().getString(R.string.sb_downvote_last), opt -> {
                dialog.closeDialog();
                SponsorBlockSubmitter.voteSegmentAsync(getContext(), uuid, 0,
                        (ok, msg) -> Utils.post(() -> MessageHelpers.showMessage(getContext(), msg)));
            }));
        }

        options.add(UiOptionItem.from(getContext().getString(R.string.content_block_provider), opt -> {
            dialog.closeDialog();
            SponsorBlockSettingsPresenter.instance(getContext()).show(() -> {
                if (getPlayer() != null) {
                    onVideoLoaded(getVideo());
                }
            });
        }));

        dialog.appendStringsCategory(getContext().getString(R.string.content_block_provider), options);
        dialog.showDialog(getContext().getString(R.string.content_block_provider));
    }

    private void showSubmitCategoryPicker(long startMs, long endMs) {
        if (getContext() == null || getPlayer() == null || getVideo() == null) {
            return;
        }
        final String videoId = getVideo().videoId;
        final long durationMs = Math.max(endMs, getPlayer().getDurationMs());
        AppDialogPresenter catDialog = AppDialogPresenter.instance(getContext());
        List<OptionItem> cats = new ArrayList<>();
        String[][] pairs = {
                {SponsorSegment.CATEGORY_SPONSOR, getContext().getString(R.string.content_block_sponsor)},
                {SponsorSegment.CATEGORY_INTRO, getContext().getString(R.string.content_block_intro)},
                {SponsorSegment.CATEGORY_OUTRO, getContext().getString(R.string.content_block_outro)},
                {SponsorSegment.CATEGORY_SELF_PROMO, getContext().getString(R.string.content_block_self_promo)},
                {SponsorSegment.CATEGORY_INTERACTION, getContext().getString(R.string.content_block_interaction)},
                {SponsorSegment.CATEGORY_MUSIC_OFF_TOPIC, getContext().getString(R.string.content_block_music_off_topic)}
        };
        for (String[] p : pairs) {
            final String catKey = p[0];
            cats.add(UiOptionItem.from(p[1], opt -> {
                mPendingStartMs = -1L;
                catDialog.closeDialog();
                SponsorBlockSubmitter.submitSegmentAsync(getContext(), videoId, startMs, endMs, catKey, durationMs,
                        (ok, msg) -> Utils.post(() -> MessageHelpers.showMessage(getContext(), msg)));
            }));
        }
        catDialog.appendStringsCategory(getContext().getString(R.string.sb_choose_category), cats);
        catDialog.showDialog(getContext().getString(R.string.sb_choose_category));
    }

    private boolean checkVideo(Video video) {
        //return video != null && !video.isLive && !video.isUpcoming;
        return video != null;
    }

    private void updateSponsorSegmentsAndWatch(Video item) {
        if (item == null || item.videoId == null || item.isLive || getSponsorBlockData().getEnabledCategories().isEmpty()) {
            mActiveSegments = mOriginalSegments = null;
            mCachedSegmentsAction = null;
            return;
        }

        if (!Helpers.equals(mVideoId, item.videoId) || mCachedSegmentsAction == null) {
            mPendingStartMs = -1L;
            mLastSkippedSegmentUuid = null;
            // NOTE: SponsorBlock (when happened java.net.SocketTimeoutException) could block whole application with Schedulers.io()
            // Because Schedulers.io() reuses blocked threads in RxJava 2: https://github.com/ReactiveX/RxJava/issues/6542
            mCachedSegmentsAction = mMediaItemService.getSponsorSegmentsObserve(item.videoId, getSponsorBlockData().getEnabledCategories())
                    .cache();
            mVideoId = item.videoId;
        }

        mSegmentsAction = mCachedSegmentsAction
                .subscribe(
                        this::startSponsorWatcher,
                        error -> Log.d(TAG, "It's ok. Nothing to block in this video. Error msg: %s", error.getMessage())
                );
    }

    private void startSponsorWatcher(List<SponsorSegment> segments) {
        if (getPlayer() == null || segments == null || segments.isEmpty()) {
            mActiveSegments = mOriginalSegments = null;
            return;
        }

        mOriginalSegments = segments;

        mActiveSegments = new ArrayList<>(segments);
        mSegmentIndex = app.magora.smartyoutubetv2.common.misc.SegmentIndex.fromSponsorSegments(mActiveSegments);

        if (getSponsorBlockData().isColorMarkersEnabled()) {
            getPlayer().setSeekBarSegments(toSeekBarSegments(segments));
        }
        if (getSponsorBlockData().isActionsEnabled()) {
            checkSegmentsAndReschedule();
        }
    }

    private void disposeActions() {
        RxHelper.disposeActions(mSegmentsAction);
        Utils.removeCallbacks(mSegmentCheck);

        // Note, removes all segments at once
        //getPlayer().setSeekBarSegments(null); // reset colors

        // Reset previously found segment (fix no dialog popup)
        mLastSkipPosMs = 0;
        mLastPreStagedEndMs = -1L;
    }

    /**
     * Phase-locked one-shot scheduler: evaluates active segments and schedules a single wakeup
     * directly for the earliest upcoming segment boundary instead of polling every 1,000ms forever.
     * Fires 0 times while paused or after all segments have passed.
     */
    private void checkSegmentsAndReschedule() {
        Utils.removeCallbacks(mSegmentCheck);

        if (getPlayer() == null || mActiveSegments == null || mActiveSegments.isEmpty() || getVideo() == null || !Helpers.equals(mVideoId, getVideo().videoId)) {
            disposeActions();
            return;
        }

        // Fix looping messages at the end of the video (playback mode: pause at the end of the video)
        if (!getPlayer().isPlaying()) {
            return;
        }

        long positionMs = getPlayer().getPositionMs();

        List<SponsorSegment> foundSegments = findMatchedSegments(positionMs, mActiveSegments, false);

        applyActions(foundSegments);

        // Skip each segment only once
        if (foundSegments != null && getSponsorBlockData().isDontSkipSegmentAgainEnabled()) {
            mActiveSegments.removeAll(foundSegments);
            mSegmentIndex = app.magora.smartyoutubetv2.common.misc.SegmentIndex.fromSponsorSegments(mActiveSegments);
        }

        scheduleNextSegmentCheck();
    }

    private void scheduleNextSegmentCheck() {
        Utils.removeCallbacks(mSegmentCheck);

        if (getPlayer() == null || !getPlayer().isPlaying() || !getSponsorBlockData().isActionsEnabled()
                || mActiveSegments == null || mActiveSegments.isEmpty()
                || getVideo() == null || !Helpers.equals(mVideoId, getVideo().videoId)) {
            return;
        }

        long positionMs = getPlayer().getPositionMs();
        long nextDelayMediaMs = Long.MAX_VALUE;
        long nextUpcomingEndMs = -1L;
        boolean insideSegment = false;

        app.magora.smartyoutubetv2.common.misc.SegmentIndex index = mSegmentIndex;
        if (index != null && index.size() > 0) {
            if (index.findContaining(positionMs) >= 0) {
                insideSegment = true;
            } else {
                int nextIdx = index.findNextStartAfter(positionMs);
                if (nextIdx >= 0) {
                    nextDelayMediaMs = index.getStartMs(nextIdx) - positionMs;
                    nextUpcomingEndMs = index.getEndMs(nextIdx);
                }
            }
        } else {
            for (int i = 0, n = mActiveSegments.size(); i < n; i++) {
                SponsorSegment seg = mActiveSegments.get(i);
                long startMs = seg.getStartMs();
                long endMs = seg.getEndMs();
                if (positionMs >= startMs && positionMs <= endMs) {
                    insideSegment = true;
                    break;
                }
                if (startMs > positionMs) {
                    long delta = startMs - positionMs;
                    if (delta < nextDelayMediaMs) {
                        nextDelayMediaMs = delta;
                        nextUpcomingEndMs = endMs;
                    }
                }
            }
        }

        if (!insideSegment && nextDelayMediaMs == Long.MAX_VALUE) {
            return; // All remaining segments are behind current playback position
        }

        long wallDelayMs;
        if (insideSegment) {
            wallDelayMs = ACTIVE_POLL_MS;
        } else {
            float speed = Math.max(0.25f, getPlayer().getSpeed());
            long preSkipLeadMs = computeAdaptivePreSkipLeadMs(
                    com.google.android.exoplayer2.ext.okhttp.HedgedSabrTransport.getEmaTtfbMs());
            if (nextUpcomingEndMs >= 0L && nextDelayMediaMs <= preSkipLeadMs && nextDelayMediaMs > 300L) {
                long targetEndMs = index != null
                        ? index.coalesceAdjacentEndMs(nextUpcomingEndMs, 1_500L)
                        : coalesceAdjacentEndMs(nextUpcomingEndMs, mActiveSegments);
                if (targetEndMs != mLastPreStagedEndMs
                        && targetEndMs > getPlayer().getBufferedPositionMs() + 500L) {
                    mLastPreStagedEndMs = targetEndMs;
                    com.google.android.exoplayer2.source.sabr.SabrPreStageHelper.PreStageRequest req =
                            com.google.android.exoplayer2.source.sabr.SabrMuxedMediaPeriod
                                    .buildActivePostSkipRequest(mVideoId, targetEndMs);
                    if (req != null) {
                        app.magora.smartyoutubetv2.common.misc.NextVideoPreStager
                                .preStageSabrPostAsync(req.url, req.body, req.cacheKey);
                    }
                }
            }
            // Pre-skip 180ms early so auto-skip jumps right before the sponsor frame decodes/renders.
            long leadAdjustedMs = Math.max(0L, nextDelayMediaMs - 180L);
            // If we are still ahead of the RTT-adaptive pre-stage window, wake up once at its entry.
            if (nextDelayMediaMs > preSkipLeadMs && (nextDelayMediaMs - preSkipLeadMs) < leadAdjustedMs) {
                leadAdjustedMs = nextDelayMediaMs - preSkipLeadMs;
            }
            long scaledMs = (long) (leadAdjustedMs / speed);
            wallDelayMs = Math.max(MIN_WAIT_MS, Math.min(scaledMs, MAX_WAIT_MS));
        }

        Utils.postDelayed(mSegmentCheck, wallDelayMs);
    }

    /**
     * RTT-adaptive lead time for post-skip SABR pre-staging: {@code clamp(3 * emaTtfbMs + 600, 1800, 4500)}.
     */
    public static long computeAdaptivePreSkipLeadMs(long emaTtfbMs) {
        long clampedTtfb = emaTtfbMs < 0L ? 0L : emaTtfbMs;
        long raw = clampedTtfb * 3L + 600L;
        long lo = raw < 1_800L ? 1_800L : raw;
        return lo > 4_500L ? 4_500L : lo;
    }

    /**
     * Zero-Stall SponsorBlock Interval Coalescing: merges chained auto-skip segments separated by <= 1.5s
     * into a single jump so back-to-back Sponsor + Self-Promo never triggers two separate seeks/stutters.
     */
    public static long coalesceAdjacentEndMs(long endMs, List<SponsorSegment> segments) {
        if (segments == null || segments.isEmpty()) {
            return endMs;
        }
        long mergedEnd = endMs;
        boolean extended;
        do {
            extended = false;
            for (int i = 0, n = segments.size(); i < n; i++) {
                SponsorSegment s = segments.get(i);
                if (s != null && s.getStartMs() <= mergedEnd + 1_500L && s.getEndMs() > mergedEnd) {
                    mergedEnd = s.getEndMs();
                    extended = true;
                }
            }
        } while (extended);
        return mergedEnd;
    }

    private boolean isPositionInsideSegment(long positionMs, SponsorSegment segment, boolean fullMatch) {
        // NOTE: in case of using Player.setSeekParameters (inaccurate seeking) increase sponsor segment window
        // int seekShift = 1_000;
        // return positionMs >= (segment.getStartMs() - seekShift) && positionMs <= (segment.getEndMs() + seekShift);

        if (fullMatch) {
            return positionMs >= segment.getStartMs() && positionMs <= segment.getEndMs();
        } else {
            long windowSizeMs = (long) (2_000 * getPlayer().getSpeed());
            return positionMs >= segment.getStartMs() && positionMs <= Math.min(segment.getStartMs() + windowSizeMs, segment.getEndMs());
        }
    }

    private void simpleSkip(long skipPosMs) {
        long targetMs = coalesceAdjacentEndMs(skipPosMs, mActiveSegments);
        if (mLastSkipPosMs == targetMs) {
            return;
        }

        setPositionMs(targetMs);
        closeTransparentDialog();
    }

    private void messageSkip(long skipPosMs, String category) {
        long targetMs = coalesceAdjacentEndMs(skipPosMs, mActiveSegments);
        if (mLastSkipPosMs == targetMs) {
            return;
        }

        MessageHelpers.showMessage(getContext(),
                String.format("%s: %s", getContext().getString(R.string.content_block_provider), getContext().getString(R.string.msg_skipping_segment, category)));
        setPositionMs(targetMs);
        closeTransparentDialog();
    }

    private void confirmSkip(long skipPosMs, String category) {
        if (mLastSkipPosMs == skipPosMs) {
            return;
        }

        AppDialogPresenter dialogPresenter = AppDialogPresenter.instance(getContext());

        if (dialogPresenter.isDialogShown() || getPlayer().isSuggestionsShown()) {
            // Another dialog is opened. Don't distract a user.
            return;
        }

        getPlayer().showControls(false);

        OptionItem acceptOption = UiOptionItem.from(
                getContext().getString(R.string.confirm_segment_skip, category),
                option -> {
                    // return to previous dialog or close if no other dialogs in stack
                    dialogPresenter.goBack();
                    setPositionMs(skipPosMs);
                }
        );

        dialogPresenter.appendSingleButton(acceptOption);
        dialogPresenter.setCloseTimeoutMs((long) ((skipPosMs - getPlayer().getPositionMs()) * getPlayer().getSpeed()));

        dialogPresenter.enableTransparent(true);
        dialogPresenter.enableOverlay(true);
        dialogPresenter.enableExpandable(false);
        dialogPresenter.setId(CONTENT_BLOCK_ID);
        dialogPresenter.showDialog(getContext().getString(R.string.content_block_provider));
    }

    private List<SeekBarSegment> toSeekBarSegments(List<SponsorSegment> segments) {
        if (segments == null) {
            return null;
        }

        List<SeekBarSegment> result = new ArrayList<>();

        for (SponsorSegment sponsorSegment : segments) {
            if (!getSponsorBlockData().isColorMarkerEnabled(sponsorSegment.getCategory())) {
                continue;
            }

            SeekBarSegment seekBarSegment = new SeekBarSegment();
            float startRatio = (float) sponsorSegment.getStartMs() / getPlayer().getDurationMs(); // Range: [0, 1]
            float endRatio = (float) sponsorSegment.getEndMs() / getPlayer().getDurationMs(); // Range: [0, 1]
            seekBarSegment.startProgress = startRatio;
            seekBarSegment.endProgress = endRatio;
            seekBarSegment.color = ContextCompat.getColor(getContext(), getSponsorBlockData().getColorRes(sponsorSegment.getCategory()));
            result.add(seekBarSegment);
        }

        return result;
    }

    /**
     * Sponsor block fix. Position may exceed real media length.
     */
    private void setPositionMs(long positionMs) {
        long durationMs = getPlayer().getDurationMs();

        // Sponsor block fix. Position may exceed real media length.
        getPlayer().setPositionMs(Math.min(positionMs, durationMs));
    }

    /**
     * @param fullMatch Match only the beginning or the full segment length
     */
    private List<SponsorSegment> findMatchedSegments(long positionMs, List<SponsorSegment> segments, boolean fullMatch) {
        if (segments == null) {
            return null;
        }

        List<SponsorSegment> foundSegment = null;

        for (SponsorSegment segment : segments) {
            int action = getSponsorBlockData().getAction(segment.getCategory());
            boolean isSkipAction = action == SponsorBlockData.ACTION_SKIP_ONLY ||
                    action == SponsorBlockData.ACTION_SKIP_WITH_TOAST;
            if (foundSegment == null) {
                if (isPositionInsideSegment(positionMs, segment, fullMatch)) {
                    foundSegment = new ArrayList<>();
                    foundSegment.add(segment);

                    // Action grouping aren't supported for dialogs
                    if (!isSkipAction) {
                        break;
                    }
                }
            } else {
                SponsorSegment lastSegment = foundSegment.get(foundSegment.size() - 1);
                if (isSkipAction && isPositionInsideSegment(lastSegment.getEndMs() + 3_000, segment, fullMatch)) {
                    foundSegment.add(segment);
                }
            }
        }

        return foundSegment;
    }

    private void applyActions(List<SponsorSegment> foundSegments) {
        if (getPlayer() == null || foundSegments == null) {
            mLastSkipPosMs = 0;
            return;
        }

        SponsorSegment lastSegment = foundSegments.get(foundSegments.size() - 1);
        if (lastSegment.getUuid() != null && !lastSegment.getUuid().isEmpty()) {
            mLastSkippedSegmentUuid = lastSegment.getUuid();
        }

        Integer resId = getSponsorBlockData().getLocalizedRes(lastSegment.getCategory());
        String skipMessage = resId != null ? getContext().getString(resId) : lastSegment.getCategory();

        int type = getSponsorBlockData().getAction(lastSegment.getCategory());

        long skipPosMs = lastSegment.getEndMs();
        // Fix infinite skip loop by ignoring short segments. TextureView has a seek bug.
        long skipDurationMs = Math.min(skipPosMs, getPlayer().getDurationMs()) - getPlayer().getPositionMs();
        boolean isDurationIgnored = (skipDurationMs < 10_000 && getPlayerTweaksData().isTextureViewEnabled())
                || (skipDurationMs < getSponsorBlockData().getIgnoredDurationMs());

        if (!isDurationIgnored) {
            if (type == SponsorBlockData.ACTION_SKIP_ONLY || getPlayer().isInPIPMode() || Utils.isScreenOff(getContext()) || isEmbedPlayer()) {
                simpleSkip(skipPosMs);
            } else if (type == SponsorBlockData.ACTION_SKIP_WITH_TOAST) {
                messageSkip(skipPosMs, skipMessage);
            } else if (type == SponsorBlockData.ACTION_SHOW_DIALOG) {
                confirmSkip(skipPosMs, skipMessage);
            }
        }

        mLastSkipPosMs = skipPosMs;
    }

    private void closeTransparentDialog() {
        AppDialogPresenter dialogPresenter = AppDialogPresenter.instance(getContext());

        if (dialogPresenter.isDialogShown() && dialogPresenter.getId() == CONTENT_BLOCK_ID) {
            dialogPresenter.closeDialog();
        }
    }

    private boolean isChannelExcluded(String channelId) {
        return !mSkipExclude && (getSponsorBlockData().isChannelExcluded(channelId)
                || ChannelRulesData.instance(getContext()).isSponsorBlockWhitelisted(channelId));
    }
}
