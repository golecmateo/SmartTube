package app.magora.smartyoutubetv2.common.app.models.playback.ui;

import app.magora.mediaserviceinterfaces.data.ChatItem;

public interface ChatReceiver {
    interface Callback {
        void onChatItem(ChatItem chatItem);
    }
    void addChatItem(ChatItem chatItem);
    void setCallback(Callback callback);
}
