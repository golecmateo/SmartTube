package app.magora.youtubeapi.panel

import app.magora.youtubeapi.common.helpers.AppClient
import app.magora.youtubeapi.common.helpers.QueryBuilder

internal object PanelApiHelper {
    fun getPanelQuery(panelId: String, params: String): String {
        return QueryBuilder(AppClient.TV)
            .setPanelId(panelId)
            .setParams(params)
            .build()
    }
}