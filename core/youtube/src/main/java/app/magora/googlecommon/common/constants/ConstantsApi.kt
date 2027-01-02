package app.magora.googlecommon.common.constants

import app.magora.googlecommon.common.constants.data.ConstantsResult
import app.magora.googlecommon.common.converters.gson.WithGson
import retrofit2.Call
import retrofit2.http.GET

@WithGson
internal interface ConstantsApi {
    @GET("https://github.com/yuliskov/SmartTube/releases/download/latest/constants.json")
    fun getConstants(): Call<ConstantsResult?>
}