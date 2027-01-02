package app.magora.smartyoutubetv2.common.app.presenters.settings;

import android.content.Context;
import android.os.Build.VERSION;

import app.magora.sharedutils.helpers.MessageHelpers;
import app.magora.smartyoutubetv2.common.R;
import app.magora.smartyoutubetv2.common.app.models.playback.ui.OptionItem;
import app.magora.smartyoutubetv2.common.app.models.playback.ui.UiOptionItem;
import app.magora.smartyoutubetv2.common.app.presenters.AppDialogPresenter;
import app.magora.smartyoutubetv2.common.app.presenters.base.BasePresenter;
import app.magora.smartyoutubetv2.common.misc.AudioDeviceSyncManager;
import app.magora.smartyoutubetv2.common.prefs.FeedHygieneData;
import app.magora.smartyoutubetv2.common.prefs.PlayerTweaksData;
import app.magora.smartyoutubetv2.common.prefs.SponsorBlockData;

import java.util.ArrayList;
import java.util.List;

/**
 * 1-Press Living-Room Quick Toggles Control Center.
 * Surfaces the highest-frequency audio, video, and feed-hygiene switches in a single compact drawer.
 */
public final class QuickTogglesPresenter extends BasePresenter<Void> {
    private QuickTogglesPresenter(Context context) {
        super(context);
    }

    public static QuickTogglesPresenter instance(Context context) {
        return new QuickTogglesPresenter(context);
    }

    public void show() {
        Context ctx = getContext();
        if (ctx == null) {
            return;
        }
        AppDialogPresenter dialog = AppDialogPresenter.instance(ctx);
        PlayerTweaksData tweaks = PlayerTweaksData.instance(ctx);
        FeedHygieneData hygiene = FeedHygieneData.instance(ctx);
        SponsorBlockData sb = SponsorBlockData.instance(ctx);

        List<OptionItem> toggles = new ArrayList<>(10);
        toggles.add(UiOptionItem.from(ctx.getString(R.string.player_audio_only_mode),
                o -> tweaks.setAudioOnlyModeEnabled(o.isSelected()),
                tweaks.isAudioOnlyModeEnabled()));
        toggles.add(UiOptionItem.from(ctx.getString(R.string.player_night_mode_audio),
                o -> tweaks.setNightModeAudioEnabled(o.isSelected()),
                tweaks.isNightModeAudioEnabled()));
        toggles.add(UiOptionItem.from(ctx.getString(R.string.player_loudness_norm_title),
                o -> tweaks.setLoudnessNormEnabled(o.isSelected()),
                tweaks.isLoudnessNormEnabled()));
        toggles.add(UiOptionItem.from(ctx.getString(R.string.player_silence_accelerator_title),
                o -> tweaks.setSilenceAcceleratorEnabled(o.isSelected()),
                tweaks.isSilenceAcceleratorEnabled()));
        toggles.add(UiOptionItem.from(ctx.getString(R.string.ui_ambient_focus_glow_title),
                o -> tweaks.setAmbientFocusGlowEnabled(o.isSelected()),
                tweaks.isAmbientFocusGlowEnabled()));
        toggles.add(UiOptionItem.from(ctx.getString(R.string.content_block_provider),
                o -> sb.setSponsorBlockEnabled(o.isSelected()),
                sb.isSponsorBlockEnabled()));
        toggles.add(UiOptionItem.from(ctx.getString(R.string.player_frame_step_paused),
                o -> tweaks.setFrameStepWhenPausedEnabled(o.isSelected()),
                tweaks.isFrameStepWhenPausedEnabled()));
        toggles.add(UiOptionItem.from(ctx.getString(R.string.player_autoplay_music_only),
                o -> tweaks.setAutoplayMusicOnlyEnabled(o.isSelected()),
                tweaks.isAutoplayMusicOnlyEnabled()));
        toggles.add(UiOptionItem.from(ctx.getString(R.string.player_block_ai_video_variants),
                o -> tweaks.setBlockAiVideoVariantsEnabled(o.isSelected()),
                tweaks.isBlockAiVideoVariantsEnabled()));
        toggles.add(UiOptionItem.from(ctx.getString(R.string.feed_hygiene_hide_shorts_everywhere),
                o -> hygiene.setHideShortsEverywhereEnabled(o.isSelected()),
                hygiene.isHideShortsEverywhereEnabled()));
        toggles.add(UiOptionItem.from(ctx.getString(R.string.feed_hygiene_hide_ai_labeled),
                o -> hygiene.setHideAiLabeledEnabled(o.isSelected()),
                hygiene.isHideAiLabeledEnabled()));
        toggles.add(UiOptionItem.from(ctx.getString(R.string.feed_hygiene_hide_old_30d),
                o -> hygiene.setMaxAgeDays(o.isSelected() ? 30 : 0),
                hygiene.getMaxAgeDays() > 0));
        if (VERSION.SDK_INT >= 23) {
            AudioDeviceSyncManager sync = AudioDeviceSyncManager.instance(ctx);
            toggles.add(UiOptionItem.from(ctx.getString(R.string.player_auto_device_audio_sync),
                    o -> sync.setEnabled(o.isSelected()),
                    sync.isEnabled()));
        }

        dialog.appendCheckedCategory(ctx.getString(R.string.quick_toggles_title), toggles);

        // 1-press Jump to "Most Replayed" Peak when playing a video with heatmap data
        app.magora.smartyoutubetv2.common.app.presenters.PlaybackPresenter pp =
                app.magora.smartyoutubetv2.common.app.presenters.PlaybackPresenter.instance(ctx);
        float[] curHeatmap = app.magora.smartyoutubetv2.common.misc.NextVideoPreStager.getCurrentHeatmap();
        if (pp.getPlayer() != null && curHeatmap != null) {
            long peakMs = app.magora.smartyoutubetv2.common.misc.NextVideoPreStager
                    .findHeatmapPeakMs(curHeatmap, pp.getPlayer().getDurationMs());
            if (peakMs > 0L) {
                dialog.appendSingleButton(UiOptionItem.from(
                        ctx.getString(R.string.player_jump_most_replayed) + " ("
                                + app.magora.googlecommon.common.helpers.ServiceHelper.millisToTimeText(peakMs) + ")",
                        o -> {
                            pp.getPlayer().setPositionMs(peakMs);
                            dialog.closeDialog();
                        }));
            }
        }

        int dismissedCount = hygiene.getNotInterestedCount();
        if (dismissedCount > 0) {
            dialog.appendSingleButton(UiOptionItem.from(
                    ctx.getString(R.string.feed_hygiene_clear_not_interested) + " (" + dismissedCount + ")",
                    o -> {
                        hygiene.clearNotInterested();
                        MessageHelpers.showMessage(ctx, R.string.msg_done);
                        dialog.closeDialog();
                    }));
        }

        dialog.showDialog(ctx.getString(R.string.quick_toggles_title));
    }
}
