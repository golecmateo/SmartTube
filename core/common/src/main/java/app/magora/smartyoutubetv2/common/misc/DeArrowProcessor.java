package app.magora.smartyoutubetv2.common.misc;

import android.content.Context;

import app.magora.mediaserviceinterfaces.ServiceManager;
import app.magora.mediaserviceinterfaces.MediaItemService;
import app.magora.sharedutils.mylogger.Log;
import app.magora.sharedutils.rx.RxHelper;
import app.magora.smartyoutubetv2.common.app.models.data.Video;
import app.magora.smartyoutubetv2.common.app.models.data.VideoGroup;
import app.magora.smartyoutubetv2.common.prefs.ChannelRulesData;
import app.magora.smartyoutubetv2.common.prefs.DeArrowData;
import app.magora.smartyoutubetv2.common.prefs.common.DataChangeBase.OnDataChange;
import app.magora.youtubeapi.service.YouTubeServiceManager;

import java.util.ArrayList;
import java.util.List;

import io.reactivex.disposables.Disposable;

public class DeArrowProcessor implements OnDataChange, BrowseProcessor {
    private static final String TAG = DeArrowProcessor.class.getSimpleName();
    private final OnItemReady mOnItemReady;
    private final MediaItemService mItemService;
    private final DeArrowData mDeArrowData;
    private final ChannelRulesData mChannelRulesData;
    private boolean mIsReplaceTitlesEnabled;
    private boolean mIsReplaceThumbnailsEnabled;
    private Disposable mResult;

    public DeArrowProcessor(Context context, OnItemReady onItemReady) {
        mOnItemReady = onItemReady;
        ServiceManager service = YouTubeServiceManager.instance();
        mItemService = service.getMediaItemService();
        mDeArrowData = DeArrowData.instance(context);
        mChannelRulesData = ChannelRulesData.instance(context);
        mDeArrowData.setOnChange(this);
        initData();
    }

    @Override
    public void onDataChange() {
        initData();
    }

    private void initData() {
        mIsReplaceTitlesEnabled = mDeArrowData.isReplaceTitlesEnabled();
        mIsReplaceThumbnailsEnabled = mDeArrowData.isReplaceThumbnailsEnabled();
    }

    @Override
    public void process(VideoGroup videoGroup) {
        if ((!mIsReplaceTitlesEnabled && !mIsReplaceThumbnailsEnabled) || videoGroup == null || videoGroup.isEmpty()) {
            return;
        }

        List<String> videoIds = getVideoIds(videoGroup);
        mResult = mItemService.getDeArrowDataObserve(videoIds)
                .subscribe(deArrowData -> {
                    Video video = videoGroup.findVideoById(deArrowData.getVideoId());
                    if (mIsReplaceTitlesEnabled) {
                        video.deArrowTitle = deArrowData.getTitle();
                    }
                    if (mIsReplaceThumbnailsEnabled) {
                        video.altCardImageUrl = deArrowData.getThumbnailUrl();
                    }
                    mOnItemReady.onItemReady(video);
                },
                error -> {
                    Log.d(TAG, "DeArrow cannot process the video");
                });
    }

    @Override
    public void dispose() {
        RxHelper.disposeActions(mResult);
    }

    private List<String> getVideoIds(VideoGroup videoGroup) {
        List<String> result = new ArrayList<>();

        for (Video video : videoGroup.getVideos()) {
            if (video.deArrowProcessed || mChannelRulesData.isDeArrowSkipped(video.channelId)) {
                continue;
            }
            video.deArrowProcessed = true;
            result.add(video.videoId);
        }

        return result;
    }
}
