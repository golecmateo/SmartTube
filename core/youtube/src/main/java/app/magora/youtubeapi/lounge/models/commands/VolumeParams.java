package app.magora.youtubeapi.lounge.models.commands;

import app.magora.googlecommon.common.converters.jsonpath.JsonPath;

public class VolumeParams {
    @JsonPath("$.volume")
    private String mVolume;

    @JsonPath("$.delta")
    private String mDelta;

    public String getVolume() {
        return mVolume;
    }

    public String getDelta() {
        return mDelta;
    }
}
