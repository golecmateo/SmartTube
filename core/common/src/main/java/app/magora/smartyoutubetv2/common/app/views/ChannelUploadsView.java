package app.magora.smartyoutubetv2.common.app.views;

import app.magora.smartyoutubetv2.common.app.models.data.VideoGroup;

public interface ChannelUploadsView {
    void update(VideoGroup videoGroup);
    void showProgressBar(boolean show);
    void clear();
}
