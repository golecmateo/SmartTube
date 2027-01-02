package app.magora.googlecommon.common.constants

import app.magora.googlecommon.common.constants.data.ConstantsResult
import app.magora.googlecommon.common.helpers.RetrofitHelper

internal object ConstantsService {
    private val mConstantsApi = RetrofitHelper.create(ConstantsApi::class.java)

    @JvmStatic
    val constants: ConstantsResult? by lazy { RetrofitHelper.get(mConstantsApi.getConstants()) }
}