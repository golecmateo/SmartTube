package app.magora.youtubeapi.app.potokennp2.visitor

import app.magora.youtubeapi.common.helpers.AppClient
import app.magora.youtubeapi.common.helpers.QueryBuilder

internal object VisitorApiHelper {
    fun getVisitorQuery(): String {
        return QueryBuilder(AppClient.WEB)
            .build()
    }
}