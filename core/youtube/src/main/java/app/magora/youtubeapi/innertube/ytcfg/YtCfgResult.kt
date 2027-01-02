package app.magora.youtubeapi.innertube.ytcfg

import app.magora.googlecommon.common.converters.regexp.RegExp

internal class YtCfgResult {
    @RegExp("ytcfg\\.set\\(\\s*(\\{[\\s\\S]*?\\})\\s*\\);")
    var ytCfg: String? = null
}