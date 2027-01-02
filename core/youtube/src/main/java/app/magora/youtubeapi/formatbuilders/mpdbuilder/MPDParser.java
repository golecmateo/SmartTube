package app.magora.youtubeapi.formatbuilders.mpdbuilder;

import app.magora.mediaserviceinterfaces.data.MediaFormat;

import java.util.List;

public interface MPDParser {
    List<MediaFormat> parse();
}
