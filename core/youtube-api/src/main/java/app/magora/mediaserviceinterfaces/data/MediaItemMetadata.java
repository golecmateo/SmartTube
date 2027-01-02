package app.magora.mediaserviceinterfaces.data;

import java.util.List;

public interface MediaItemMetadata {
    int LIKE_STATUS_INDIFFERENT = 0;
    int LIKE_STATUS_LIKE = 1;
    int LIKE_STATUS_DISLIKE = 2;
    String getTitle();
    CharSequence getSecondTitle();
    String getDescription();
    String getAuthor();
    String getAuthorImageUrl();
    String getViewCount();
    String getLikeCount();
    String getDislikeCount();
    String getSubscriberCount();
    String getPublishedDate();
    String getVideoId();
    MediaItem getNextVideo();
    MediaItem getShuffleVideo();
    boolean isSubscribed();
    boolean isLive();
    String getLiveChatKey();
    String getCommentsKey();
    /**
     * The number of comments, as YouTube words it in the language of the app ("212", "1.1K").
     * Null when YouTube doesn't tell it, e.g. comments turned off or a live stream.
     */
    default String getCommentCount() {
        return null;
    }
    boolean isUpcoming();
    String getChannelId();
    String getParams();
    int getPercentWatched();
    int getLikeStatus();
    List<MediaGroup> getSuggestions();
    PlaylistInfo getPlaylistInfo();
    List<ChapterItem> getChapters();
    /**
     * Normalized [0..1] "Most Replayed" heatmap intensity buckets (up to 100 samples, <= 400 B),
     * parsed directly from the existing /next response with zero extra HTTP requests.
     */
    default float[] getHeatmap() {
        return null;
    }
    List<NotificationState> getNotificationStates();
    long getDurationMs();
    String getBadgeText();
}
