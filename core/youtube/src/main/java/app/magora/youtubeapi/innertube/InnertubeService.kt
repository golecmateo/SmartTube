package app.magora.youtubeapi.innertube

import app.magora.mediaserviceinterfaces.data.MediaItemFormatInfo
import app.magora.youtubeapi.common.helpers.AppClient
import app.magora.youtubeapi.innertube.core.HTTPClient
import app.magora.youtubeapi.innertube.core.RequestInit
import app.magora.youtubeapi.innertube.core.RequestInitBody
import app.magora.youtubeapi.innertube.core.Session
import app.magora.youtubeapi.innertube.impl.MediaItemFormatInfoImpl
import app.magora.youtubeapi.innertube.initialresponse.InitialResponseService

internal object InnertubeService {
    // TODO: currently only WEB client is supported. Add more later.
    @JvmStatic
    fun createFormatInfo(client: AppClient, videoId: String): MediaItemFormatInfo? = createFormatInfo(videoId)

    @JvmStatic
    fun createFormatInfo(videoId: String): MediaItemFormatInfo? = createFormatInfoV1(videoId)

    /**
     * LuanRT variation
     */
    internal fun createFormatInfoV1(videoId: String): MediaItemFormatInfo? {
        val session = Session.create() ?: return null
        val httpClient = HTTPClient(session)
        val playerResult = httpClient.fetch("/player", RequestInit(body = RequestInitBody(videoId, session = session)))
            ?: return null

        val formatInfo = MediaItemFormatInfoImpl(playerResult)
        session.player.decipher(formatInfo)

        if (formatInfo.isUnplayable) {
            Session.invalidate()
        }

        return formatInfo
    }

    /**
     * yt-dlp variation
     */
    internal fun createFormatInfoV2(videoId: String): MediaItemFormatInfo? {
        val session = Session.create() ?: return null

        val playerResult = InitialResponseService.getPlayerResult(videoId) ?: return null

        val formatInfo = MediaItemFormatInfoImpl(playerResult)
        session.player.decipher(formatInfo)

        return formatInfo
    }
}