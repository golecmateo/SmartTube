package app.magora.youtubeapi.videoinfo.V2;

import app.magora.googlecommon.common.converters.regexp.WithRegExp;
import app.magora.youtubeapi.videoinfo.models.DashInfoContent;
import app.magora.youtubeapi.videoinfo.models.DashInfoUrl;

import retrofit2.Call;
import retrofit2.http.GET;
import retrofit2.http.Url;

@WithRegExp
public interface DashInfoApi {
    @GET
    Call<DashInfoUrl> getDashInfoUrl(@Url String url);

    @GET
    Call<DashInfoContent> getDashInfoContent(@Url String url);
}
