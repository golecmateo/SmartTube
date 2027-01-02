package app.magora.youtubeapi.service;

import app.magora.mediaserviceinterfaces.LiveChatService;
import app.magora.mediaserviceinterfaces.data.ChatItem;
import app.magora.sharedutils.rx.RxHelper;
import app.magora.youtubeapi.chat.LiveChatServiceInt;
import io.reactivex.Observable;

class YouTubeLiveChatService implements LiveChatService {
    private static YouTubeLiveChatService sInstance;
    private final LiveChatServiceInt mLiveChatServiceInt;

    private YouTubeLiveChatService() {
        mLiveChatServiceInt = LiveChatServiceInt.INSTANCE;
    }

    public static YouTubeLiveChatService instance() {
        if (sInstance == null) {
            sInstance = new YouTubeLiveChatService();
        }

        return sInstance;
    }

    @Override
    public Observable<ChatItem> openLiveChatObserve(String chatKey) {
        return RxHelper.createLong(emitter -> {
            mLiveChatServiceInt.openLiveChat(
                    chatKey, emitter::onNext
            );

            emitter.onComplete();
        });
    }
}
