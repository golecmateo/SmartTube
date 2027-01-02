package app.magora.youtubeapi.search.v2.gen

import app.magora.youtubeapi.common.models.gen.ItemWrapper

internal data class SearchSection(
    val title: String?,
    val nextPageKey: String?,
    val itemWrappers: List<ItemWrapper?>?
)