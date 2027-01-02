package app.magora.youtubeapi.lounge.models.bind;

import app.magora.googlecommon.common.converters.regexp.RegExp;

public class ScreenId {
    @RegExp(".*")
    private String mScreenId;

    public String getScreenId() {
        return mScreenId;
    }
}
