package app.magora.youtubeapi.formatbuilders.hlsbuilder;

import app.magora.mediaserviceinterfaces.data.MediaFormat;

import java.util.List;

public interface UrlListBuilder {
    void append(MediaFormat mediaItem);
    boolean isEmpty();
    List<String> buildUriList();
}
