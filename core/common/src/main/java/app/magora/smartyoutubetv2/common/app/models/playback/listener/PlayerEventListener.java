package app.magora.smartyoutubetv2.common.app.models.playback.listener;

import app.magora.mediaserviceinterfaces.data.MediaItemFormatInfo;
import app.magora.mediaserviceinterfaces.data.MediaItemMetadata;
import app.magora.smartyoutubetv2.common.app.models.data.Video;
import app.magora.smartyoutubetv2.common.app.models.playback.manager.PlayerManager;
import app.magora.smartyoutubetv2.common.misc.TickleManager.TickleListener;

public interface PlayerEventListener extends PlayerUiEventListener, PlayerEngineEventListener, ViewEventListener, TickleListener {
    void onNewVideo(Video item);
    void onMetadata(MediaItemMetadata metadata);
    void onFormatInfo(MediaItemFormatInfo formatInfo);
    /**
     * Called after creation of {@link PlayerManager}
     */
    void onInit();
    void onFinish();
}
