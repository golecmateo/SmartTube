package app.magora.smartyoutubetv2.common.app.views;

import app.magora.smartyoutubetv2.common.app.models.playback.manager.PlayerManager;
import app.magora.smartyoutubetv2.common.app.models.playback.listener.PlayerEventListener;

public interface PlaybackView extends PlayerManager {
    void showProgressBar(boolean show);
}
